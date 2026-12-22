package app.frank.chatvm

import app.frank.R
import app.frank.StringsResolver
import app.frank.chat.MessageUsage
import app.frank.chat.StoredMessage
import app.frank.chat.markdownCached
import app.frank.chat.parsedMarkdown
import app.frank.llm.ChatEvent
import app.frank.llm.ProviderErrorKind
import app.frank.llm.classifyThrowable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * One round's assistant message while it streams.
 *
 * The round owns its accumulators, its assistant id and every write to that
 * message, so [TurnRunner.runLoop] reads as build → stream → settle → tool
 * round. Each write is a single [TurnObserver] persist-and-mirror call (see
 * [TurnPersist.updateMessage]): the store row and the in-memory transcript are
 * patched in the same step, so a stop tap landing between two writes can no
 * longer leave the DB and the bubble disagreeing.
 *
 * [accept] is the round's whole event contract — status surfaces, the throttled
 * text flush, the tool-progress cadence and error surfacing all live here rather
 * than in the loop.
 */
internal class StreamingRound(
    private val observer: TurnObserver,
    private val strings: StringsResolver,
    /** Text-flush and tool-progress throttle, from the turn's configuration. */
    private val flushIntervalMs: Long,
) {
    private val textBuilder = StringBuilder()
    private val reasoningBuilder = StringBuilder()

    /** Provider usage merged across this round's [ChatEvent.Usage] events. */
    var usage: ChatEvent.Usage? = null
        private set

    /** The round's terminal [ChatEvent.Done], when the stream delivered one. */
    var done: ChatEvent.Done? = null
        private set

    /** True once the round failed: a failure ends the turn, so no tool round runs. */
    var errored = false
        private set

    /** The assistant message this round writes into; created by the first write. */
    private var assistantId: String? = null

    private var lastFlushMs = 0L
    private var dirty = false
    private var lastToolPendingMs = 0L
    private var pendingToolName: String? = null

    /** Routes one stream event into the round. */
    suspend fun accept(ev: ChatEvent) {
        when (ev) {
            is ChatEvent.Token -> {
                observer.setStatus(RunStatus.Thinking("thinking"))
                textBuilder.append(ev.text)
                ensureAssistant()
                val lastChar = ev.text.lastOrNull()
                val terminal = lastChar != null &&
                    (lastChar == '.' || lastChar == '!' || lastChar == '?' || lastChar == '\n')
                dirty = true
                // A sentence end flushes eagerly so the bubble grows in readable
                // steps; everything else rides the shared throttle.
                if (terminal ||
                    System.currentTimeMillis() - lastFlushMs >= flushIntervalMs
                ) {
                    flushText()
                }
            }

            is ChatEvent.Reasoning -> {
                observer.setStatus(RunStatus.Thinking("reasoning"))
                reasoningBuilder.append(ev.text)
            }

            is ChatEvent.ToolCallDelta -> {
                // Throttled tool-progress feedback: the argument stream
                // can be hundreds of chunks per second, so the status write rides
                // the same cadence as the text flush. The name is remembered across
                // deltas — OpenAI sends it once on the first chunk, argument deltas
                // carry none.
                if (ev.toolName != null) pendingToolName = ev.toolName
                val now = System.currentTimeMillis()
                if (now - lastToolPendingMs >= flushIntervalMs) {
                    lastToolPendingMs = now
                    observer.setStatus(RunStatus.ToolPending(pendingToolName))
                }
            }

            is ChatEvent.Usage -> usage = usage.merge(ev)
            is ChatEvent.Done -> done = ev
            is ChatEvent.Error -> fail(headlineFor(ev.kind), detailFor(ev))
        }
    }

    /**
     * Ends a round that produced no usable reply (a failure, or a stream that
     * closed without `Done`): persist whatever text streamed and close the
     * streaming bracket so no later turn is mistaken for this one's.
     */
    suspend fun abandon() {
        flushText()
        observer.setStreamingMessageId(null)
    }

    /**
     * Terminal round without tool calls: settle the message and the turn.
     *
     * The settle gate closes FIRST: from here a stop tap must never flag a
     * complete reply interrupted. Everything else is ONE update — text, reasoning
     * and usage travel together, where the old path wrote them one at a time and
     * a cancellation in between could leave the store and the bubble disagreeing.
     * A round that carried nothing (no text, no reasoning — usage alone does not
     * justify a bubble) has its message removed instead.
     */
    suspend fun settle(done: ChatEvent.Done) {
        observer.markTurnSettled()
        val finalText = textFor(done)
        val finalReasoning = reasoningFor(done)
        var settledId: String? = null
        if (finalText.isNotBlank() || finalReasoning.isNotBlank()) {
            val id = ensureAssistant()
            val billable = messageUsage()
            observer.updateMessage(id) {
                it.withUsage(billable).copy(text = finalText, reasoning = finalReasoning)
            }
            settledId = id
        } else {
            assistantId?.let { observer.removeMessage(it) }
        }
        // H2: the streaming bubble is about to swap to the static markdown path.
        // Parse the final text into the cache FIRST, off-main, so the swap lands on
        // the parsed document instead of a raw-markdown placeholder that reflows
        // once the async parse lands. The list's prewarm deliberately skips the
        // streaming id, so this is the only chance to have it warm before the swap.
        settledId?.let { id ->
            val settledText = observer.messages().firstOrNull { it.id == id }?.text
            if (!settledText.isNullOrBlank() && !markdownCached(id, settledText)) {
                // A parse failure must never strand the bubble in its streaming
                // state: fall back to the async parse path, which renders raw text
                // then recovers.
                withContext(Dispatchers.Default) {
                    runCatching { parsedMarkdown(id, settledText) }
                }
            }
        }
        observer.setStreamingMessageId(null)
        observer.setCanContinue(done.finishReason == "length")
    }

    /**
     * Tool round: persist this round's message with its calls and close its
     * streaming bracket; [TurnRunner.runLoop] then runs the calls. The calls are
     * stored verbatim — a provider-side marker (Gemini's thought signature) rides
     * on them and must survive into the next request.
     */
    suspend fun persistToolCalls(done: ChatEvent.Done) {
        val id = ensureAssistant()
        val billable = messageUsage()
        val roundText = textBuilder.toString()
        val roundReasoning = reasoningFor(done)
        observer.updateMessage(id) {
            it.withUsage(billable).copy(
                text = roundText,
                reasoning = roundReasoning,
                toolCalls = done.toolCalls,
            )
        }
        dirty = false
        observer.setStreamingMessageId(null)
    }

    /**
     * Surfaces a provider failure on the round's message: the partial text stays,
     * the localized [headline] and raw [detail] ride the message (never a
     * transient slot), and [errored] ends the turn after this round.
     */
    suspend fun fail(headline: String, detail: String? = null) {
        errored = true
        observer.setStatus(RunStatus.Error(headline))
        val id = ensureAssistant()
        observer.updateMessage(id) {
            it.copy(
                text = textBuilder.toString(),
                isError = true,
                errorHeadline = headline,
                errorDetail = detail,
            )
        }
        dirty = false
    }

    /** The same exit for a raw stream failure, classified into the headline pair. */
    suspend fun fail(e: Throwable) = fail(
        headline = headlineFor(classifyThrowable(e)),
        detail = e.message?.trim()?.takeIf { it.isNotBlank() },
    )

    /** Persists the text accumulated since the last flush. */
    suspend fun flushText() {
        if (!dirty) return
        val id = assistantId ?: return
        observer.updateMessage(id) { it.copy(text = textBuilder.toString()) }
        dirty = false
        lastFlushMs = System.currentTimeMillis()
    }

    /** The round's message, created on the first write; one per round. */
    private suspend fun ensureAssistant(): String {
        val existing = assistantId
        if (existing != null) return existing
        val msg = StoredMessage(
            role = StoredMessage.ROLE_ASSISTANT,
            text = textBuilder.toString(),
        )
        observer.appendMessage(msg)
        observer.setStreamingMessageId(msg.id)
        assistantId = msg.id
        return msg.id
    }

    /** A provider may deliver the whole reply only on `Done`, with no token events. */
    private fun textFor(done: ChatEvent.Done): String =
        if (textBuilder.isEmpty() && done.content.isNotEmpty()) done.content
        else textBuilder.toString()

    /** Same for reasoning: the `Done` echo fills a round that streamed none. */
    private fun reasoningFor(done: ChatEvent.Done): String =
        if (reasoningBuilder.isEmpty() && done.reasoning.isNotEmpty()) done.reasoning
        else reasoningBuilder.toString()

    /** Provider usage as the message's flat columns; null when nothing billable
     *  was reported. */
    private fun messageUsage(): MessageUsage? = usage?.let { u ->
        MessageUsage(
            inputTokens = u.inputTokens ?: 0,
            cachedReadTokens = u.cachedReadTokens ?: 0,
            cacheWriteTokens = u.cacheWriteTokens ?: 0,
            outputTokens = u.outputTokens ?: 0,
        ).takeIf { it.isPresent }
    }

    /** Localized bubble headline for a provider failure kind. The raw provider text
     *  never lands here — it goes to [detailFor] and the persisted errorDetail. */
    private fun headlineFor(kind: ProviderErrorKind): String = when (kind) {
        ProviderErrorKind.RATE_LIMIT -> strings.resolve(R.string.error_rate_limited)
        ProviderErrorKind.AUTH -> strings.resolve(R.string.error_provider_auth)
        ProviderErrorKind.SERVER -> strings.resolve(R.string.error_provider_server)
        ProviderErrorKind.NETWORK -> strings.resolve(R.string.error_provider_network)
        ProviderErrorKind.STALLED -> strings.resolve(R.string.error_provider_stalled)
        ProviderErrorKind.NON_STREAMING -> strings.resolve(R.string.error_provider_non_streaming)
        ProviderErrorKind.TRUNCATED_STREAM -> strings.resolve(R.string.error_provider_truncated)
        ProviderErrorKind.TOO_LARGE -> strings.resolve(R.string.error_provider_too_large)
        ProviderErrorKind.PROVIDER -> strings.resolve(R.string.error_provider_generic)
        ProviderErrorKind.UNKNOWN -> strings.resolve(R.string.error_turn_failed)
    }

    /** Composed technical detail for Copy and the Details disclosure: HTTP code line
     *  plus the raw provider/exception text. */
    private fun detailFor(ev: ChatEvent.Error): String? = buildString {
        ev.httpCode?.let {
            append("HTTP ").append(it)
            if (ev.detail.isNotBlank()) append('\n')
        }
        append(ev.detail.trim())
    }.trim().ifBlank { null }

    private fun StoredMessage.withUsage(usage: MessageUsage?): StoredMessage =
        if (usage == null) this else copy(
            usageInputTokens = usage.inputTokens,
            usageCachedReadTokens = usage.cachedReadTokens,
            usageCacheWriteTokens = usage.cacheWriteTokens,
            usageOutputTokens = usage.outputTokens,
        )
}
