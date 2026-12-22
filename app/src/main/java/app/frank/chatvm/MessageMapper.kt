package app.frank.chatvm

import app.frank.chat.StoredMessage
import app.frank.connections.ProviderKind
import app.frank.context.TokenCounter
import app.frank.llm.ChatMessageDto
import app.frank.llm.ContentPart
import app.frank.llm.DEFAULT_OUTPUT_TOKENS
import app.frank.llm.FunctionCallDto
import app.frank.llm.ToolCallDto
import app.frank.tools.ensureErrorPrefix
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import timber.log.Timber

object MessageMapper {

    fun chatFileToApi(
        messages: List<StoredMessage>,
        systemPrompt: String,
        imageResolver: (String) -> String? = { it },
    ): List<ChatMessageDto> {
        val sys = ChatMessageDto.of(
            role = "system",
            text = systemPrompt,
        )
        return listOf(sys) + repairToolRounds(messages.mapNotNull { it.toApi(imageResolver) })
    }

    fun repairToolRounds(messages: List<ChatMessageDto>): List<ChatMessageDto> {
        if (messages.none { !it.toolCalls.isNullOrEmpty() } && messages.none { it.role == "tool" }) return messages
        val out = mutableListOf<ChatMessageDto>()
        var openCalls: List<ToolCallDto> = emptyList()
        val answered = HashSet<String>()
        for (m in messages) {
            when (m.role) {
                "assistant" -> {
                    flushUnanswered(out, openCalls, answered)
                    out += m
                    openCalls = m.toolCalls.orEmpty()
                    answered.clear()
                }

                "tool" -> {
                    val id = m.toolCallId
                    if (id != null && openCalls.any { it.id == id }) {
                        out += m
                        answered += id
                    }
                }

                else -> {
                    flushUnanswered(out, openCalls, answered)
                    out += m
                    openCalls = emptyList()
                }
            }
        }
        flushUnanswered(out, openCalls, answered)
        return out
    }

    private fun flushUnanswered(
        out: MutableList<ChatMessageDto>,
        calls: List<ToolCallDto>,
        answered: Set<String>,
    ) {
        if (calls.isEmpty()) return
        for (call in calls) {
            if (call.id in answered) continue
            out += ChatMessageDto(
                role = "tool",
                content = JsonPrimitive(interruptedToolResult(call.function.name)),
                toolCallId = call.id,
                name = call.function.name,
            )
        }
    }

    /** Synthetic result for a tool call whose execution was interrupted (cancellation
     *  or process death between the tool's effect and its persisted result row). It
     *  must be honest about the uncertainty: a bland "no result" reads as "nothing
     *  happened", and the model then reasonably repeats the call — duplicating a meal
     *  log or a shopping item that DID land. */
    private fun interruptedToolResult(name: String?): String =
        "[no result recorded: the turn was interrupted while " + (name ?: "a tool") +
            " was executing; the tool may already have taken effect. Verify with the " +
            "matching read/search tool before repeating it]"

    private fun StoredMessage.toApi(imageResolver: (String) -> String?): ChatMessageDto? =
        when (role) {
            "user" -> {
                val parts = buildList {
                    if (text.isNotBlank()) add(ContentPart.text(text))
                    images.forEach { img -> imageResolver(img)?.let { add(ContentPart.image(it)) } }
                }
                if (parts.isEmpty()) null else ChatMessageDto.of(role = "user", parts = parts)
            }

            "assistant" -> if (text.isBlank() && toolCalls.isEmpty()) null else ChatMessageDto(
                role = "assistant",
                content = if (text.isNotBlank()) JsonPrimitive(text) else null,
                toolCalls = toolCalls.ifEmpty { null }?.map {
                    ToolCallDto(
                        id = it.id,
                        type = it.type,
                        function = FunctionCallDto(
                            it.function.name,
                            it.function.arguments,
                            it.function.thoughtSignature,
                            it.function.thinkingBlocks,
                        )
                    )
                },
            )

            "tool" -> if (toolCallId == null) null else ChatMessageDto(
                role = "tool",
                // Failure is structural on the wire: the stored flag (or a producer that
                // only set the flag on its own result type) must not depend on the prose
                // carrying the prefix already.
                content = JsonPrimitive(if (isError) ensureErrorPrefix(text) else text),
                toolCallId = toolCallId,
                name = toolName,
            )

            else -> null
        }

    fun cloudContextTokens(kind: ProviderKind): Int = when (kind) {
        ProviderKind.OPENAI_COMPAT -> 128_000
        ProviderKind.ANTHROPIC_COMPAT -> 200_000
        // Every current Gemini model is >= 1M tokens; 200k keeps requests inside the
        // documented free-tier rate limits rather than the raw window.
        ProviderKind.GEMINI_COMPAT -> 200_000
    }

