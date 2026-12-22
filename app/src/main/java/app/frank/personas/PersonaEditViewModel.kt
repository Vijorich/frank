package app.frank.personas

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Immutable
data class PersonaEditUiState(
    val isNew: Boolean,
    /** The persona under edit, straight from the store's read-model; null while missing. */
    val initial: Persona? = null,
    val name: String = "",
    val emoji: String = DEFAULT_EMOJI,
    val prompt: String = "",
    val saving: Boolean = false,
    val guideOpen: Boolean = false,
    val discardOpen: Boolean = false,
) {
    /** The persona was deleted from the list pane while this editor stayed open. */
    val removed: Boolean get() = !isNew && initial == null

    val valid: Boolean get() = PersonaStore.validPersonaName(name)

    val showNameError: Boolean get() = name.isNotEmpty() && !valid

    val dirty: Boolean get() = draftDirty(name, emoji, prompt, initial)

    /** The default seeded persona is read-only; edits require creating a new persona. */
    val readOnly: Boolean get() = initial?.isDefault == true
}

/** Draft-vs-stored drift against the persona being edited. A new persona's baseline
 *  prompt is [DEFAULT_SYSTEM_PROMPT] because the draft seeds with it (and blank is
 *  coerced back to it on save): a persona must never strip the safety block that
 *  protects every chat using it. Single source for [PersonaEditUiState.dirty] and
 *  the VM's synchronous dirty checks, so the save bar, the back interception and
 *  the discard gate can never disagree. */
private fun draftDirty(name: String, emoji: String, prompt: String, initial: Persona?): Boolean =
    name != (initial?.name ?: "") ||
        emoji != (initial?.emoji ?: DEFAULT_EMOJI) ||
        prompt != (initial?.systemPrompt ?: DEFAULT_SYSTEM_PROMPT)

/** One-shot events the shell renders outside the state. */
sealed interface PersonaEditEffect {
    /** The persona was committed; the shell navigates back. */
    data object Saved : PersonaEditEffect

    /** The commit failed; saving was reset first so the save bar stays reachable for a retry. */
    data object SaveFailed : PersonaEditEffect

    /** The user leaves a clean (or confirmed-discard) editor; the shell navigates back. */
    data object Leave : PersonaEditEffect
}

/** Editor-form state (drafts, progress, dialogs); the persona under edit is read from the store flow. */
private data class PersonaEditForm(
    val seeded: Boolean = false,
    val name: String = "",
    val emoji: String = DEFAULT_EMOJI,
    val prompt: String = "",
    val saving: Boolean = false,
    val guideOpen: Boolean = false,
    val discardOpen: Boolean = false,
)

/**
 * Editing state for one persona: drafts and dialog flags live here, the persona under
 * edit comes from the store flow (so the deleted-while-open guard keeps working), and
 * commits run in [viewModelScope] so they survive recomposition. The drafts seed
 * exactly once — when the persona is first seen — after which they are the user's.
 */
