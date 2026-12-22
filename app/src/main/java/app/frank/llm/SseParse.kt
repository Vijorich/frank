package app.frank.llm

import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.LineEnding
import io.ktor.utils.io.readLine
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

internal const val SSE_IDLE_TIMEOUT_MS = 90_000L

/**
 * The terminal policy every provider's SSE decoder shares. A stream that produced no
 * events at all is a deterministic configuration error — the base URL or model does not
 * stream, and re-POSTing only re-bills the whole context. A stream that produced events
 * but never a completion was cut mid-stream (proxy timeout, provider crash) and surfaces
 * as an error: synthesizing a Done would present the truncation as a complete answer
 * while the partial text stays visible either way. Null means [finishReason] shows the
 * turn completed, so the caller owns the Done payload.
 */
internal fun terminalOrError(sawEvent: Boolean, finishReason: String?): ChatEvent.Error? =
    when {
        !sawEvent -> ChatEvent.Error(ProviderErrorKind.NON_STREAMING, retryable = false)
        finishReason == null -> ChatEvent.Error(ProviderErrorKind.TRUNCATED_STREAM)
        else -> null
    }

/** An open SSE stream produced no events for the whole idle window. The message is
 *  technical detail (classifyThrowable maps the class to [ProviderErrorKind.STALLED]). */
internal class ProviderStalledException(idleTimeoutMs: Long) :
    Exception("provider stalled: no SSE data for ${idleTimeoutMs / 1000}s")

internal fun sseEvents(
    channel: ByteReadChannel,
    idleTimeoutMs: Long = SSE_IDLE_TIMEOUT_MS,
): Flow<String> = flow {
    val buf = StringBuilder()
    var bomStripped = false
    while (true) {
        var line = try {
            if (idleTimeoutMs > 0L) {
                withTimeout(idleTimeoutMs) { channel.readLine(lineEnding = LineEnding.Lenient) }
            } else {
                channel.readLine(lineEnding = LineEnding.Lenient)
            }
        } catch (e: TimeoutCancellationException) {
            throw ProviderStalledException(idleTimeoutMs)
        } ?: break
        // Some gateways prefix the stream with a UTF-8 BOM; left in place it turns the
        // first "data:" line into an ignored unknown line and the first event is lost.
        // Strip once, then fall through to the normal dispatch.
        if (!bomStripped) {
            bomStripped = true
            if (line.startsWith("\uFEFF")) line = line.substring(1)
        }
        when {
            line.isBlank() -> {
                if (buf.isNotEmpty()) {
                    emit(buf.toString())
                    buf.clear()
                }
            }

            line.startsWith(":") -> {}
            line.startsWith("data:") -> {
                if (buf.isNotEmpty()) buf.append('\n')
                buf.append(line.substring(5).removePrefix(" "))
            }

            else -> {}
        }
    }
    if (buf.isNotEmpty()) emit(buf.toString())
}

