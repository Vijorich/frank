package app.frank.providers

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.frank.connections.ConnectionStatus
import app.frank.connections.ProviderConnection
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

@Immutable
data class ProvidersUiState(
    val connections: List<Pair<ProviderConnection, ConnectionStatus>> = emptyList(),
    /** True until the registry emits for the first time: an empty list before that
     *  is "still loading", not "no providers" (they must not share one screen state). */
    val loading: Boolean = true,
)

class ProvidersViewModel(
    private val deps: ProvidersScreenDeps,
) : ViewModel() {

    val state: StateFlow<ProvidersUiState> = deps.connectionsState()
        .map { ProvidersUiState(connections = it, loading = false) }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            ProvidersUiState(connections = deps.connectionsState().value, loading = true),
        )
}
