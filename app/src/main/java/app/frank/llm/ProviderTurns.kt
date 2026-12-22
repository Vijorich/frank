package app.frank.llm

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import timber.log.Timber

/**
 * One turn of the provider-neutral transcript the Messages and generateContent encoders
 * both map onto their own block / part vocabulary. [ProviderTurns.normalize] is the only
 * place that knows how the app's OpenAI-shaped messages are shaped; each encoder keeps
 * only its wire block shape, cache-control markers and role names.
 */
internal data class ProviderTurn(
    /** "user" or "assistant"; tool results belong to a user turn. */
    val role: String,
    val parts: List<ProviderPart>,
    /**
     * The source message carried its text as a bare string (or no content at all).
     * Anthropic sends such a turn as the scalar `content` string rather than a one-block
     * array, so the encoders must not expand it; a merged turn always clears the flag.
     * Implies exactly one [ProviderPart.Text].
     */
    val plainText: Boolean = false,
)

internal sealed interface ProviderPart {
    data class Text(val text: String) : ProviderPart

    /** A user image, still in the `data:` URL form the transcript stores. The encoders
     *  parse it with [parseDataImage] because only they know their own block shape. */
    data class Image(val dataUrl: String) : ProviderPart

    /** [thoughtSignature] is Gemini's opaque marker for the call it was captured on;
     *  the other encoders ignore it. */
    data class ToolUse(
        val id: String,
        val name: String,
        val arguments: String,
        val thoughtSignature: String? = null,
    ) : ProviderPart

    /** Provider-native reasoning blocks that must be replayed in the same assistant
     *  turn (Anthropic extended thinking during tool use). Each block keeps its own
     *  type/text/signature or redacted data. Only encoded by providers whose API
     *  requires it; other encoders skip it. */
    data class Thinking(
        val blocks: List<ThinkingBlock>,
    ) : ProviderPart

    /** [name] is resolved through the assistant turn that made the call: Gemini's
     *  functionResponse names the function, the call id alone is not enough. */
    data class ToolResult(
        val toolUseId: String,
        val name: String?,
        val text: String,
    ) : ProviderPart
}

/** The normalised request: the system text both APIs take out of band, plus the turns. */
internal data class ProviderConversation(val system: String?, val turns: List<ProviderTurn>)

internal object ProviderTurns {

    /**
     * Reduces the app's OpenAI-shaped transcript to the turns the Messages and
     * :streamGenerateContent APIs accept. Both take the system prompt out of band and
     * both reject a repeated role, while the stored transcript routinely violates that:
     * a failed turn stores a blank assistant row that is dropped from the wire, an
     * offline burst logs several user messages before the one answer that covers them,
     * and tool results are user-role content. Dropping, folding tool results and merging
     * change only the turn boundaries — no part is dropped, and a tool_use / tool_result
     * pairing survives because the merge happens after the parts were built.
     */
    fun normalize(req: ChatCompletionRequest): ProviderConversation {
        val nonSystem = req.messages.filter { msg ->
            msg.role != "system" && !(msg.role == "assistant" && msg.toolCalls.isNullOrEmpty() &&
                (msg.content as? JsonPrimitive)?.content.isNullOrBlank())
        }
        // functionResponse parts name the FUNCTION, not the call; tool messages carry the
        // call id, so resolve ids back to names through the assistant turns that made them.
        val toolNames = nonSystem.flatMap { msg ->
            msg.toolCalls.orEmpty().map { it.id to it.function.name }
        }.toMap()

        val turns = mutableListOf<ProviderTurn>()
        var i = 0
        while (i < nonSystem.size) {
            val msg = nonSystem[i]
            if (msg.role == "tool") {
                val results = mutableListOf<ProviderPart>()
                while (i < nonSystem.size && nonSystem[i].role == "tool") {
                    val result = nonSystem[i]
                    results += ProviderPart.ToolResult(
                        toolUseId = result.toolCallId.orEmpty(),
                        name = result.name ?: toolNames[result.toolCallId],
                        text = (result.content as? JsonPrimitive)?.content.orEmpty(),
                    )
                    i++
                }
                turns += ProviderTurn(role = "user", parts = results)
            } else {
                turns += messageTurn(msg)
                i++
            }
        }

        return ProviderConversation(
            system = (req.messages.firstOrNull { it.role == "system" }?.content
                as? JsonPrimitive)?.content?.takeUnless { it.isEmpty() },
            turns = merged(turns),
        )
    }

    private fun messageTurn(msg: ChatMessageDto): ProviderTurn =
        if (msg.role == "assistant") {
            ProviderTurn(role = "assistant", parts = assistantParts(msg))
        } else {
            userTurn(msg)
        }

