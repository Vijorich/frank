package app.frank.chat

import app.frank.chatvm.RunStatus
import app.frank.connections.ConnectionStatus
import app.frank.connections.ProviderConnection
import app.frank.models.ModelRef
import app.frank.personas.Persona

/** Everything [ChatContent] renders; assembled once by the chat VM's UiState
 *  combine. Deliberately not @Immutable: the VM rebuilds it on every
 *  streaming emission, so structural equality would deep-compare [messages] per
 *  token. Strong skipping's identity check on the fresh instance fails in O(1)
 *  and recomposes, same outcome. */
data class ChatUiState(
    val chat: ChatSession? = null,
    val messages: List<StoredMessage> = emptyList(),
    val loaded: Boolean = false,
    val streamingId: String? = null,
    val runStatus: RunStatus = RunStatus.Idle,
    val vmIsRunning: Boolean = false,
    /** Bumped after each settled transcript write (see TurnPersist); the
     *  context-usage recompute keys on this instead of message content or a
     *  settle delay. Always paired with [messages]: both enter the UiState
     *  combine through one atomic snapshot flow, so a bumped revision never
     *  travels with a stale transcript. */
    val transcriptRevision: Long = 0,
    val canContinue: Boolean = false,
    val personas: List<Persona> = emptyList(),
    val connections: List<Pair<ProviderConnection, ConnectionStatus>> = emptyList(),
    val currentModelRef: ModelRef? = null,
    val activePersonaId: String = "",
)