fun sseParse(dataLines: Flow<String?>, awaitUsage: Boolean = false): Flow<ChatEvent> = flow {
    val content = StringBuilder()
    val reasoning = StringBuilder()
    val tools = sortedMapOf<Int, ToolCallBuilder>()
    var done = false
    var emittedDone = false
    var sawChunk = false
    var sawUsage = false
    var awaitingUsage = false
    var errored = false
    // Stop pulling from the channel as soon as the terminal event is seen: providers
    // may keep the socket open after [DONE], and reading to EOF could hang until the
    // socket timeout. When billing usage was requested, the single event after
    // finish_reason is still inspected for it.
    dataLines.takeWhile { !done || awaitingUsage }.collect { raw ->
        val data = raw ?: return@collect
        if (data.trim() == "[DONE]") {
            done = true
            awaitingUsage = false
            return@collect
        }
        val element = runCatching { LlmClient.json.parseToJsonElement(data) }
            .getOrNull() as? JsonObject
        if (emittedDone) {
            // Post-terminal events: some providers interleave an empty final delta
            // between finish_reason and the usage chunk, so keep draining while usage
            // is still awaited — anything that is not a usage chunk is ignored, and
            // EOF (or another [DONE]) ends the wait either way.
            element?.let { decodeChunk(it)?.usage }?.let {
                emit(it.toUsageEvent())
                sawUsage = true
                awaitingUsage = false
                done = true
            }
            return@collect
        }
        element ?: return@collect
        // Mid-stream provider error frames (Azure content-filter errors, gateway
        // errors) decode into an empty default chunk and would be dropped, presenting
        // the truncated reply as a complete one — surface them as a terminal error.
        (element["error"] as? JsonObject)?.let { err ->
            errored = true
            done = true
            emit(
                ChatEvent.Error(
                    ProviderErrorKind.PROVIDER,
                    err["message"]?.jsonPrimitive?.content ?: "",
                )
            )
            return@collect
        }
        val chunk = decodeChunk(element)
        chunk ?: return@collect
        sawChunk = true
        chunk.usage?.let {
            emit(it.toUsageEvent())
            sawUsage = true
        }
        val choice = chunk.choices.firstOrNull() ?: return@collect
        choice.delta.reasoningText?.let { text ->
            reasoning.append(text)
            emit(ChatEvent.Reasoning(text))
        }
        choice.delta.content?.let { text ->
            content.append(text)
            emit(ChatEvent.Token(text))
        }
        choice.delta.toolCalls?.forEach { partial ->
            val b = tools.getOrPut(partial.index) { ToolCallBuilder() }
            partial.id?.let { b.id = it }
            partial.type?.let { b.type = it }
            // OpenAI sends the name once (first delta), but some gateways resend the
            // full name on every chunk: concatenation would yield "log_melog_meal".
            // Assign-if-longer handles both.
            partial.function?.name?.takeIf { it.length > b.name.length }?.let { b.name = it }
            partial.function?.arguments?.takeIf { it.isNotEmpty() }?.let {
                b.arguments.append(it)
                emit(ChatEvent.ToolCallDelta(b.name.takeIf { it.isNotEmpty() }))
            }
        }
        choice.finishReason?.let { finish ->
            emit(
                ChatEvent.Done(
                    content.toString(),
                    buildTools(tools),
                    finish,
                    reasoning.toString()
                )
            )
            emittedDone = true
            awaitingUsage = awaitUsage && !sawUsage
            done = !awaitingUsage
        }
    }
    if (!emittedDone && !errored) {
        // A delivered finish reason already emitted Done, so this stream never completed
        // and the shared policy picks non-streaming vs truncation — never a synthesized
        // Done, which would present a cut stream as a complete answer.
        terminalOrError(sawEvent = sawChunk, finishReason = null)?.let { emit(it) }
    }
}

private fun decodeChunk(element: JsonObject): ChatCompletionChunk? = runCatching {
    LlmClient.json.decodeFromJsonElement(ChatCompletionChunk.serializer(), element)
}.getOrNull()

private fun buildTools(
    tools: Map<Int, ToolCallBuilder>,
): List<ToolCall> = tools.map { (index, b) ->
    if (b.id.isEmpty()) b.id = "call_$index"
    b.build()
}

private fun UsageDto.toUsageEvent(): ChatEvent.Usage {
    // OpenAI counts cached tokens inside prompt_tokens; split them so the classes
    // stay comparable with Anthropic's input_tokens (uncached only).
    val cached = promptTokensDetails?.cachedTokens ?: 0
    return ChatEvent.Usage(
        inputTokens = promptTokens?.let { it - cached },
        cachedReadTokens = promptTokensDetails?.cachedTokens,
        outputTokens = completionTokens,
    )
}

private class ToolCallBuilder {
    var id: String = ""
    var type: String = "function"
    var name: String = ""
    val arguments: StringBuilder = StringBuilder()
    fun build() =
        ToolCall(id = id, type = type, function = FunctionCall(name, arguments.toString()))
}