    /**
     * Budget for the outgoing history: the model's real context window when /models
     * advertised one ([modelContextTokens]), otherwise the per-kind fallback. Reserves
     * [OUTPUT_HEADROOM_TOKENS] or the caller's configured output cap, whichever is
     * larger (clamped so a tiny window never discards the advertised context and falls
     * back to a larger one), leaving at least [MIN_HISTORY_BUDGET].
     */
    fun cloudBudgetTokens(
        kind: ProviderKind,
        modelContextTokens: Int? = null,
        maxOutputTokens: Int? = null,
    ): Int {
        val window = outputWindow(kind, modelContextTokens)
        val clampedOutput = clampOutputTokens(kind, modelContextTokens, maxOutputTokens) ?: 0
        val headroom = maxOf(OUTPUT_HEADROOM_TOKENS, clampedOutput)
            .coerceAtMost((window - MIN_HISTORY_BUDGET).coerceAtLeast(0))
        return window - headroom
    }

    /** The advertised context window when plausibly real; nonsensically small
     *  `/models` values fall back to the per-kind default. */
    private fun outputWindow(kind: ProviderKind, modelContextTokens: Int?): Int =
        modelContextTokens?.takeIf { it > MIN_HISTORY_BUDGET } ?: cloudContextTokens(kind)

    /** Clamps a configured max-token override so it cannot exceed the model's context
     *  window minus the minimum history floor. Null stays null (provider default). */
    fun clampOutputTokens(
        kind: ProviderKind,
        modelContextTokens: Int?,
        maxOutputTokens: Int?,
    ): Int? = maxOutputTokens?.takeIf { it > 0 }?.coerceAtMost(
        (outputWindow(kind, modelContextTokens) - MIN_HISTORY_BUDGET).coerceAtLeast(1)
    )

    private const val OUTPUT_HEADROOM_TOKENS = DEFAULT_OUTPUT_TOKENS

    /** History budget once the static prefix (system prompt + tool schemas) is paid for. */
    fun cloudHistoryBudget(
        kind: ProviderKind,
        modelContextTokens: Int?,
        staticTokens: Int,
        maxOutputTokens: Int? = null,
    ): Int =
        (cloudBudgetTokens(kind, modelContextTokens, maxOutputTokens) - staticTokens).coerceAtLeast(
            MIN_HISTORY_BUDGET
        )

    private const val MIN_HISTORY_BUDGET = 1_024

    /** Trimmed history plus the token mass of everything it keeps, so callers can
     *  estimate the request size without tokenizing the same messages a second time.
     *  [tokens] covers the non-system messages only — the system prompt is paid by
     *  the caller as part of its static prefix. */
    data class TrimmedHistory(
        val messages: List<ChatMessageDto>,
        val tokens: Int,
        /** Wire messages the size pass removed from the front — the fold's raw
         *  material; empty when nothing was trimmed. */
        val dropped: List<ChatMessageDto> = emptyList(),
    )

    /**
     * Drops the oldest rounds atomically (a tool round travels with its results) until
     * the history fits [budgetTokens] counted with the real [counter]. The newest group
     * is never dropped and its user/assistant text is never rewritten: silently
     * answering an older message is worse than an oversized request. If that newest
     * round alone exceeds the budget, its oversized tool results are replaced with
     * [TOOL_RESULT_STUB] — a tool payload is the one part the model can re-request with
     * a narrower range or query, whereas a dropped user turn cannot be recovered.
     */
    fun trimCloudHistory(
        messages: List<ChatMessageDto>,
        budgetTokens: Int,
        counter: TokenCounter,
    ): TrimmedHistory {
        if (messages.size <= 2) {
            return TrimmedHistory(
                messages,
                messages.filter { it.role != "system" }.sumOf { tokenMass(it, counter) })
        }
        val system = if (messages.first().role == "system") messages.first() else null
        val rest = if (system != null) messages.drop(1) else messages
        val groups = mutableListOf<MutableList<ChatMessageDto>>()
        var roundOpen = false
        for (m in rest) {
            if (roundOpen && m.role == "tool") {
                groups.last() += m
                continue
            }
            groups += mutableListOf(m)
            roundOpen = m.role == "assistant" && !m.toolCalls.isNullOrEmpty()
        }
        if (groups.isEmpty()) {
            return TrimmedHistory(
                messages,
                messages.filter { it.role != "system" }.sumOf { tokenMass(it, counter) })
        }
        // A single older group larger than the whole budget can never fit: it is
        // skipped (with a log); the newest one is kept regardless — see the KDoc.
        val oversizedDropped = mutableListOf<List<ChatMessageDto>>()
        val sized = groups.mapIndexedNotNull { index, g ->
            val tokens = g.sumOf { tokenMass(it, counter) }
            if (tokens > budgetTokens && groups.size > 1 && index < groups.lastIndex) {
                Timber.w(
                    "trimCloudHistory: dropping oversized round (~%d tokens > %d budget)",
                    tokens,
                    budgetTokens
                )
                oversizedDropped += g
                null
            } else {
                g to tokens
            }
        }
        if (sized.isEmpty()) {
            val sys = if (system != null) listOf(system) else emptyList()
            return TrimmedHistory(sys, 0)
        }
        // Shrink the newest round FIRST: its tool payload is the one part the model can
        // re-request, and dropping older groups is no help while the newest round alone
        // exceeds the budget — the user message that opened the turn would leave with
        // them, leaving the model to answer a question no longer on the wire.
        var newest: Pair<List<ChatMessageDto>, Int> = sized.last()
        if (newest.second > budgetTokens) {
            val stubbed = stubOversizedToolResults(newest.first, budgetTokens, counter)
            if (stubbed !== newest.first) {
                val stubbedTokens = stubbed.sumOf { tokenMass(it, counter) }
                Timber.i(
                    "trimCloudHistory: replaced oversized tool results in the newest round (~%d -> ~%d tokens)",
                    newest.second,
                    stubbedTokens
                )
                newest = stubbed to stubbedTokens
            }
        }
        var total = sized.dropLast(1).sumOf { it.second } + newest.second
        // The user message that opened the newest turn is not expendable: dropping it
        // would leave the model answering a question no longer on the wire.
        val newestUserGroup = groups.lastOrNull { g -> g.any { it.role == "user" } }
            ?.let { g -> sized.firstOrNull { it.first === g }?.first }
        var drop = 0
        while (total > budgetTokens && drop < sized.size - 1 &&
            sized[drop].first !== newestUserGroup
        ) {
            total -= sized[drop].second
            drop++
        }
        if (total > budgetTokens) {
            Timber.w(
                "trimCloudHistory: newest round is ~%d tokens over the %d budget",
                total - budgetTokens,
                budgetTokens
            )
        }
        val kept = sized.drop(drop).dropLast(1).flatMap { it.first } + newest.first
        val all = if (system != null) listOf(system) + kept else kept
        val dropped = oversizedDropped.flatten() + sized.take(drop).flatMap { it.first }
        return TrimmedHistory(all, total, dropped)
    }