    private fun assistantParts(msg: ChatMessageDto): List<ProviderPart> = buildList {
        // Provider-scoped: Anthropic replay reads only the thinkingBlocks stored on
        // the first tool call; Gemini's thoughtSignature never becomes a thinking
        // block here, and Gemini ignores these blocks in its encoder.
        val thinking = msg.toolCalls?.firstOrNull()?.function?.thinkingBlocks.orEmpty()
            .filter { it.isReplayable() }
        if (thinking.isNotEmpty()) add(ProviderPart.Thinking(thinking))
        val text = (msg.content as? JsonPrimitive)?.content
        // Blank text blocks are skipped: a tool-only turn carries no empty text part.
        if (!text.isNullOrBlank()) add(ProviderPart.Text(text))
        msg.toolCalls.orEmpty().forEach { call ->
            add(
                ProviderPart.ToolUse(
                    id = call.id,
                    name = call.function.name,
                    arguments = call.function.arguments,
                    thoughtSignature = call.function.thoughtSignature,
                )
            )
        }
    }

    private fun userTurn(msg: ChatMessageDto): ProviderTurn = when (val content = msg.content) {
        is JsonPrimitive -> plainTextTurn(content.content.ifBlank { " " })
        is JsonArray -> {
            val parts = content.mapNotNull { part ->
                val obj = part as? JsonObject ?: return@mapNotNull null
                when (obj["type"]?.jsonPrimitive?.content) {
                    // Blank text blocks are skipped: a photo-only message must not carry
                    // an empty text part to the wire.
                    "text" -> obj["text"]?.jsonPrimitive?.content
                        ?.takeUnless { it.isBlank() }
                        ?.let { ProviderPart.Text(it) }

                    "image_url" -> obj["image_url"]?.jsonObject
                        ?.get("url")?.jsonPrimitive?.content
                        ?.let { ProviderPart.Image(it) }

                    else -> null
                }
            }
            // A part array whose every block was dropped becomes the space both APIs
            // accept instead of an empty array they reject.
            if (parts.isEmpty()) plainTextTurn(" ") else ProviderTurn(role = "user", parts = parts)
        }

        // Both APIs 400 on empty content; MessageMapper drops fully empty user messages
        // upstream, so the space is defense-in-depth.
        else -> plainTextTurn(" ")
    }

    private fun plainTextTurn(text: String) =
        ProviderTurn(role = "user", parts = listOf(ProviderPart.Text(text)), plainText = true)

    private fun merged(turns: List<ProviderTurn>): List<ProviderTurn> {
        val merged = mutableListOf<ProviderTurn>()
        for (turn in turns) {
            val prev = merged.lastOrNull()
            if (prev == null || prev.role != turn.role) {
                merged += turn
                continue
            }
            merged[merged.lastIndex] = ProviderTurn(
                role = prev.role,
                parts = prev.parts + turn.parts,
            )
        }
        return merged
    }
}

/**
 * The OpenAI-style `tool_choice` decoded into the modes both non-OpenAI APIs express.
 * [Absent] and [None] stay distinct because Gemini defaults an unsupplied choice to AUTO
 * while an explicit "none" omits toolConfig entirely.
 */
internal sealed interface ToolChoice {
    /** No choice was sent, or it carried no `type`. */
    object Absent : ToolChoice
    object Auto : ToolChoice
    object Required : ToolChoice

    /** `{"type":"function"}`; the name is null when the object did not carry one. */
    data class Function(val name: String?) : ToolChoice

    /** An explicit "none", or a mode neither API knows. */
    object None : ToolChoice
}

internal fun parseToolChoice(choice: JsonObject?): ToolChoice =
    when (choice?.get("type")?.jsonPrimitive?.content) {
        null -> ToolChoice.Absent
        "auto" -> ToolChoice.Auto
        "required" -> ToolChoice.Required
        "function" -> ToolChoice.Function(
            (choice?.get("function") as? JsonObject)?.get("name")?.jsonPrimitive?.content
        )

        else -> ToolChoice.None
    }

/** A user image reduced for the wire: the base64 source both APIs accept, or the text
 *  that stands in for an image that cannot be sent. */
internal sealed interface DataImage {
    data class Base64(val mediaType: String, val data: String) : DataImage
    data class Omitted(val text: String) : DataImage
}

/**
 * Splits a `data:<mime>;base64,<payload>` URL. Anything else becomes a text stand-in
 * instead of failing the whole turn: the model must still see that an image was there.
 * [provider] keeps each encoder's warning prefix ("Anthropic request: …"), which is what
 * an operator greps for when a chat silently lost its photo.
 */
internal fun parseDataImage(dataUrl: String, provider: String): DataImage {
    if (!dataUrl.startsWith("data:")) {
        Timber.w("$provider request: dropping remote image URL (only data URLs are supported)")
        return DataImage.Omitted("[image omitted: remote URL not supported]")
    }
    val semi = dataUrl.indexOf(";base64,")
    if (semi < 0) {
        Timber.w("$provider request: dropping malformed data URL (no ;base64, payload marker)")
        return DataImage.Omitted("[image omitted: malformed data URL]")
    }
    return DataImage.Base64(dataUrl.substring(5, semi), dataUrl.substring(semi + 8))
}
