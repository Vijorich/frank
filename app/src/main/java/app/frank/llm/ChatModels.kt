package app.frank.llm

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

data class LlmModel(
    val id: String,
    val label: String = id,
    val context: Int? = null,
)

@Serializable
data class ImgUrl(val url: String)

@Serializable
data class ContentPart(
    val type: String,
    val text: String? = null,
    @SerialName("image_url") val imageUrl: ImgUrl? = null,
) {
    companion object {
        fun text(text: String) = ContentPart("text", text = text)
        fun image(url: String) = ContentPart("image_url", imageUrl = ImgUrl(url))
    }
}

@Serializable
data class ToolCall(
    val id: String,
    val type: String = "function",
    val function: FunctionCall,
)

/** One provider-native reasoning block captured for replay (Anthropic): either a
 *  signed `thinking` block (text + signature) or a `redacted_thinking` block (opaque
 *  data). Kept per block so multi-block/interleaved responses replay verbatim. */
@Serializable
data class ThinkingBlock(
    val type: String,
    val thinking: String? = null,
    val signature: String? = null,
    val data: String? = null,
) {
    /** Replayable only when complete: a signed thinking block needs both its text
     *  and signature; redacted thinking needs its opaque data. A proxy that omits
     *  the marker yields a block that must not be sent back. */
    fun isReplayable(): Boolean = when (type) {
        "redacted_thinking" -> !data.isNullOrBlank()
        "thinking" -> !thinking.isNullOrBlank() && !signature.isNullOrBlank()
        else -> false
    }
}

@Serializable
data class FunctionCall(
    val name: String,
    val arguments: String,
    /** Gemini's encrypted reasoning marker for this call, echoed back verbatim on the
     *  next request (see [GeminiWire][app.frank.llm.toGeminiJson]). Only the first
     *  call of a parallel batch carries one; other providers leave it null, and a
     *  null stays out of the stored tool-call JSON. */
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val thoughtSignature: String? = null,
    /** Anthropic signed/redacted thinking blocks captured with this assistant turn.
     *  Stored on the first tool call of the batch so a tool-use continuation can
     *  replay them verbatim; empty for every other provider and omitted from the
     *  stored JSON when empty. */
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val thinkingBlocks: List<ThinkingBlock> = emptyList(),
)