package app.frank.llm

import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import java.io.IOException

/**
 * Machine classification of a provider failure. The chatvm layer maps each kind to a
 * localized user-facing headline; the raw provider body or exception message stays
 * in [ChatEvent.Error.detail] for the Details disclosure and Copy, never as bubble
 * text. This enum is model-facing code, not interface copy.
 */
enum class ProviderErrorKind {
    RATE_LIMIT,
    AUTH,
    SERVER,
    NETWORK,
    STALLED,
    NON_STREAMING,
    TRUNCATED_STREAM,
    TOO_LARGE,
    PROVIDER,
    UNKNOWN,
}

/** Bound on the kept raw error text: it feeds Copy and the Details disclosure, not
 *  the bubble headline, so it can afford more than a headline-length snippet. */
internal const val MAX_ERROR_DETAIL_CHARS = 2_000

/** Kind implied by a bare exception when no HTTP response is available. */
internal fun classifyThrowable(e: Throwable?): ProviderErrorKind = when {
    e == null -> ProviderErrorKind.UNKNOWN
    e is ProviderStalledException -> ProviderErrorKind.STALLED
    // Ktor's transport failures (connect timeouts, DNS, reset peers) are IOExceptions.
    e is IOException -> ProviderErrorKind.NETWORK
    else -> ProviderErrorKind.UNKNOWN
}

/**
 * The terminal provider failure for a response (any status) or a thrown request:
 * classification plus the bounded raw detail. The callers that know more (mid-stream
 * error frames, empty SSE) build their own [ChatEvent.Error] directly.
 */
internal suspend fun resolveError(resp: HttpResponse?, e: Throwable?): ChatEvent.Error {
    if (resp == null) {
        return ChatEvent.Error(
            kind = classifyThrowable(e),
            detail = (e?.message ?: "").take(MAX_ERROR_DETAIL_CHARS),
        )
    }
    val code = resp.status.value
    val retryAfter = LlmClient.retryAfterMs(resp)
    val body = runCatching { resp.bodyAsText() }.getOrNull()?.takeIf { it.isNotBlank() }
        ?: return ChatEvent.Error(
            kind = classifyThrowable(e),
            detail = (e?.message ?: "").take(MAX_ERROR_DETAIL_CHARS),
            httpCode = code,
            retryAfterMs = retryAfter,
        )
    val head = body.trimStart().take(32).lowercase()
    if (head.startsWith("<!doctype") || head.startsWith("<html")) {
        // A CDN/WAF edge page, not the LLM's JSON: the base URL does not point at a
        // streaming chat endpoint, so the diagnosis rides in the detail.
        return ChatEvent.Error(
            kind = ProviderErrorKind.NON_STREAMING,
            detail = "HTTP $code from CDN/WAF edge, not the LLM: " +
                body.take(MAX_ERROR_DETAIL_CHARS),
            httpCode = code,
            retryAfterMs = retryAfter,
        )
    }
    val parsed = parseErrorMessage(body)
    return ChatEvent.Error(
        kind = kindForStatus(code, parsed),
        detail = parsed.take(MAX_ERROR_DETAIL_CHARS),
        httpCode = code,
        retryAfterMs = retryAfter,
    )
}

private fun kindForStatus(code: Int, body: String): ProviderErrorKind = when {
    code == 429 -> ProviderErrorKind.RATE_LIMIT
    code == 401 || code == 403 -> ProviderErrorKind.AUTH
    code in 500..599 -> ProviderErrorKind.SERVER
    code == 400 && CONTEXT_LIMIT_MARKERS.any { body.contains(it, ignoreCase = true) } ->
        ProviderErrorKind.TOO_LARGE
    else -> ProviderErrorKind.PROVIDER
}

private val CONTEXT_LIMIT_MARKERS = listOf(
    "context length",
    "context_length",
    "maximum context",
    "too many tokens",
    "prompt is too long",
    "request too large",
)

internal fun parseErrorMessage(body: String): String = runCatching {
    LlmClient.json.decodeFromString<ErrorBody>(body).error.message
}.getOrDefault(body)
