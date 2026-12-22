package app.frank.chatvm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.frank.chat.ChatStore
import app.frank.models.ModelRef
import app.frank.chat.StoredMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Per-chat screen VM.
 *
 * Deliberate deviation from the single-`UiState` MVI convention (recorded in
 * ViewModel/MVI convention): a streaming turn
 * pushes token flushes into [messages] several times per second while [runStatus],
 * [isRunning] and [streamingMessageId] change independently. Folding everything
 * into one immutable state object would re-emit (and re-diff) the whole transcript
 * on every token tick, so the screen composes these flows separately. The
 * [ChatRunManager] session remains the single source of truth; the VM caches no
 * domain state of its own. A failed turn's error text is not a flow at all: it is
 * persisted on the message ([StoredMessage.errorHeadline]/[StoredMessage.errorDetail])
 * and read from the transcript, so it survives restarts.
 */
class ChatViewModel(
    private val chatId: String,
    private val store: ChatStore,
    runManager: ChatRunManager,
    /** The screen's one [ChatRuntime] — the same object [runManager] resolves turns
     *  against. The UiState combine reads its read models so the assembly lives in
     *  ONE place; no default, the graph always supplies it. */
    runtime: ChatRuntime,
) : ViewModel() {
    private val mgr: ChatRunManager = runManager

    private val session: ChatRunManager.Session = mgr.session(chatId)

    val messages: StateFlow<List<StoredMessage>> = session.messages
    val transcriptRevision: StateFlow<Long> = session.transcriptRevision
    val loaded: StateFlow<Boolean> = session.loaded
    val streamingMessageId: StateFlow<String?> = session.streamingMessageId
    val runStatus: StateFlow<RunStatus> = session.runStatus
    val isRunning: StateFlow<Boolean> = session.isRunning
    val error: StateFlow<String?> = session.error
    val canContinue: StateFlow<Boolean> = session.canContinue

    /** The single assembled UiState the screen collects (one flow instead of a
     *  dozen lifecycle-scoped collects in the shell). */
    val uiState: StateFlow<app.frank.chat.ChatUiState> = chatUiState(
        scope = viewModelScope,
        coreTranscript = session.transcript,
        coreLoaded = loaded,
        coreStreamingId = streamingMessageId,
        coreRunStatus = runStatus,
        coreVmIsRunning = isRunning,
        coreCanContinue = canContinue,
        uiDeps = ChatUiDeps(runtime, store),
        chatId = chatId,
    )

    val sendJob: Job?
        get() = session.sendJob

    val busy: Boolean
        get() = session.busy

    val attachmentScope: CoroutineScope
        get() = mgr.scope

    init {
        mgr.scope.launch {
            session.loadTranscript()
        }
    }

    fun clearError() {
        session.clearError()
    }

    fun send(
        text: String,
        images: List<String> = emptyList(),
        model: () -> String? = { session.activeCloudModel() }
    ) {
        session.send(text, images, model)
    }

    fun editUserMessage(
        id: String,
        newText: String,
        regenerate: Boolean = false,
        model: () -> String? = { session.activeCloudModel() }
    ) {
        session.editUserMessage(id, newText, regenerate, model)
    }

    /** Deletes the user turn and its replies; the removal payload feeds the undo
     *  snackbar ([restoreUserMessage]). */
    suspend fun deleteUserMessage(id: String): UserTurnRemoval? =
        session.deleteUserMessage(id)

    fun restoreUserMessage(removal: UserTurnRemoval) {
        session.restoreUserTurn(removal)
    }

    fun retryFailedAssistant(
        assistantMessageId: String,
        model: () -> String? = { session.activeCloudModel() }
    ): Boolean =
        session.retryFailedAssistant(assistantMessageId, model)

    fun retryLastTurn(model: () -> String? = { session.activeCloudModel() }): Boolean =
        session.retryLastTurn(model)

    fun continueOn(connId: String, modelId: String): Boolean {
        if (busy) return false
        return session.retryLastTurn(
            model = { modelId },
            override = ModelRef.Cloud(connId, modelId),
        )
    }

    fun continueGeneration(model: () -> String? = { session.activeCloudModel() }) {
        session.continueGeneration(model)
    }

    fun rename(title: String, onRenamed: (String) -> Unit = {}): Job? {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return null
        return mgr.scope.launch {
            mgr.ioHop { store.rename(chatId, trimmed) }
            onRenamed(trimmed)
        }
    }

    fun setPersona(personaId: String?): Job =
        mgr.scope.launch {
            mgr.ioHop { store.setPersona(chatId, personaId) }
        }

    fun cancel() {
        session.cancel()
    }
}
