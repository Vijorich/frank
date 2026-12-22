package app.frank.providers

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.frank.connections.ConnectionStatus
import app.frank.connections.ProviderConnection
import app.frank.connections.ValidationException
import app.frank.models.ModelRef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import timber.log.Timber

/** One-shot events the shell renders outside the state. */
sealed interface ProviderDetailEffect {
    /** The hidden model was the currently selected one; its picker entry was reset. */
    data object ActiveModelHidden : ProviderDetailEffect

    /** The delete failed (DataStore/keystore IO); the connection still exists. */
    data object DeleteFailed : ProviderDetailEffect
}

@Immutable
data class ProviderDetailUiState(
    val pair: Pair<ProviderConnection, ConnectionStatus>? = null,
    /** True until the first registry projection; an empty seed is not a missing connection. */
    val loading: Boolean = true,
    val confirmDelete: Boolean = false,
    val replaceKey: Boolean = false,
    val replacingKey: Boolean = false,
    val replaceKeyError: ConnectionStatus? = null,
    val editOpen: Boolean = false,
    val savingEdit: Boolean = false,
)

class ProviderDetailViewModel(
    private val connectionId: String,
    private val deps: ProvidersScreenDeps,
    // Seams, not abstractions: tests force a failed save without IO or network.
    private val saveEdit: suspend (name: String, urlOverride: String?) -> Unit =
        { name, urlOverride -> deps.registry.updateConnection(connectionId, name, urlOverride) },
    private val swapKey: suspend (newKey: String) -> Unit =
        { newKey -> deps.registry.replaceKey(connectionId, newKey) },
    private val savedState: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {

    private val registry = deps.registry

    private val dialogs = MutableStateFlow(
        ProviderDetailDialogs(
            confirmDelete = savedState[KEY_CONFIRM_DELETE] ?: false,
            replaceKey = savedState[KEY_REPLACE_KEY_OPEN] ?: false,
            editOpen = savedState[KEY_EDIT_OPEN] ?: false,
        ),
    )

    private val _effects = Channel<ProviderDetailEffect>(Channel.BUFFERED)

    /** One-shot events; collect with Turbine in tests, `rememberEffectSnackbarHost` in the shell. */
    val effects: Flow<ProviderDetailEffect> = _effects.receiveAsFlow()

    val state: StateFlow<ProviderDetailUiState> = combine(
        deps.connectionsState(),
        dialogs,
    ) { connections, d ->
        ProviderDetailUiState(
            pair = connections.firstOrNull { it.first.id == connectionId },
            loading = false,
            confirmDelete = d.confirmDelete,
            replaceKey = d.replaceKey,
            replacingKey = d.replacingKey,
            replaceKeyError = d.replaceKeyError,
            editOpen = d.editOpen,
            savingEdit = d.savingEdit,
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        ProviderDetailUiState(pair = deps.connectionsState().value.firstOrNull { it.first.id == connectionId }),
    )

    fun refresh() {
        viewModelScope.launch {
            try {
                registry.refresh(connectionId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "refresh failed for %s", connectionId)
            }
        }
    }

    fun hideAllModels() {
        val (conn, status) = state.value.pair ?: return
        val models = (status as? ConnectionStatus.Connected)?.models ?: return
        viewModelScope.launch {
            registry.setHiddenModels(conn.id, models.map { it.id }.toSet())
            hideActiveModelIfNeeded { it is ModelRef.Cloud && it.connId == conn.id }
        }
    }

    fun showAllModels() {
        val conn = state.value.pair?.first ?: return
        viewModelScope.launch { registry.setHiddenModels(conn.id, emptySet()) }
    }

    fun toggleModelVisible(modelId: String, visible: Boolean) {
        val conn = state.value.pair?.first ?: return
        viewModelScope.launch {
            registry.toggleHiddenModel(conn.id, modelId)
            if (!visible) hideActiveModelIfNeeded {
                it == ModelRef.Cloud(
                    conn.id,
                    modelId
                )
            }
        }
    }

    private suspend fun hideActiveModelIfNeeded(isHidden: (ModelRef) -> Boolean) {
        val selection = deps.modelSelection
        val current = selection.current.value
        if (current != null && isHidden(current)) {
            selection.set(null)
            _effects.trySend(ProviderDetailEffect.ActiveModelHidden)
        }
    }

    fun requestDelete(open: Boolean) = updateDialogs { it.copy(confirmDelete = open) }

    fun confirmDelete(onDeleted: () -> Unit = {}) {
        requestDelete(false)
        viewModelScope.launch {
            try {
                registry.removeConnection(connectionId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The connection still exists: stay on the screen and say so, instead
                // of an unhandled exception killing the process mid-tap.
                Timber.e(e, "removeConnection failed for %s", connectionId)
                _effects.trySend(ProviderDetailEffect.DeleteFailed)
                return@launch
            }
            onDeleted()
        }
    }

    fun requestReplaceKey(open: Boolean) {
        if (dialogs.value.replacingKey) return
        updateDialogs { it.copy(replaceKey = open, replaceKeyError = if (open) null else it.replaceKeyError) }
    }

    /** Swaps the key; the swap runs in [viewModelScope] so leaving the dialog (or a
     *  configuration change) cannot cancel a half-finished write. */
    fun replaceKey(newKey: String) {
        if (dialogs.value.replacingKey) return
        viewModelScope.launch {
            updateDialogs { it.copy(replacingKey = true, replaceKeyError = null) }
            try {
                swapKey(newKey)
                updateDialogs { it.copy(replaceKey = false, replacingKey = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ValidationException) {
                updateDialogs { it.copy(replaceKeyError = e.status) }
            } catch (e: Exception) {
                Timber.e(e, "replaceKey failed for %s", connectionId)
                updateDialogs {
                    it.copy(
                        replaceKeyError = ConnectionStatus.NetworkError(
                            e.message ?: "key update failed",
                        ),
                    )
                }
            } finally {
                updateDialogs { it.copy(replacingKey = false) }
            }
        }
    }

    fun requestEdit(open: Boolean) {
        if (dialogs.value.savingEdit) return
        updateDialogs { it.copy(editOpen = open) }
    }

    /**
     * Saves once and reports the outcome through [onResult]. The dialog closes only on
     * success, and its fields stay disabled while the captured draft is committed.
     */
    fun updateConnection(
        name: String,
        urlOverride: String?,
        onResult: (Boolean) -> Unit = {},
    ) {
        if (dialogs.value.savingEdit) return
        updateDialogs { it.copy(savingEdit = true) }
        viewModelScope.launch {
            try {
                saveEdit(name, urlOverride)
            } catch (e: CancellationException) {
                updateDialogs { it.copy(savingEdit = false) }
                throw e
            } catch (e: Exception) {
                Timber.w(e, "updateConnection failed for %s", connectionId)
                updateDialogs { it.copy(savingEdit = false) }
                onResult(false)
                return@launch
            }
            updateDialogs { it.copy(editOpen = false, savingEdit = false) }
            onResult(true)
        }
    }

    private fun updateDialogs(transform: (ProviderDetailDialogs) -> ProviderDetailDialogs) {
        val updated = transform(dialogs.value)
        dialogs.value = updated
        savedState[KEY_CONFIRM_DELETE] = updated.confirmDelete
        savedState[KEY_REPLACE_KEY_OPEN] = updated.replaceKey
        savedState[KEY_EDIT_OPEN] = updated.editOpen
    }

    private data class ProviderDetailDialogs(
        val confirmDelete: Boolean = false,
        val replaceKey: Boolean = false,
        val replacingKey: Boolean = false,
        val replaceKeyError: ConnectionStatus? = null,
        val editOpen: Boolean = false,
        val savingEdit: Boolean = false,
    )

    private companion object {
        const val KEY_CONFIRM_DELETE = "provider.detail.confirmDelete"
        const val KEY_REPLACE_KEY_OPEN = "provider.detail.replaceKeyOpen"
        const val KEY_EDIT_OPEN = "provider.detail.editOpen"
    }
}