class PersonaEditViewModel(
    private val deps: PersonaEditScreenDeps,
    private val personaId: String?,
    private val savedState: SavedStateHandle? = null,
) : ViewModel() {

    private val form = MutableStateFlow(seedForm())

    init {
        viewModelScope.launch {
            // Later emissions only matter before the first sighting (store still
            // loading); afterwards the combine below tracks the persona on its own —
            // so the collection ends there instead of re-scanning every emission
            // for the VM's whole (retained) lifetime.
            val id = personaId ?: return@launch
            val p = deps.personasState()
                .mapNotNull { list -> list.firstOrNull { it.id == id } }
                .first()
            form.update { f ->
                if (f.seeded) {
                    f
                } else {
                    f.copy(seeded = true, name = p.name, emoji = p.emoji, prompt = p.systemPrompt)
                }
            }
        }
    }

    val state: StateFlow<PersonaEditUiState> = combine(
        deps.personasState(),
        form,
    ) { personas, f ->
        uiState(personas, f)
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        uiState(deps.personasState().value, form.value),
    )

    private val _effects = Channel<PersonaEditEffect>(Channel.BUFFERED)

    /** One-shot events; collect with Turbine in tests, `rememberEffectSnackbarHost` in the shell. */
    val effects: Flow<PersonaEditEffect> = _effects.receiveAsFlow()

    fun setName(value: String) = updateForm { it.copy(name = value) }

    fun setEmoji(value: String) = updateForm { it.copy(emoji = value) }

    fun setPrompt(value: String) = updateForm { it.copy(prompt = value) }

    fun setGuideOpen(open: Boolean) = updateForm { it.copy(guideOpen = open) }

    fun requestLeave() {
        val f = form.value
        if (f.saving) return
        if (isDirty()) {
            updateForm { it.copy(discardOpen = true) }
        } else {
            _effects.trySend(PersonaEditEffect.Leave)
        }
    }

    fun dismissDiscard() = updateForm { it.copy(discardOpen = false) }

    fun confirmDiscard() {
        // The entry-scoped VM may still be alive behind another route or during
        // the pop animation: reseed the draft so discarded edits cannot return.
        clearSavedDraft()
        form.value = seedForm().copy(discardOpen = false)
        _effects.trySend(PersonaEditEffect.Leave)
    }

    fun save() {
        // Decisions read `form` and the store's read-model directly: the public
        // state is a stateIn(WhileSubscribed) projection and must not be consulted
        // when nobody is subscribed yet (tests decide without collecting).
        val f = form.value
        if (!PersonaStore.validPersonaName(f.name) || f.saving) return
        val initial = currentInitial()
        // Blank prompts never persist: the prompt carries the safety and
        // injection-boundary rules, and a persona without them silently removes
        // that protection from every chat that selects it.
        val prompt = f.prompt.trim().ifBlank { DEFAULT_SYSTEM_PROMPT }
        // Only a null personaId means "new": an editor whose persona just got
        // deleted must not save (its removed flag pops the screen instead) —
        // falling through to create-new would resurrect it under a fresh id.
        val updated: Persona = when {
            initial != null -> initial.copy(
                name = f.name.trim(),
                emoji = f.emoji.trim(),
                systemPrompt = prompt,
            )

            personaId == null -> Persona(
                name = f.name.trim(),
                emoji = f.emoji.trim(),
                systemPrompt = prompt,
            )

            else -> return
        }
        form.update { it.copy(saving = true) }
        viewModelScope.launch {
            try {
                // PersonaStore persists eagerly under a lock (runBlocking over the DAO):
                // keep the DB transaction off Main.immediate.
                withContext(Dispatchers.IO) { deps.store.upsert(updated) }
                // Adopt the stored (trimmed) values: `dirty` goes false so the bar
                // cannot flash before the pop, and the VM stays re-entrant while
                // the entry is still alive (a same-screen recomposition reuses it).
                // Parking saving=true would leave it a dead end: requestLeave()
                // early-returns and the DirtySaveBar stays hidden.
                form.update {
                    it.copy(
                        saving = false,
                        name = updated.name,
                        emoji = updated.emoji,
                        prompt = updated.systemPrompt,
                    )
                }
                clearSavedDraft()
                _effects.trySend(PersonaEditEffect.Saved)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Reset so the save bar stays reachable and the user can retry, and
                // say why instead of failing silently.
                form.update { it.copy(saving = false) }
                _effects.trySend(PersonaEditEffect.SaveFailed)
            }
        }
    }

    private fun currentInitial(): Persona? =
        personaId?.let { id -> deps.personasState().value.firstOrNull { it.id == id } }

    private fun isDirty(): Boolean =
        draftDirty(form.value.name, form.value.emoji, form.value.prompt, currentInitial())

    /** Synchronous seed from the store's read-model (loaded before the UI's first
     *  frame), so the editor opens on the persona's values, never a blank flash.
     *  A new persona seeds with [DEFAULT_SYSTEM_PROMPT], so its chats keep the
     *  safety and injection-boundary block even if the user never edits it. */
    private fun updateForm(transform: (PersonaEditForm) -> PersonaEditForm) {
        form.update(transform)
        saveDraft(form.value)
    }

    private fun saveDraft(f: PersonaEditForm) {
        savedState?.apply {
            this[KEY_SEEDED] = true
            this[KEY_NAME] = f.name
            this[KEY_EMOJI] = f.emoji
            this[KEY_PROMPT] = f.prompt
            this[KEY_GUIDE] = f.guideOpen
            this[KEY_DISCARD] = f.discardOpen
        }
    }

    private fun clearSavedDraft() {
        savedState?.apply {
            remove<String>(KEY_NAME)
            remove<String>(KEY_EMOJI)
            remove<String>(KEY_PROMPT)
            remove<Boolean>(KEY_GUIDE)
            remove<Boolean>(KEY_DISCARD)
            remove<Boolean>(KEY_SEEDED)
        }
    }

    private fun seedForm(): PersonaEditForm {
        savedState?.let { s ->
            if (s.get<Boolean>(KEY_SEEDED) == true) {
                return PersonaEditForm(
                    seeded = true,
                    name = s[KEY_NAME] ?: "",
                    emoji = s[KEY_EMOJI] ?: DEFAULT_EMOJI,
                    prompt = s[KEY_PROMPT] ?: DEFAULT_SYSTEM_PROMPT,
                    guideOpen = s[KEY_GUIDE] ?: false,
                    discardOpen = s[KEY_DISCARD] ?: false,
                )
            }
        }
        val p = personaId?.let { id -> deps.personasState().value.firstOrNull { it.id == id } }
            ?: return PersonaEditForm(prompt = DEFAULT_SYSTEM_PROMPT)
        return PersonaEditForm(
            seeded = true,
            name = p.name,
            emoji = p.emoji,
            prompt = p.systemPrompt
        )
    }

    private companion object {
        const val KEY_SEEDED = "personaEdit.seeded"
        const val KEY_NAME = "personaEdit.name"
        const val KEY_EMOJI = "personaEdit.emoji"
        const val KEY_PROMPT = "personaEdit.prompt"
        const val KEY_GUIDE = "personaEdit.guide"
        const val KEY_DISCARD = "personaEdit.discard"
    }

    private fun uiState(personas: List<Persona>, f: PersonaEditForm) = PersonaEditUiState(
        isNew = personaId == null,
        initial = personaId?.let { id -> personas.firstOrNull { it.id == id } },
        name = f.name,
        emoji = f.emoji,
        prompt = f.prompt,
        saving = f.saving,
        guideOpen = f.guideOpen,
        discardOpen = f.discardOpen,
    )
}
