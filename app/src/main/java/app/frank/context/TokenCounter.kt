package app.frank.context

import app.frank.connections.ProviderKind
import app.frank.llm.ToolDef
import app.frank.llm.ToolFunctionDef
import com.knuddels.jtokkit.Encodings
import com.knuddels.jtokkit.api.Encoding
import com.knuddels.jtokkit.api.EncodingType
import kotlinx.serialization.json.Json

class TokenCounter private constructor(
    private val encoding: Encoding,
    val isExact: Boolean,
) {

    fun count(text: String): Int = encoding.countTokens(text)

    /** Flat per-photo cost for callers that know a count but not the image bytes —
     *  the fallback [imageTokensFromDataUrl] also lands on when no header parses. */
    fun imageTokens(imageCount: Int): Int = imageCount * IMAGE_TOKENS_PER_IMAGE

    /**
     * Image cost from the encoded pixels (the OpenAI vision approximation,
     * tokens = w*h/750 + fixed overhead), read from the image header without
     * decoding the bitmap. Falls back to [IMAGE_TOKENS_PER_IMAGE] when the header
     * is unreadable — still an estimate, never a base64-length count.
     */
    fun imageTokensFromDataUrl(dataUrl: String): Int {
        val comma = dataUrl.indexOf(";base64,")
        if (comma < 0) return IMAGE_TOKENS_PER_IMAGE
        val key = dataUrl.substring(0, minOf(dataUrl.length, comma + 64))
        imageTokenCache[key]?.let { return it }
        val tokens = imageHeaderTokens(dataUrl.substring(comma + 8)) ?: IMAGE_TOKENS_PER_IMAGE
        imageTokenCache[key] = tokens
        return tokens
    }

    fun toolDefTokens(toolDefs: List<ToolDef>): Int =
        toolDefs.sumOf { count(toolJson.encodeToString(ToolFunctionDef.serializer(), it.function)) }

    companion object {
        private val registry = Encodings.newLazyEncodingRegistry()

        private val toolJson = Json { encodeDefaults = false }

        /** Header-derived token estimates keyed by the data-URL head; chat photos are
         *  re-counted on every trim, the pixels never change. */
        private val imageTokenCache = java.util.concurrent.ConcurrentHashMap<String, Int>()

        /**
         * [isExact] means "counted with a table OpenAI uses for this model", and it is
         * decided only by the two prefix lists. Two gaps are known and left alone until
         * someone confirms the real tokenizer: a provider-prefixed id (`openai/gpt-4o`
         * on OpenRouter) matches neither list and falls back to cl100k as approximate,
         * and an OpenAI id that matches [OPENAI_TOKENIZER_PREFIXES] but not
         * [O200K_MODEL_PREFIXES] (`gpt-4.1`, `o4-*`, `gpt-oss`) is counted with cl100k
         * while still reported exact. Adding a prefix is a counting change, not a
         * cosmetic one.
         */
        fun forCloud(modelId: String, kind: ProviderKind): TokenCounter = TokenCounter(
            encoding = registry.getEncoding(selectEncoding(modelId, kind)),
            isExact = kind == ProviderKind.OPENAI_COMPAT && isOpenAiTokenizerModel(modelId),
        )

        fun approximate(): TokenCounter = TokenCounter(
            encoding = registry.getEncoding(EncodingType.CL100K_BASE),
            isExact = false,
        )

        internal fun isOpenAiTokenizerModel(modelId: String): Boolean =
            OPENAI_TOKENIZER_PREFIXES.any { modelId.startsWith(it) }
    }
}

/** Pixel dimensions off the first bytes of a base64 JPEG or PNG, else null. */
internal fun imageHeaderDimensions(base64Head: String): Pair<Int, Int>? {
    val bytes = runCatching {
        java.util.Base64.getDecoder().decode(base64Head.take(BASE64_HEAD_CHARS))
    }.getOrNull() ?: return null
    return when {
        bytes.size > 24 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() ->
            jpegDimensions(bytes)

        bytes.size > 24 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() -> {
            // PNG IHDR: width and height are the first two big-endian u32 after the signature.
            val w = readUInt32(bytes, 16)
            val h = readUInt32(bytes, 20)
            if (w in 1..100_000 && h in 1..100_000) w to h else null
        }

        else -> null
    }
}

private const val BASE64_HEAD_CHARS = 4096

private fun jpegDimensions(bytes: ByteArray): Pair<Int, Int>? {
    var i = 2
    while (i + 9 < bytes.size) {
        if (bytes[i] != 0xFF.toByte()) {
            i++
            continue
        }
        val marker = bytes[i + 1].toInt() and 0xFF
        // SOF0..SOF3, SOF5..SOF7, SOF9..SOF11, SOF13..SOF15 carry the frame header.
        val isSof = marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC
        if (isSof) {
            val h = ((bytes[i + 5].toInt() and 0xFF) shl 8) or (bytes[i + 6].toInt() and 0xFF)
            val w = ((bytes[i + 7].toInt() and 0xFF) shl 8) or (bytes[i + 8].toInt() and 0xFF)
            if (w in 1..100_000 && h in 1..100_000) return w to h
            return null
        }
        if (marker == 0xD8 || marker == 0x01 || marker in 0xD0..0xD7) {
            i += 2
            continue
        }
        val segmentLength = ((bytes[i + 2].toInt() and 0xFF) shl 8) or (bytes[i + 3].toInt() and 0xFF)
        if (segmentLength < 2) return null
        i += 2 + segmentLength
    }
    return null
}

private fun readUInt32(bytes: ByteArray, offset: Int): Int =
    ((bytes[offset].toInt() and 0xFF) shl 24) or ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
        ((bytes[offset + 2].toInt() and 0xFF) shl 8) or (bytes[offset + 3].toInt() and 0xFF)

private fun imageHeaderTokens(base64: String): Int? {
    val (w, h) = imageHeaderDimensions(base64) ?: return null
    return (w.toLong() * h / 750L).toInt() + IMAGE_TOKEN_FIXED_OVERHEAD
}

private const val IMAGE_TOKEN_FIXED_OVERHEAD = 85

/**
 * The two BPE tables the APK ships: `cl100k_base` for everything, `o200k_base` for
 * the models OpenAI tokenizes with it. `p50k_base` and `r50k_base` are filtered out
 * of packaging in `app/build.gradle.kts` (~720 KB) — no provider the app talks to
 * uses them.
 *
 * o200k stays bundled on purpose. Counting an o200k-era model with cl100k
 * over-counts Russian text by ~60 % (measured; ~18 % on mixed ru/en), which would
 * cut a `ru` chat's usable history to ~62 % of the window it paid for and fire the
 * "context is almost full" banner at ~50 % real usage. `JtokkitPackagingGuardTest`
 * pins which table may be dropped and which may not.
 */
internal fun selectEncoding(modelId: String, kind: ProviderKind): EncodingType =
    if (kind == ProviderKind.OPENAI_COMPAT && isO200kModel(modelId)) {
        EncodingType.O200K_BASE
    } else {
        EncodingType.CL100K_BASE
    }

/** Models the real o200k tokenizer belongs to. */
internal fun isO200kModel(modelId: String): Boolean =
    O200K_MODEL_PREFIXES.any { modelId.startsWith(it) }

private val O200K_MODEL_PREFIXES = listOf("gpt-4o", "o1", "o3", "gpt-5", "chatgpt")

private val OPENAI_TOKENIZER_PREFIXES =
    listOf("gpt-", "o1", "o3", "o4", "chatgpt", "text-embedding", "davinci", "babbage")

private const val IMAGE_TOKENS_PER_IMAGE = 2805
