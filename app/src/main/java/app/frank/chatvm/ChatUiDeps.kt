package app.frank.chatvm

import app.frank.chat.ChatSession
import app.frank.chat.ChatUiState
import app.frank.chat.ChatStore
import app.frank.chat.StoredMessage
import app.frank.connections.ConnectionStatus
import app.frank.connections.ProviderConnection
import app.frank.models.ModelRef
import app.frank.personas.Persona
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/** The read-model dependencies the chat's [ChatUiState] assembly needs beyond the
 *  VM's own turn state: the screen's one [ChatRuntime] — the same object the turn
 *  resolves against — plus the chat store, so the UiState combine lives in ONE
 *  place. Non-null by construction: a chat that could not supply these
 *  could not run a turn either. */
internal class ChatUiDeps(runtime: ChatRuntime, store: ChatStore) {
    private val personaRepo = runtime.personaRepo

    val personas: StateFlow<List<Persona>> = personaRepo.personas
    val connections: StateFlow<List<Pair<ProviderConnection, ConnectionStatus>>> =
        runtime.registry.connections
    val currentModel: StateFlow<ModelRef?> = runtime.modelSelection.current
    val sessions: StateFlow<List<ChatSession>> =
        store.sessions

    fun activePersonaId(sessionPersonaId: String?): String =
        sessionPersonaId ?: personaRepo.current().id
}

private data class ChatCore(
    val messages: List<StoredMessage>,
    val loaded: Boolean,
    val streamingId: String?,
    val runStatus: RunStatus,
    val vmIsRunning: Boolean,
    val transcriptRevision: Long,
    val canContinue: Boolean,
)

private data class ChatSurroundings(
    val personas: List<Persona>,
    val connections: List<Pair<ProviderConnection, ConnectionStatus>>,
    val currentModelRef: ModelRef?,
    val chat: ChatSession?,
)

/**
 * The one [ChatUiState] assembly: the VM's turn state combined with the screen's
 * surroundings (personas, connections, model selection, the chat's session row).
 * The shell collects this single flow instead of a dozen lifecycle-scoped ones.
 */
internal fun chatUiState(
    scope: kotlinx.coroutines.CoroutineScope,
    coreTranscript: StateFlow<TranscriptSnapshot>,
    coreLoaded: StateFlow<Boolean>,
    coreStreamingId: StateFlow<String?>,
    coreRunStatus: StateFlow<RunStatus>,
    coreVmIsRunning: StateFlow<Boolean>,
    coreCanContinue: StateFlow<Boolean>,
    uiDeps: ChatUiDeps,
    chatId: String,
): StateFlow<ChatUiState> {
    // Messages and their revision enter through ONE flow (the atomic
    // TranscriptSnapshot published by TurnPersist.mutate), so every emission
    // below carries a consistent pair — re-combining them as separate flows
    // would transiently pair a bumped revision with the pre-write transcript.
    val core = combine(
        coreTranscript, coreLoaded, coreStreamingId, coreRunStatus, coreVmIsRunning,
    ) { transcript, loaded, streamingId, runStatus, vmIsRunning ->
        ChatCore(
            transcript.messages, loaded, streamingId, runStatus, vmIsRunning,
            transcript.revision, false,
        )
    }
    val core2 = combine(
        core, coreCanContinue,
    ) { c, canContinue ->
        c.copy(canContinue = canContinue)
    }
    val surroundings = combine(
        uiDeps.personas, uiDeps.connections, uiDeps.currentModel, uiDeps.sessions,
    ) { personas, connections, model, sessions ->
        ChatSurroundings(
            personas, connections, model,
            sessions.firstOrNull { it.id == chatId },
        )
    }
    return combine(core2, surroundings) { c, s ->
        ChatUiState(
            chat = s.chat,
            messages = c.messages,
            loaded = c.loaded,
            streamingId = c.streamingId,
            runStatus = c.runStatus,
            vmIsRunning = c.vmIsRunning,
            transcriptRevision = c.transcriptRevision,
            canContinue = c.canContinue,
            personas = s.personas,
            connections = s.connections,
            currentModelRef = s.currentModelRef,
            activePersonaId = uiDeps.activePersonaId(s.chat?.personaId),
        )
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), ChatUiState())
}
