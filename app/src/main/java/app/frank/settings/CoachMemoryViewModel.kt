package app.frank.settings

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.frank.nutrition.MemoryEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

@Immutable
data class CoachMemoryUiState(
    val memory: List<MemoryEntry> = emptyList(),
    val adding: Boolean = false,
    val editing: MemoryEntry? = null,
    val clearingAll: Boolean = false,
)

class CoachMemoryViewModel(
    private val deps: CoachMemoryScreenDeps,
) : ViewModel() {

    private val repo = deps.nutritionRepo

    private val dialogs = MutableStateFlow(CoachMemoryDialogs())

    val state: StateFlow<CoachMemoryUiState> = combine(
        repo.memory,
        dialogs,
    ) { memory, d ->
        CoachMemoryUiState(
            memory = memory,
            adding = d.adding,
            editing = d.editing,
            clearingAll = d.clearingAll,
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        CoachMemoryUiState(memory = repo.memory.value),
    )

    fun setAdding(open: Boolean) = dialogs.update { it.copy(adding = open) }

    fun edit(entry: MemoryEntry?) = dialogs.update { it.copy(editing = entry) }

    fun setClearingAll(open: Boolean) = dialogs.update { it.copy(clearingAll = open) }

    fun add(text: String) {
        repo.addMemory(text, createdByUser = true)
        setAdding(false)
    }

    fun updateText(entry: MemoryEntry, text: String) {
        repo.updateMemoryText(entry.id, text)
        edit(null)
    }

    /** Delete executes immediately; the caller shows an undo snackbar wired to [restore]. */
    fun delete(entry: MemoryEntry) {
        repo.deleteMemory(entry.id)
    }

    fun restore(entry: MemoryEntry) {
        repo.restoreMemory(entry)
    }

    fun clearAll() {
        repo.clearMemory()
        setClearingAll(false)
    }

    private data class CoachMemoryDialogs(
        val adding: Boolean = false,
        val editing: MemoryEntry? = null,
        val clearingAll: Boolean = false,
    )
}
