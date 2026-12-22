package app.frank.personas

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Immutable
data class PersonasUiState(
    val personas: List<Persona> = emptyList(),
    val selectedId: String? = null,
    val pendingDelete: Persona? = null,
)

class PersonasViewModel(
    private val deps: PersonasScreenDeps,
) : ViewModel() {

    private val dialogs = MutableStateFlow(PersonasDialogs())

    val state: StateFlow<PersonasUiState> = combine(
        deps.personasState(),
        deps.selectedState(),
        dialogs,
    ) { personas, selected, d ->
        PersonasUiState(
            personas = personas,
            selectedId = selected,
            pendingDelete = d.pendingDelete,
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        PersonasUiState(
            personas = deps.personasState().value,
            selectedId = deps.selectedState().value,
        ),
    )

    fun select(personaId: String) {
        deps.repo.select(personaId)
    }

    fun requestDelete(persona: Persona?) = dialogs.update { it.copy(pendingDelete = persona) }

    fun confirmDelete() {
        val persona = dialogs.value.pendingDelete ?: return
        requestDelete(null)
        val repo = deps.repo
        viewModelScope.launch {
            // PersonaStore persists eagerly under a lock (runBlocking over the DAO):
            // keep the DB transaction off Main.immediate.
            val deleted = runCatching {
                withContext(Dispatchers.IO) { repo.store.delete(persona.id) }
            }.isSuccess
            if (deleted) {
                if (repo.selected.value == persona.id) {
                    repo.select(repo.store.getDefault().id)
                }
            } else {
                // Surface the failure instead of silently closing: the persona is
                // still there, so put the confirmation back in front of the user.
                dialogs.update { it.copy(pendingDelete = persona) }
            }
        }
    }

    private data class PersonasDialogs(
        val pendingDelete: Persona? = null,
    )
}
