package app.frank.llm

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Shared output-token ceiling for providers that require an explicit max-token field
 *  and the default headroom reserved in the context budget when the user has not set
 *  a larger override. OpenAI-compatible endpoints keep sending no cap when unset so
 *  strict/reasoning endpoints use their own documented default. */
const val DEFAULT_OUTPUT_TOKENS: Int = 8_192

@Serializable
data class ChatCompletionRequest(
    val model: String,
    val messages: List<ChatMessageDto>,
    val tools: List<ToolDef>? = null,
    val stream: Boolean = true,
    val temperature: Double? = null,
    @SerialName("max_tokens") val maxTokens: Int? = null,
    @SerialName("tool_choice") val toolChoice: JsonObject? = null,
    /** OpenAI-compatible only: set false when tools are present because the app runs
     *  tool batches sequentially in a deterministic order. Null is omitted on the wire. */
    @SerialName("parallel_tool_calls") val parallelToolCalls: Boolean? = null,
    /** OpenAI-compatible billing telemetry: ask for a final usage chunk. Strict
     *  OpenAI-compatible servers that reject unknown fields 400 on this — the client
     *  falls back to [withoutStreamOptions] per request after the first rejection. */
    @SerialName("stream_options") val streamOptions: StreamOptions? = StreamOptions(),
)

/** Returns a copy of [request] with the `stream_options` telemetry dropped — the
 *  fallback for strict endpoints that reject unknown fields. */
fun ChatCompletionRequest.withoutStreamOptions(): ChatCompletionRequest = copy(streamOptions = null)

/** Returns a copy of [request] with `parallel_tool_calls` dropped — the fallback for
 *  strict OpenAI-compatible endpoints/reasoning models that reject the field. */
fun ChatCompletionRequest.withoutParallelToolCalls(): ChatCompletionRequest =
    copy(parallelToolCalls = null)

@Serializable
data class StreamOptions(@SerialName("include_usage") val includeUsage: Boolean = true)

@Serializable
data class PromptTokensDetails(@SerialName("cached_tokens") val cachedTokens: Int? = null)

@Serializable
data class UsageDto(
    @SerialName("prompt_tokens") val promptTokens: Int? = null,
    @SerialName("completion_tokens") val completionTokens: Int? = null,
    @SerialName("prompt_tokens_details") val promptTokensDetails: PromptTokensDetails? = null,
)

@Serializable
data class ChatMessageDto(
    val role: String,
    val content: JsonElement? = null,
    @SerialName("tool_calls") val toolCalls: List<ToolCallDto>? = null,
    @SerialName("tool_call_id") val toolCallId: String? = null,
    val name: String? = null,
) {
    companion object {
        fun of(role: String, text: String) =
            ChatMessageDto(role = role, content = JsonPrimitive(text))

        fun of(role: String, parts: List<ContentPart>) = ChatMessageDto(
            role = role,
            content = JsonArray(parts.map { part ->
                contentPartJson.encodeToJsonElement(ContentPart.serializer(), part)
            }),
        )
    }
}

private val contentPartJson =
    kotlinx.serialization.json.Json { encodeDefaults = false; explicitNulls = false }

@Serializable
data class ToolCallDto(
    val id: String,
    val type: String = "function",
    val function: FunctionCallDto,
)

@Serializable
data class FunctionCallDto(
    val name: String,
    val arguments: String,
    /** Gemini thought signature carried alongside the call. Transient: it is a
     *  Gemini-only part field, never a member of the OpenAI-shaped `function`
     *  object, and only [toGeminiJson] reads it. */
    @Transient val thoughtSignature: String? = null,
    /** Anthropic thinking blocks replayed with this call; transient and only read by
     *  the Anthropic encoder, so OpenAI-shaped JSON never carries them. */
    @Transient val thinkingBlocks: List<ThinkingBlock> = emptyList(),
)

@Serializable
data class ToolDef(
    val type: String = "function",
    val function: ToolFunctionDef,
)

@Serializable
data class ToolFunctionDef(
    val name: String,
    val description: String,
    val parameters: JsonObject,
)

@Serializable
data class ChatCompletionChunk(
    val id: String = "",
    val choices: List<ChunkChoice> = emptyList(),
    val usage: UsageDto? = null,
)

@Serializable
data class ChunkChoice(
    // Some providers end the stream with a usage-only chunk that carries no choices
    // array at all; a final choice with no delta must not fail the whole chunk decode.
    val delta: Delta = Delta(),
    @SerialName("finish_reason") val finishReason: String? = null,
)

@Serializable
data class Delta(
    val content: String? = null,
    @SerialName("reasoning_content") val reasoningContent: String? = null,
    /** `reasoning` is the alias used by OpenRouter and several other OpenAI-compatible
     *  providers for streamed reasoning text. */
    val reasoning: String? = null,
    @SerialName("tool_calls") val toolCalls: List<ToolCallPartial>? = null,
) {
    /** The streamed thinking text from whichever field the provider populated. */
    val reasoningText: String?
        get() = reasoningContent ?: reasoning
}

@Serializable
data class ToolCallPartial(
    val index: Int = 0,
    val id: String? = null,
    val type: String? = null,
    val function: FunctionCallPartial? = null,
)

@Serializable
data class FunctionCallPartial(
    val name: String? = null,
    val arguments: String? = null,
)

@Serializable
data class ErrorBody(val error: ErrorDetail)

@Serializable
data class ErrorDetail(
    val message: String,
    val type: String? = null,
    val code: String? = null,
)
