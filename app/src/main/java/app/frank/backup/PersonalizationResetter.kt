package app.frank.backup

import app.frank.chatvm.ChatSettingsSnapshot
import app.frank.context.ContextSettingsSnapshot
import app.frank.settings.UiPrefsSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * Narrow personalization reset for the Danger Zone. It never performs a full restore and
 * only touches the personalization sources:
 *
 * 1. coach memory: clears it and flushes the debounced nutrition write;
 * 2. personas: resets [app.frank.personas.PersonaStore] to the seeded default and
 *    selects that default;
 * 3. context toggles and templates;
 * 4. chat behavior, tool toggles, suggestions and numeric overrides;
 * 5. appearance and UI preferences (theme, palette, AMOLED, dynamic color, font,
 *    widgets, keep-screen-on, start destination, nav labels, avatar).
 *
 * It deliberately leaves health profile, goals, meals, water, weights, measurements,
 * progress photos, chats/messages/photos, household data, reminders, providers, model
 * selection, Health Connect settings, per-app language and the onboarding-done flag
 * untouched. Chats whose custom persona disappears keep their stored persona id and
 * resolve to the current global persona through `ChatRouter`.
 *
 * Re-running [reset] is idempotent. Failures are surfaced through [writeFailed] and
 * cleared by [retry], which re-runs the reset (for the persona step) and replays each
 * store's failed persist and the debounced nutrition write.
 */
class PersonalizationResetter(
    private val sources: FullBackupSources,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {

    private val _resetFailed = MutableStateFlow(false)

    /** True when the synchronous persona step failed (for example writes were suspended
     *  by a concurrent restore, or the store was not loaded). */
    val resetFailed: StateFlow<Boolean> = _resetFailed

    /** Combined failure state of the reset's owned stores; drives the Danger Zone banner. */
    val writeFailed: Flow<Boolean> = combine(
        sources.nutritionRepo.lastWriteFailed,
        sources.contextSettings.lastWriteFailed,
        sources.chatSettings.lastWriteFailed,
        sources.uiPrefs.lastWriteFailed,
        _resetFailed,
    ) { nutrition, context, chat, ui, reset -> nutrition || context || chat || ui || reset }

    suspend fun reset() = withFullBackupOperation { resetLocked() }

    private suspend fun resetLocked() {
        _resetFailed.value = false
        withContext(ioDispatcher) {
            // 1. Coach memory: clear the read-model and force the debounced write now,
            //    so a crash right after the reset cannot resurrect old facts.
            val memoryFailure = captureFailure("clear memory") {
                sources.nutritionRepo.clearMemory()
                sources.nutritionRepo.flush()
            }
            if (memoryFailure != null) _resetFailed.value = true

            // 2. Personas: Persist uses runBlocking over the DAO, so run the whole
            //    persona write on IO; a suspended/restore or unloaded store throws
            //    IllegalStateException and is surfaced instead of crashing.
            val personaFailure = captureFailure("reset personas") {
                sources.personaStore.resetToDefault()
                sources.personaRepo.select(sources.personaStore.getDefault().id)
            }
            if (personaFailure != null) _resetFailed.value = true

            // 3-5. DataStore-backed personalization preferences. replaceAll is
            //      synchronized and writes in one async edit per store. Wrapped so
            //      a synchronous throw surfaces through the Danger Zone's retryable
            //      error instead of escaping the ViewModel coroutine.
            val preferencesFailure = captureFailure("reset preferences") {
                // The AI master switch is a feature gate, not a personalization
                // preference: resetting personalization must not silently re-enable AI.
                val keepAi = sources.uiPrefs.aiFeaturesEnabled.value
                sources.contextSettings.replaceAll(ContextSettingsSnapshot())
                sources.chatSettings.replaceAll(ChatSettingsSnapshot())
                sources.uiPrefs.replaceAll(
                    UiPrefsSnapshot(aiFeaturesEnabled = keepAi)
                )
            }
            if (preferencesFailure != null) _resetFailed.value = true
        }
    }

    /**
     * Retry path for the Danger Zone's write-failure banner. Re-runs [reset] when the persona
     * step failed (all reset steps are idempotent), flushes/retries the debounced
     * nutrition write and replays each DataStore store's failed edits. Runs under the
     * same wholesale-backup lock as [reset], so retry cannot interleave with a restore.
     */
    suspend fun retry() = withFullBackupOperation {
        if (_resetFailed.value) resetLocked()
        withContext(ioDispatcher) {
            captureFailure("retry memory write") {
                sources.nutritionRepo.retryWrite()
            }?.let { _resetFailed.value = true }
            val persistFailure = captureFailure("retry preferences") {
                sources.contextSettings.retryPersist()
                sources.chatSettings.retryPersist()
                sources.uiPrefs.retryPersist()
            }
            if (persistFailure != null) _resetFailed.value = true
        }
    }

    private inline fun captureFailure(step: String, block: () -> Unit): Throwable? = try {
        block()
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Timber.e(e, "PersonalizationResetter: %s failed", step)
        e
    }
}
