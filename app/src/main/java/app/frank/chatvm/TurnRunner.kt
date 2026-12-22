package app.frank.chatvm

import app.frank.R
import app.frank.StringsResolver
import app.frank.chat.ChatStore
import app.frank.chat.StoredMessage
import app.frank.connections.ConnectionStatus
import app.frank.connections.ProviderConnection
import app.frank.connections.ProviderKind
import app.frank.context.TokenCounter
import app.frank.llm.ChatCompletionRequest
import app.frank.llm.LlmClient
import app.frank.llm.ToolDef
import app.frank.tools.ConfirmationGateState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOn
import timber.log.Timber
import java.util.Optional

private const val MAX_ROUNDS = 32

private const val MAX_CACHED_PHOTOS = 12

data class ReadyBackend(
    val baseUrl: String,
    val key: String,
    val model: String,
    val kind: ProviderKind,
    /** Real context window advertised by /models for [model], when known. */
    val contextTokens: Int? = null,
)

/** The turn-state surfaces a [TurnRunner] drives: status, running/streaming flags,
 *  error slot, interruption settle gate, and the transcript snapshot it reads and
 *  writes through. Kept as an interface so the runner does not need a parameter
 *  wall of callbacks; the chat session's [StreamLoop] is the production impl.
 *
 *  The message writes are persist-and-mirror pairs ([TurnPersist.appendMessage],
 *  [TurnPersist.updateMessage], [TurnPersist.removeMessage]): one call patches the
 *  store row and the in-memory transcript together, so no caller can split them
 *  under cancellation. */
internal interface TurnObserver {
    fun setCanContinue(value: Boolean)

    fun setStatus(status: RunStatus)

    fun setRunning(value: Boolean)

    fun setError(message: String?)

    fun setStreamingMessageId(id: String?)

    fun markTurnSettled()

    fun messages(): List<StoredMessage>

    fun currentStatus(): RunStatus

    suspend fun appendMessage(msg: StoredMessage)

    suspend fun updateMessage(id: String, patch: (StoredMessage) -> StoredMessage)

    suspend fun removeMessage(id: String)
}

