package app.frank.chatvm

import app.frank.R
import app.frank.chat.StoredMessage
import app.frank.llm.LlmClient
import app.frank.models.ModelRef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import timber.log.Timber

internal class StreamLoop(private val session: ChatRunManager.Session) : TurnObserver {
    private val runtime get() = session.runtime
    private val persist get() = session.persist
    private val tools get() = session.tools

    private val effModelRef: () -> ModelRef? =
        { runtime.modelSelection.current.value }

    fun activeModelId(): String? =
        (effModelRef() as? ModelRef.Cloud)?.modelId

    private val effSystemPrompt: () -> String = label@{
        val enabled = runtime.chatSettings.systemPromptEnabled.value
        if (!enabled) {
            // Safety/logging policy is immutable; the toggle only disables the
            // persona and personalization context blocks.
            TurnRequest.systemPrompt(runtime, base = "", includePersonalization = false)
        } else {
            val repo = runtime.personaRepo
            val chatSession = runCatching { session.store.session(session.chatId) }.getOrNull()
            val base = chatSession?.let { ChatRouter.resolveSystemPrompt(it, repo) }
                ?: repo.current().systemPrompt
            TurnRequest.systemPrompt(runtime, base, includePersonalization = true)
        }
    }

    val streamingMessageId = MutableStateFlow<String?>(null)
    val runStatus = MutableStateFlow<RunStatus>(RunStatus.Idle)
    private val isRunningInternal = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = isRunningInternal
    val error = MutableStateFlow<String?>(null)

    /** True when the last reply was truncated by the provider (finish_reason=length). */
    val canContinue = MutableStateFlow(false)

    private var lastStreamingAssistantId: String? = null

    /** Gate for interruption marking: open for the whole turn (including tool rounds,
     *  where cancelling must flag the partial work), closed the moment the final
     *  reply is complete ([StreamingRound.settle]) — a stop tap landing during the
     *  settle bookkeeping then finds nothing eligible to mark. */
    @Volatile
    private var interruptionEligible = false

    var sendJob: Job? = null
        internal set

    private var turnInFlight = false

    internal val activeNow: Boolean
        get() = turnInFlight || isRunningInternal.value || runStatus.value.running

    val busy: Boolean
        get() = sendJob?.isActive == true || isRunningInternal.value

    // ---- TurnObserver: the runner's writes into this loop's state surfaces. ----

    override fun setCanContinue(value: Boolean) {
        canContinue.value = value
    }

    override fun setStatus(status: RunStatus) {
        runStatus.value = status
        isRunningInternal.value = status.running
        session.refreshActive()
    }

    override fun setRunning(value: Boolean) {
        isRunningInternal.value = value
        session.refreshActive()
    }

    override fun setError(message: String?) {
        error.value = message
    }

    override fun setStreamingMessageId(id: String?) {
        if (id != null) lastStreamingAssistantId = id
        streamingMessageId.value = id
    }

    override fun markTurnSettled() {
        interruptionEligible = false
    }

    override fun messages(): List<StoredMessage> = persist.messages.value

    override suspend fun appendMessage(msg: StoredMessage) {
        persist.appendMessage(msg)
    }

    override suspend fun updateMessage(id: String, patch: (StoredMessage) -> StoredMessage) {
        persist.updateMessage(id, patch)
    }

    override suspend fun removeMessage(id: String) {
        persist.removeMessage(id)
    }

    override fun currentStatus(): RunStatus = runStatus.value

    fun clearError() {
        error.value = null
    }

    /** Same status surface the turn loop's failTurn uses, for failures that happen
     *  before a transcript bubble could exist. The headline is localized; the raw
     *  message stays in the caller's Timber log. */
    private fun failBeforeStream() {
        setStatus(RunStatus.Error(runtime.strings.resolve(R.string.error_turn_failed)))
    }

    internal val runner: TurnRunner by lazy {
        TurnRunner(
            chatId = session.chatId,
            store = session.store,
            llm = session.llmOverride ?: LlmClient(),
            tools = tools.tools,
            strings = runtime.strings,
            systemPrompt = effSystemPrompt,
            toolDefs = tools.toolDefs,
            toolServerName = tools.toolServerName,
            tokenFlushIntervalMs = session.tokenFlushIntervalMs,
            ioHop = session.ioHop,
            parseDispatcher = session.parseDispatcher,
            generationTemperature = { runtime.chatSettings.temperature.value },
            generationMaxTokens = { runtime.chatSettings.maxTokens.value },
            turnTokenBudget = { runtime.chatSettings.maxTurnTokens.value },
            observer = this,
        )
    }

