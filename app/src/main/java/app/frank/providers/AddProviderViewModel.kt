package app.frank.providers

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.frank.connections.ConnectionStatus
import app.frank.connections.ProviderChoice
import app.frank.connections.ProviderKind
import app.frank.models.ModelRef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber

data class AddProviderUiState(
    val kind: ProviderKind = ProviderKind.OPENAI_COMPAT,
    val name: String = "",
    val baseUrl: String = ProviderKind.OPENAI_COMPAT.defaultBaseUrl.orEmpty(),
    val apiKey: String = "",
    val connecting: Boolean = false,
    /** The last failed validation status, rendered as the form's inline error
     *  detail (mirroring ProviderDetailScreen). Lives in the state, not in the
     *  composition, so it survives rotation; a new connect attempt clears it. */
    val lastError: ConnectionStatus? = null,
    /** Set once validation returned models to choose from; drives the model-picker step. */
    val validated: ConnectionStatus.Connected? = null,
    val pickedModel: String? = null,
    val favorites: Set<String> = emptySet(),
) {
    val pickingModel: Boolean get() = validated != null && validated.models.isNotEmpty()
}

/** One-shot events the shell renders outside the state. */
sealed interface AddProviderEffect {
    /** Validation returned a non-connected status; the shell renders it via `chipLabel`. */
    data class ShowStatus(val status: ConnectionStatus) : AddProviderEffect

    /** Validation threw; the shell shows the generic connect-failed message. */
    data object ConnectFailed : AddProviderEffect

    /** The connection was committed; the shell navigates back. */
    data object Done : AddProviderEffect
}

private data class ConnectionSnapshot(
    val kind: ProviderKind,
    val name: String,
    val baseUrlOverride: String?,
    val apiKey: String,
)

/**
 * Form + network validation for adding a provider. Validation runs in
 * [viewModelScope], so it survives recomposition and only dies with the VM
 * (leaving the backstack), never mid-flight on a config change.
 *
 * The API key deliberately lives only in this in-memory state — no
 * [androidx.lifecycle.SavedStateHandle], so a secret is never written to disk.
 */
class AddProviderViewModel(
    private val deps: ProvidersScreenDeps,
) : ViewModel() {

    private val registry = deps.registry

    private val _state = MutableStateFlow(AddProviderUiState())
    val state: StateFlow<AddProviderUiState> = _state

    private val _effects = Channel<AddProviderEffect>(Channel.BUFFERED)

    /** Guards against a double-tap on Save (or on model rows in the onboarding
     *  picker, which commits on tap) landing as two connections. */
    private var committing = false
    private var validatedSnapshot: ConnectionSnapshot? = null

    /** One-shot events; collect with Turbine in tests, `rememberEffectSnackbarHost` in the shell. */
    val effects: Flow<AddProviderEffect> = _effects.receiveAsFlow()

    fun setChoice(choice: ProviderChoice) = _state.update { s ->
        if (choice.baseUrl == null) {
            // Kind-only pick: a user-edited URL survives, a default-for-default swap follows the kind.
            val baseUrl =
                if (s.baseUrl == s.kind.defaultBaseUrl) choice.resolvedBaseUrl else s.baseUrl
            s.copy(kind = choice.kind, baseUrl = baseUrl)
        } else {
            // A vendor preset is an explicit endpoint choice: it always fills the URL.
            s.copy(kind = choice.kind, baseUrl = choice.baseUrl)
        }
    }

    fun setName(value: String) = _state.update { it.copy(name = value) }

    fun setBaseUrl(value: String) = _state.update { it.copy(baseUrl = value) }

    fun setApiKey(value: String) = _state.update { it.copy(apiKey = value) }

    /** Back from the model-picker step returns to the form. */
    fun dismissPicker() = _state.update { it.copy(validated = null) }

    fun pickModel(modelId: String?) = _state.update { it.copy(pickedModel = modelId) }

    fun toggleFavorite(modelId: String) = _state.update { s ->
        val favorites = if (modelId in s.favorites) s.favorites - modelId else s.favorites + modelId
        s.copy(favorites = favorites)
    }

    /**
     * Validates the form. [fallbackName] is the localized preset-or-kind label the
     * screen resolves (the VM has no resource access) and is used when the name
     * field is blank.
     */
    fun connect(fallbackName: String) {
        val s = _state.value
        if (s.connecting) return
        val snapshot = ConnectionSnapshot(
            kind = s.kind,
            name = s.name.ifBlank { fallbackName }.trim(),
            baseUrlOverride = s.baseUrlOverride(),
            apiKey = s.apiKey.trim(),
        )
        _state.update { it.copy(connecting = true, lastError = null) }
        viewModelScope.launch {
            try {
                val status = registry.validate(
                    snapshot.kind,
                    snapshot.baseUrlOverride,
                    snapshot.apiKey,
                )
                when {
                    status is ConnectionStatus.Connected && status.models.isEmpty() ->
                        commit(
                            status,
                            snapshot,
                            modelId = null,
                            favorites = emptySet(),
                        )

                    status is ConnectionStatus.Connected -> {
                        validatedSnapshot = snapshot
                        _state.update { it.copy(validated = status) }
                    }

                    else -> {
                        _state.update { it.copy(lastError = status) }
                        _effects.send(AddProviderEffect.ShowStatus(status))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _effects.send(AddProviderEffect.ConnectFailed)
            } finally {
                _state.update { it.copy(connecting = false) }
            }
        }
    }

    fun confirmModel() {
        val s = _state.value
        val status = s.validated ?: return
        val snapshot = validatedSnapshot ?: return
        commit(status, snapshot, s.pickedModel, s.favorites)
    }

    fun skipModel() {
        val s = _state.value
        val status = s.validated ?: return
        val snapshot = validatedSnapshot ?: return
        commit(status, snapshot, modelId = null, favorites = s.favorites)
    }

    /** Onboarding picker: the first tap commits through [confirmModel]; later
     *  taps land here and re-point the default model of the committed
     *  connection in place. */
    fun reselectModel(connId: String, modelId: String) {
        viewModelScope.launch {
            registry.selectModel(connId, modelId)
            deps.modelSelection.set(ModelRef.Cloud(connId, modelId))
        }
    }

    /** Onboarding picker: once the connection is committed, favorites flip
     *  straight through to the store (settings commits them with the form's
     *  Save; the wizard has no second confirm step). */
    fun toggleCommittedFavorite(connId: String, modelId: String) {
        viewModelScope.launch { registry.toggleFavorite(connId, modelId) }
    }

    private fun commit(
        status: ConnectionStatus.Connected,
        snapshot: ConnectionSnapshot,
        modelId: String?,
        favorites: Set<String>,
    ) {
        if (committing) return
        committing = true
        viewModelScope.launch {
            try {
                val connId = registry.commitConnection(
                    status = status,
                    kind = snapshot.kind,
                    name = snapshot.name,
                    baseUrlOverride = snapshot.baseUrlOverride,
                    apiKey = snapshot.apiKey,
                    modelId = modelId,
                    favoriteModels = favorites,
                )
                if (modelId != null) deps.modelSelection.set(ModelRef.Cloud(connId, modelId))
                _effects.send(AddProviderEffect.Done)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Keystore/DataStore IO failures must not kill the process mid-add:
                // surface them like any other failed connect.
                Timber.e(e, "commitConnection failed")
                _effects.send(AddProviderEffect.ConnectFailed)
            } finally {
                committing = false
            }
        }
    }

    private fun AddProviderUiState.baseUrlOverride(): String? = baseUrl.trim().ifBlank { null }
}
