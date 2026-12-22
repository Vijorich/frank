package app.frank.ui

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * A screen's snackbar host: the [SnackbarHostState] its `Scaffold` renders, plus the
 * composition scope its prompts run in.
 *
 * A prompt must never suspend the collector that raised it. A snackbar lives for
 * seconds, so collecting one inline stalls the effects `Channel` behind it: a second
 * failure stays queued until the first times out, and a `Done` effect (navigation)
 * behind both. Every prompt therefore launches into [scope] and returns at once, and
 * that scope is composition-scoped like the `LaunchedEffect` it replaced: a prompt
 * still waiting when the screen leaves composition dies with it.
 *
 * One-shot effects go through [rememberEffectSnackbarHost], which owns the collector
 * as well; a screen whose prompts come from callbacks or a state value keeps the host
 * through [rememberScreenSnackbar] and issues them itself.
 */
@Stable
class ScreenSnackbar internal constructor(
    /**
     * Host state. The screen's content composable renders `SnackbarHost(host)` as its
     * `Scaffold`'s `snackbarHost`, so the placement stays the screen's own.
     */
    val host: SnackbarHostState,
    /** The composition scope [show] launches the prompts in; dies with the screen. */
    val scope: CoroutineScope,
) {
    private enum class PromptKind { REPLACEABLE, DESTRUCTIVE_UNDO }

    private class PromptHandle(val kind: PromptKind, val job: Job)

    private val promptHandles = mutableSetOf<PromptHandle>()
    private val promptHandlesLock = Any()
    // Serializes prompts behind the host so the host can tell which prompt is the
    // visible one: only the job holding this mutex has called showSnackbar.
    private val promptMutex = Mutex()
    @Volatile
    private var activePromptKind = PromptKind.REPLACEABLE

    private fun launchPrompt(
        kind: PromptKind = PromptKind.REPLACEABLE,
        block: suspend () -> Unit,
    ) {
        val job = scope.launch {
            promptMutex.withLock {
                activePromptKind = kind
                try {
                    block()
                } finally {
                    activePromptKind = PromptKind.REPLACEABLE
                }
            }
        }
        val handle = PromptHandle(kind, job)
        synchronized(promptHandlesLock) { promptHandles += handle }
        job.invokeOnCompletion { synchronized(promptHandlesLock) { promptHandles -= handle } }
    }

    /**
     * Cancels queued replaceable prompts only. A destructive-undo prompt is the sole
     * recovery path for a delete that already committed, so a later failure prompt
     * must never dismiss or cancel it.
     */
    private fun cancelReplaceablePrompts() {
        val handles = synchronized(promptHandlesLock) {
            promptHandles.filter { it.kind == PromptKind.REPLACEABLE }
        }
        handles.forEach { it.job.cancel() }
    }

    /**
     * Plain feedback, no undo. [onAction] runs only on a tap of [actionLabel]; a
     * dismissed prompt runs nothing.
     *
     * The duration default mirrors [SnackbarHostState.showSnackbar]: an action turns
     * the prompt indefinite, because an action must not disappear before it is read.
     * An indefinite prompt always carries a dismiss action; callers that need a
     * timed prompt with an action (for example a transient error retry that must not
     * pin the queue) pass an explicit duration.
     *
     * [replace] dismisses whatever replaceable prompt is on screen and cancels
     * replaceable prompts queued by this host first. Use it when the message is the
     * current state of one thing (a save failure) that a newer message supersedes,
     * rather than a separate event that queues. A visible or queued destructive undo
     * is never replaced or cancelled.
     */
    fun show(
        message: String,
        actionLabel: String? = null,
        duration: SnackbarDuration = defaultSnackbarDuration(actionLabel),
        replace: Boolean = false,
        onAction: () -> Unit = {},
    ) {
        if (replace) {
            if (activePromptKind != PromptKind.DESTRUCTIVE_UNDO) {
                host.currentSnackbarData?.dismiss()
            }
            cancelReplaceablePrompts()
        }
        launchPrompt {
            val result = host.showSnackbar(
                message = message,
                actionLabel = actionLabel,
                withDismissAction = duration == SnackbarDuration.Indefinite,
                duration = duration,
            )
            if (result == SnackbarResult.ActionPerformed) onAction()
        }
    }

    /** Undo for a reversible write: timed ([SnackbarDuration.Long]). */
    fun undo(message: String, actionLabel: String, onUndo: () -> Unit) {
        launchPrompt { showUndoSnackbarPrompt(host, message, actionLabel, onUndo) }
    }

    /** Undo for a destructive delete: indefinite with a dismiss action. */
    fun destructiveUndo(message: String, actionLabel: String, onUndo: () -> Unit) {
        launchPrompt(PromptKind.DESTRUCTIVE_UNDO) {
            showDestructiveUndoSnackbarPrompt(host, message, actionLabel, onUndo)
        }
    }

    /**
     * Shows a prompt and suspends until it leaves the host, for the two shapes that
     * need the caller to stay suspended: a retry loop that re-prompts while the write
     * keeps failing, and a prompt keyed on a state value, where the next value must
     * cancel the one on screen instead of queueing behind it.
     */
    suspend fun prompt(
        message: String,
        actionLabel: String? = null,
        duration: SnackbarDuration = defaultSnackbarDuration(actionLabel),
    ): SnackbarResult = host.showSnackbar(
        message = message,
        actionLabel = actionLabel,
        withDismissAction = duration == SnackbarDuration.Indefinite,
        duration = duration,
    )
}

/**
 * The host's own rule: a prompt with an action stays indefinitely (an action must not
 * disappear before it is read); plain feedback times out.
 */
private fun defaultSnackbarDuration(actionLabel: String?): SnackbarDuration =
    if (actionLabel == null) SnackbarDuration.Short else SnackbarDuration.Indefinite

/** A [ScreenSnackbar] for a screen that raises its prompts from callbacks or state. */
@Composable
fun rememberScreenSnackbar(): ScreenSnackbar {
    val host = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    return remember(host, scope) { ScreenSnackbar(host, scope) }
}

/**
 * A [ScreenSnackbar] that also turns [effects] into prompts.
 *
 * [onEffect] runs on the host as receiver and collects until [key] changes: pass the
 * ViewModel whose `effects` this is, so a test-injected replacement swaps the source
 * instead of leaving the old one collected. [effects] must be stable for one [key]
 * (`Channel.receiveAsFlow()` kept in a `val`); a fresh flow object per recomposition
 * would be ignored. The latest [onEffect] lambda is read on every effect, so a
 * recomposition that refreshes its captured strings/context is not ignored.
 */
@Composable
fun <E> rememberEffectSnackbarHost(
    effects: Flow<E>,
    key: Any?,
    onEffect: ScreenSnackbar.(E) -> Unit,
): ScreenSnackbar {
    val snackbar = rememberScreenSnackbar()
    val currentOnEffect by rememberUpdatedState(onEffect)
    LaunchedEffect(key) {
        effects.collect { effect -> with(snackbar) { currentOnEffect(effect) } }
    }
    return snackbar
}