    fun startTurn(
        text: String,
        images: List<String>,
        model: () -> String?,
        override: ModelRef.Cloud? = null,
    ) {
        turnInFlight = true
        // A fresh turn owns interruption marking: the previous turn's assistant id
        // must never be reused as a fallback, or cancelling this turn during
        // "connecting" would mark that older message interrupted.
        interruptionEligible = true
        lastStreamingAssistantId = null
        session.refreshActive()
        sendJob = session.scope.launch {
            try {
                persist.appendUserMessage(text, images)

                val ready = tools.resolveReadyBackend(model, override) ?: run {
                    // No reachable backend: the user message is persisted; retry the
                    // turn on its own once a provider connects again.
                    session.markPendingAutoRetry()
                    return@launch
                }
                session.clearPendingAutoRetry()
                error.value = null

                runner.runTurn(ready)
                // Settled without cancellation: the gate is already closed by
                // markTurnSettled; this clears the stale fallback id.
                lastStreamingAssistantId = null
            } catch (e: CancellationException) {
                markInterrupted()
                throw e
            } catch (e: Exception) {
                // A failure before the stream starts (a photo persist against a full
                // disk, an unexpected resolve error) must surface, not die silently in
                // the app scope: the user message may not even be persisted, so the
                // error status is the only reliable signal.
                Timber.e(e, "chat turn failed before streaming for %s", session.chatId)
                failBeforeStream()
            } finally {
                turnInFlight = false
                session.refreshActive()
            }
        }
    }

    fun startRegenerate(
        id: String,
        trimmed: String,
        model: () -> String?,
        override: ModelRef.Cloud? = null,
    ) {
        turnInFlight = true
        interruptionEligible = true
        lastStreamingAssistantId = null
        session.refreshActive()
        sendJob = session.scope.launch {
            try {
                persist.updateUserTextAndTruncate(id, trimmed)

                val ready = tools.resolveReadyBackend(model, override) ?: run {
                    session.markPendingAutoRetry()
                    return@launch
                }
                session.clearPendingAutoRetry()
                error.value = null

                runner.runTurn(ready)
                // Settled without cancellation: the gate is already closed by
                // markTurnSettled; this clears the stale fallback id.
                lastStreamingAssistantId = null
            } catch (e: CancellationException) {
                markInterrupted()
                throw e
            } catch (e: Exception) {
                Timber.e(e, "chat regenerate failed before streaming for %s", session.chatId)
                failBeforeStream()
            } finally {
                turnInFlight = false
                session.refreshActive()
            }
        }
    }

    /** Continues a truncated reply: reruns the loop over the transcript as-is (the
     *  partial assistant message stays in history, no new user message is added). */
    fun startContinue(model: () -> String?, override: ModelRef.Cloud? = null) {
        turnInFlight = true
        interruptionEligible = true
        lastStreamingAssistantId = null
        session.refreshActive()
        sendJob = session.scope.launch {
            // True once the turn reached runTurn: from there the turn machinery owns
            // canContinue and interruption marking, so the resolve-phase cleanup below
            // must no longer touch them.
            var turnRan = false
            try {
                canContinue.value = false
                val ready = tools.resolveReadyBackend(model, override)
                if (ready == null) return@launch
                turnRan = true
                error.value = null

                runner.runTurn(ready)
                // Settled without cancellation: the gate is already closed by
                // markTurnSettled; this clears the stale fallback id.
                lastStreamingAssistantId = null
            } catch (e: CancellationException) {
                if (!turnRan) canContinue.value = true
                markInterrupted()
                throw e
            } catch (e: Exception) {
                // A failure in the resolve phase (no backend resolved, an unexpected
                // tool error) or before the turn machinery took over must surface: the
                // partial reply is unchanged, so the continue affordance returns and
                // the error status is the only signal.
                Timber.e(e, "chat continue failed before streaming for %s", session.chatId)
                failBeforeStream()
            } finally {
                if (!turnRan) canContinue.value = true
                turnInFlight = false
                session.refreshActive()
            }
        }
    }

    fun cancel() {
        // Nothing is running (e.g. a stale stop tap): there is no stream to interrupt,
        // and marking would corrupt whatever message the stale fallback ids point at.
        if (busy) markInterrupted()
        sendJob?.cancel()
    }

    /** Releases jobs when the manager evicts this session (no transcript writes). */
    internal fun close() {
        sendJob?.cancel()
        sendJob = null
    }

    internal fun markInterrupted() {
        // Settled turns are never eligible: their replies were delivered whole.
        if (!interruptionEligible) return
        val streamingId = streamingMessageId.value ?: lastStreamingAssistantId ?: return
        persist.mutate { list ->
            list.map { if (it.id == streamingId) it.copy(interrupted = true) else it }
                .toMutableList()
        }
        persist.persistInterrupted(streamingId)
    }

    internal fun guardRunning(): Boolean {
        if (!busy) return false
        error.value = runtime.strings.resolve(R.string.chat_busy_hint)
        return true
    }

    internal fun launchSendJob(block: suspend () -> Unit) {
        sendJob = session.scope.launch { block() }
    }
}