    /** Replaces the largest tool results in one atomic round with [TOOL_RESULT_STUB]
     *  until it fits [budgetTokens]; text turns are left untouched. Returns [round]
     *  itself when nothing had to change. */
    private fun stubOversizedToolResults(
        round: List<ChatMessageDto>,
        budgetTokens: Int,
        counter: TokenCounter,
    ): List<ChatMessageDto> {
        if (round.none { it.role == "tool" }) return round
        val messages = round.toMutableList()
        var total = round.sumOf { tokenMass(it, counter) }
        var changed = false
        while (total > budgetTokens) {
            val largest = messages.withIndex()
                .filter { (_, m) -> m.role == "tool" && m.plainText != TOOL_RESULT_STUB }
                .maxByOrNull { (_, m) -> tokenMass(m, counter) }
                ?: break
            val before = tokenMass(largest.value, counter)
            val replacement = largest.value.copy(content = JsonPrimitive(TOOL_RESULT_STUB))
            messages[largest.index] = replacement
            total += tokenMass(replacement, counter) - before
            changed = true
        }
        return if (changed) messages else round
    }

    private val ChatMessageDto.plainText: String?
        get() = (content as? JsonPrimitive)?.content

    private const val TOOL_RESULT_STUB = "[tool result dropped: too large for the context window]"

    /**
     * Token mass of one message with the real tokenizer; image parts count as
     * [TokenCounter.imageTokens] so their base64 payload is not counted as text.
     */
    private fun tokenMass(m: ChatMessageDto, counter: TokenCounter): Int {
        val content = when (val c = m.content) {
            is JsonPrimitive -> counter.count(c.content)
            is JsonArray -> c.sumOf { part ->
                (part as? JsonObject)?.let { obj ->
                    when (obj["type"]?.jsonPrimitive?.content) {
                        "text" -> obj["text"]?.jsonPrimitive?.content?.let(counter::count) ?: 0
                        "image_url" ->
                            (obj["image_url"] as? JsonObject)
                                ?.get("url")?.jsonPrimitive?.content
                                ?.let { counter.imageTokensFromDataUrl(it) }
                                ?: 0

                        else -> 0
                    }
                } ?: 0
            }

            else -> 0
        }
        val tools = m.toolCalls?.sumOf { call ->
            counter.count(call.function.name) + counter.count(call.function.arguments) +
                counter.count(call.function.thoughtSignature.orEmpty()) +
                call.function.thinkingBlocks.sumOf { block ->
                    counter.count(block.thinking.orEmpty()) +
                        counter.count(block.signature.orEmpty()) +
                        counter.count(block.data.orEmpty())
                }
        } ?: 0
        return content + tools
    }

    fun toolResultToMessage(res: ToolResultData): StoredMessage = StoredMessage(
        role = "tool",
        toolCallId = res.idFor,
        toolName = res.name,
        text = if (res.isError) ensureErrorPrefix(res.contentText) else res.contentText,
        widgetUri = res.widgetUri,
        structuredContent = res.structuredContent?.toString().orEmpty(),
        isError = res.isError,
    )
}
