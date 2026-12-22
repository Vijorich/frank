package app.frank.models

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.frank.connections.ConnectionStatus
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@Immutable
data class ModelsUiState(
    val unified: ImmutableList<UnifiedModel> = persistentListOf(),
    /** At least one provider is configured; without it the empty state means
     *  "add a provider", not "the provider returned nothing". */
    val hasConnections: Boolean = false,
    val validating: Boolean = false,
    /** Every configured provider failed to produce models: offer a retry instead
     *  of pretending there are none. */
    val failed: Boolean = false,
    val writeFailed: Boolean = false,
)

/** One-shot events the shell renders outside the state. */
sealed interface ModelsEffect {
    /** A model was persisted as the active selection; the shell closes the picker. */
    data object Picked : ModelsEffect
}

/**
 * Models picker state: combines the connection registry and the persisted
 * selection into the unified list (stores stay the source of truth) and owns
 * the pick/favorite writes that previously ran in a composition scope.
 */
class ModelsViewModel(
    private val deps: ModelsScreenDeps,
) : ViewModel() {

    val state: StateFlow<ModelsUiState> = combine(
        deps.registry.connections,
        deps.modelSelection.current,
        deps.modelSelection.lastWriteFailed,
    ) { connections, current, writeFailed ->
        val statuses = connections.map { it.second }
        ModelsUiState(
            writeFailed = writeFailed,
            unified = buildUnifiedModels(connections, current).toImmutableList(),
            hasConnections = connections.isNotEmpty(),
            validating = statuses.any { it is ConnectionStatus.Validating },
            failed = connections.isNotEmpty() &&
                statuses.none { it is ConnectionStatus.Connected } &&
                statuses.any { it is ConnectionStatus.HttpError || it is ConnectionStatus.NetworkError },
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        ModelsUiState(
            unified = buildUnifiedModels(
                deps.registry.connections.value,
                deps.modelSelection.current.value
            )
                .toImmutableList(),
            hasConnections = deps.registry.connections.value.isNotEmpty(),
            validating = deps.registry.connections.value.any {
                it.second is ConnectionStatus.Validating
            },
        ),
    )

    private val _effects = Channel<ModelsEffect>(Channel.BUFFERED)

    /** One-shot events; collect with Turbine in tests, `LaunchedEffect` in the shell. */
    val effects: Flow<ModelsEffect> = _effects.receiveAsFlow()

    fun pick(model: UnifiedModel) {
        val ref = model.ref
        viewModelScope.launch {
            deps.modelSelection.set(ref)
            if (ref is ModelRef.Cloud) {
                deps.registry.selectModel(ref.connId, ref.modelId)
            }
            _effects.send(ModelsEffect.Picked)
        }
    }

    fun toggleFavorite(model: UnifiedModel) {
        val ref = model.ref as? ModelRef.Cloud ?: return
        viewModelScope.launch { deps.registry.toggleFavorite(ref.connId, ref.modelId) }
    }

    fun retryPersist() = deps.modelSelection.retryPersist()

    /** Revalidates every provider that is not currently connected. */
    fun retry() {
        val ids = deps.registry.connections.value
            .filterNot { it.second is ConnectionStatus.Connected }
            .map { it.first.id }
        viewModelScope.launch { ids.forEach { deps.registry.refresh(it) } }
    }
}