internal class TurnRunner(
    private val chatId: String,
    private val store: ChatStore,
    private val llm: LlmClient,
    private val tools: ToolExecutorPort,
    private val strings: StringsResolver = StringsResolver.placeholder,
    private val systemPrompt: () -> String,
    private val toolDefs: () -> List<ToolDef>,
    private val toolServerName: (String) -> String?,
    internal val tokenFlushIntervalMs: Long = 150L,
    private val ioHop: IoHop = IoHop.Default,
    /** Dispatcher the stream's chunk parsing runs on: the app scope collects on
     *  Main.immediate, and SSE JSON decoding is per-chunk CPU work that must not
     *  land there. Tests pass a deterministic dispatcher. */
    private val parseDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val generationTemperature: () -> Float? = { null },
    private val generationMaxTokens: () -> Int? = { null },
    /** Soft per-turn token budget (billed tokens across all rounds); null = unlimited.
     *  The gate checks tokens already spent between rounds and pre-flights each round's
     *  input-token estimate against the remaining budget, so even a first round that
     *  alone exceeds the budget is stopped before the request is billed. Rounds whose
     *  provider reports no usage fall back to that same local estimate, keeping the
     *  ceiling engaged on endpoints that never send usage events in stream mode (or
     *  when a gateway retry strips stream_options). The estimate counts input tokens
     *  only, with the same tokenizer and per-message mass rules the history trimmer
     *  uses — a round's output tokens are invisible to it until a usage event lands. */
    private val turnTokenBudget: () -> Long? = { null },
    private val observer: TurnObserver,
) {

    private suspend fun <T> onIo(block: () -> T): T = ioHop(block)

    private suspend fun <T> onIoSuspend(block: suspend () -> T): T = ioHop.invokeSuspend(block)

    private val photoCache = object : LinkedHashMap<String, Optional<String>>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Optional<String>>): Boolean =
            size > MAX_CACHED_PHOTOS
    }

    /** This chat's destructive-confirm state; reset at the start of every user turn. */
    private val confirmationGate = ConfirmationGateState()

    /** Static-prefix token count, computed lazily per turn and reused while its inputs
     *  (composed prompt + tool names) stay the same — see [StaticPrefixTokens]. */
    private val staticPrefix = StaticPrefixTokens()

    private val historyFold = HistoryFold(chatId, store, llm, parseDispatcher)

    private val toolRound = ToolCallRound(
        tools = tools,
        strings = strings,
        toolServerName = toolServerName,
        confirmationGate = confirmationGate,
        ioHop = ioHop,
        setStatus = observer::setStatus,
        appendMessage = observer::appendMessage,
    )

    suspend fun runTurn(ready: ReadyBackend) {
        observer.setCanContinue(false)
        try {
            staticPrefix.reset()
            observer.setStatus(RunStatus.Thinking("connecting"))
            runLoop(ready)
            if (observer.currentStatus() !is RunStatus.Error) observer.setStatus(RunStatus.Idle)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Failures outside the stream flow (DB writes, photo decoding, tools)
            // must surface in the transcript, not crash the app scope. The headline
            // is localized; the raw message rides in the copied detail.
            Timber.e(e, "chat turn failed for %s", chatId)
            failTurn(
                strings.resolve(R.string.error_turn_failed),
                e.message?.trim()?.takeIf { it.isNotBlank() },
            )
        } finally {
            observer.setRunning(false)
            observer.setStreamingMessageId(null)
            if (observer.currentStatus() !is RunStatus.Error) observer.setStatus(RunStatus.Idle)
            try {
                if (store.sessionSyncIntervalMs > 0L) onIo { store.syncSession(chatId) }
            } catch (e: CancellationException) {
                // A cancelled turn must not log its own cancellation as a sync failure.
                throw e
            } catch (e: Exception) {
                Timber.e(e, "syncSession failed for %s", chatId)
            }
        }
    }

    private suspend fun failTurn(headline: String, detail: String? = null) {
        observer.setStatus(RunStatus.Error(headline))
        val bubble = StoredMessage(
            role = StoredMessage.ROLE_ASSISTANT,
            isError = true,
            errorHeadline = headline,
            errorDetail = detail,
        )
        runCatching {
            observer.appendMessage(bubble)
        }.onFailure { Timber.e(it, "error bubble persist failed for %s", chatId) }
    }

    /** Shared budget-abort tail for both gates (post-round spend and pre-flight
     *  estimate): one place keeps the status and failure bubble in step. */
    private suspend fun budgetAbort(message: String) {
        observer.setError(message)
        failTurn(message)
    }

    sealed interface ResolveResult {
        data class Ready(val backend: ReadyBackend) : ResolveResult
        object CloudFallthrough : ResolveResult
    }

    suspend fun resolveReadyBackend(
        registryProvider: () -> Pair<ProviderConnection, ConnectionStatus>?,
        model: () -> String?,
        apiKeyOf: suspend (String) -> String?,
    ): ResolveResult {
        registryProvider()?.let { (conn, status) ->
            if (status is ConnectionStatus.Connected) {
                val key = apiKeyOf(conn.id)
                val resolved = model() ?: conn.modelId
                val base = conn.baseUrl
                if (key != null && resolved != null && base != null) {
                    return ResolveResult.Ready(
                        ReadyBackend(
                            baseUrl = base,
                            key = key,
                            model = resolved,
                            kind = conn.kind,
                            contextTokens = status.models.firstOrNull { it.id == resolved }?.context,
                        ),
                    )
                }
            }
        }
        return ResolveResult.CloudFallthrough
    }

    /** The outgoing request plus its local input-token estimate: static prefix
     *  (system prompt + tool schemas) plus the trimmed history, all counted by the
     *  same tokenizer pass that trimmed the history — no second tokenization. */
    private class BuiltRequest(val req: ChatCompletionRequest, val inputEstimate: Long)

    private suspend fun buildRequest(
        ready: ReadyBackend,
        staticTokens: Int,
        systemPromptText: String,
        toolDefsList: List<ToolDef>,
    ): BuiltRequest {
        // Photo decoding (readBytes + Base64), token counting and the occasional
        // history fold (a small LLM call) are blocking/CPU/network work off Main.
        return onIoSuspend {
            val counter = TokenCounter.forCloud(ready.model, ready.kind)
            val effectiveMaxTokens = MessageMapper.clampOutputTokens(
                ready.kind,
                ready.contextTokens,
                generationMaxTokens(),
            )
            val trimmed = MessageMapper.trimCloudHistory(
                MessageMapper.chatFileToApi(
                    observer.messages(),
                    systemPromptText,
                    imageResolver = { ref ->
                        if (ref.startsWith("data:")) ref
                        // getOrPut cannot cache a null mapping, so misses are stored as
                        // Optional.empty() — an evicted photo is resolved once, not
                        // re-read from disk on every tool round.
                        else photoCache.getOrPut(ref) { Optional.ofNullable(store.photoDataUrl(ref)) }
                            .orElse(null)
                    },
                ),
                MessageMapper.cloudHistoryBudget(
                    kind = ready.kind,
                    modelContextTokens = ready.contextTokens,
                    staticTokens = staticTokens,
                    maxOutputTokens = effectiveMaxTokens,
                ),
                counter,
            )
            // Extend the rolling fold when the trim boundary moved past what the
            // session's summary covers: one small model call folds the dropped prefix
            // in. A failed fold is not fatal — the turn proceeds on the old summary.
            val foldedPrompt = historyFold.extendIfNeeded(ready, trimmed)
            val systemWithFold = foldedPrompt?.let { fold ->
                trimmed.messages.firstOrNull { it.role == "system" }?.let { sys ->
                    val text = (sys.content as? kotlinx.serialization.json.JsonPrimitive)?.content
                    if (text != null) {
                        sys.copy(content = kotlinx.serialization.json.JsonPrimitive(text + "\n\n" + fold))
                    } else sys
                }
            }
            val messages = if (systemWithFold != null && trimmed.messages.firstOrNull()?.role == "system") {
                listOf(systemWithFold) + trimmed.messages.drop(1)
            } else trimmed.messages
            val tools = toolDefsList.takeIf { it.isNotEmpty() }
            BuiltRequest(
                ChatCompletionRequest(
                    model = ready.model,
                    messages = messages,
                    tools = tools,
                    stream = true,
                    temperature = generationTemperature()?.toDouble(),
                    maxTokens = effectiveMaxTokens,
                    // ToolCallRound runs each batch in deterministic order; tell
                    // OpenAI-compatible providers we do not consume parallel calls.
                    parallelToolCalls = if (tools != null) false else null,
                ),
                staticTokens.toLong() + trimmed.tokens +
                    (foldedPrompt?.let { counter.count(it) } ?: 0),
            )
        }
    }

    private suspend fun runLoop(ready: ReadyBackend) {
        // The destructive-confirmation gate is per user turn: this message (or an
        // explicit retry) is the evidence a model's confirm:true may lean on. The
        // instance is per runner (hence per chat), so concurrent chats cannot clear or
        // poison each other's refusal.
        confirmationGate.onUserTurnStart()
        var capped = true
        var round = 0
        val budget = turnTokenBudget()
        val accounting = StreamAccounting(ready.model)
        while (round < MAX_ROUNDS) {
            round++
            if (budget != null && accounting.turnTokens > budget) {
                // Soft spend ceiling: stop before paying for another round and say so.
                budgetAbort(strings.resolve(R.string.error_token_budget, budget))
                capped = false
                break
            }
            // The composed system prompt and the tool set are read once per round: the
            // static prefix costs a full tokenizer pass, so it is memoized — but only
            // while both inputs are unchanged. A mid-turn remember_fact or weekly
            // refresh rewrites the prompt, and a cached count would then size the
            // history against the wrong budget.
            val promptText = systemPrompt()
            val defs = toolDefs()
            val staticTokens = staticPrefix.count(promptText, defs) { text, list ->
                onIoSuspend {
                    val counter = TokenCounter.forCloud(ready.model, ready.kind)
                    counter.count(text) + counter.toolDefTokens(list)
                }
            }
            observer.setStatus(RunStatus.Thinking("connecting"))
            val built = buildRequest(ready, staticTokens, promptText, defs)

            // Pre-flight the budget: the spent-only gate above lets a first round bill
            // a full-context request before any tokens are counted. The estimate is
            // input-only, so a round that fits its input but overruns on output still
            // overshoots by one round — the post-round gate catches it after the fact.
            var roundEstimate = 0L
            if (budget != null) {
                roundEstimate = built.inputEstimate
                if (accounting.turnTokens + roundEstimate > budget) {
                    budgetAbort(
                        strings.resolve(
                            R.string.error_token_budget_oversize,
                            roundEstimate,
                            budget
                        ),
                    )
                    capped = false
                    break
                }
            }

            // One round owns its message: the accumulators, the assistant id and
            // every write to it live in StreamingRound, never in this loop.
            val streaming = StreamingRound(
                observer = observer,
                strings = strings,
                flushIntervalMs = tokenFlushIntervalMs,
            )
            llm.streamChat(ready.baseUrl, ready.key, built.req, ready.kind)
                // The client's SSE read loop and per-chunk JSON decode run here, not on
                // the collecting scope (Main.immediate).
                .flowOn(parseDispatcher)
                .catch { e ->
                    if (e is CancellationException) throw e
                    streaming.fail(e)
                }
                .collect { ev -> streaming.accept(ev) }

            accounting.recordUsage(streaming.usage)
            if (budget != null && streaming.usage?.inputTokens == null) {
                accounting.recordMissingInputEstimate(roundEstimate)
            }

            // A failed round or a stream that closed without its terminal Done ends
            // the turn on whatever already streamed.
            val done = if (streaming.errored) null else streaming.done
            if (done == null) {
                streaming.abandon()
                capped = false
                break
            }
            if (done.toolCalls.isEmpty()) {
                streaming.settle(done)
                capped = false
                break
            }
            streaming.persistToolCalls(done)
            toolRound.execute(done.toolCalls)
        }
        if (capped) {
            // Surface the cap in the transcript, not just the transient error slot.
            val msg = strings.resolve(R.string.error_max_rounds, MAX_ROUNDS)
            observer.setError(msg)
            failTurn(msg)
        }
    }
}
