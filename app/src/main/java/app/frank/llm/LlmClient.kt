package app.frank.llm

import app.frank.connections.ProviderKind
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.ServerResponseException
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.sse.SSE
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.accept
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.header
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import timber.log.Timber
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds

sealed interface ChatEvent {
    data class Token(val text: String) : ChatEvent
    data class Reasoning(val text: String) : ChatEvent
    /** The model is streaming a tool call's arguments; [toolName] is the wire name
     *  when the provider has already announced it (OpenAI/Gemini send it up front,
     *  Anthropic at content_block_start). */
    data class ToolCallDelta(val toolName: String?) : ChatEvent

    /**
     * Provider-reported billing telemetry, split by price class: [cachedReadTokens]
     * are prompt-cache reads, [cacheWriteTokens] the Anthropic cache writes.
     */
    data class Usage(
        val inputTokens: Int? = null,
        val cachedReadTokens: Int? = null,
        val cacheWriteTokens: Int? = null,
        val outputTokens: Int? = null,
    ) : ChatEvent

    data class Done(
        val content: String,
        val toolCalls: List<ToolCall>,
        val finishReason: String,
        val reasoning: String = "",
    ) : ChatEvent

    data class Error(
        /** Machine classification; the chatvm maps it to a localized headline. */
        val kind: ProviderErrorKind,
        /** Raw technical text (provider body or exception message), kept bounded for
         *  the Details disclosure and Copy — never rendered as bubble text. */
        val detail: String = "",
        val httpCode: Int? = null,
        /** Server-provided `Retry-After` (seconds form) in milliseconds, when present. */
        val retryAfterMs: Long? = null,
        /** False for deterministic configuration errors a re-POST cannot fix — a wrong
         *  model or base URL answered with no SSE events at all; retrying only re-bills
         *  the whole context. */
        val retryable: Boolean = true,
    ) : ChatEvent
}

open class LlmClient(
    private val http: HttpClient = defaultClient(),
    private val idleTimeoutMs: Long = SSE_IDLE_TIMEOUT_MS,
) {

    open fun streamChat(
        baseUrl: String,
        apiKey: String,
        req: ChatCompletionRequest,
        kind: ProviderKind? = null,
    ): Flow<ChatEvent> = withRetryIfTransient {
        when (kind) {
            ProviderKind.ANTHROPIC_COMPAT -> streamAnthropic(baseUrl, apiKey, req)
            ProviderKind.GEMINI_COMPAT -> streamGemini(baseUrl, apiKey, req)
            else -> streamOpenAiCompat(baseUrl, apiKey, req)
        }
    }

    /**
     * Retries a stream that failed before any content with exponential backoff and
     * jitter (up to [MAX_ATTEMPTS] attempts total), honoring a server `Retry-After`
     * when it asks for a longer wait. [sleeper] is injectable for tests.
     */
    internal fun withRetryIfTransient(
        sleeper: suspend (Long) -> Unit = { delay(it.milliseconds) },
        streamFactory: () -> Flow<ChatEvent>,
    ): Flow<ChatEvent> = flow {
        var attempt = 0
        while (true) {
            attempt++
            var sawContent = false
            var heldError: ChatEvent.Error? = null
            // Usage is buffered per attempt and flushed only once the attempt proves
            // itself (content or terminal event): a retried-away attempt must not sum
            // its message_start input tokens into the same turn twice.
            val pendingUsage = mutableListOf<ChatEvent.Usage>()

            streamFactory().collect { ev ->
                when (ev) {
                    is ChatEvent.Token, is ChatEvent.Reasoning, is ChatEvent.ToolCallDelta -> {
                        sawContent = true
                        pendingUsage.forEach { emit(it) }
                        pendingUsage.clear()
                        emit(ev)
                    }

                    is ChatEvent.Usage -> pendingUsage += ev
                    is ChatEvent.Error -> {
                        if (!sawContent && isRetryable(ev)) {
                            heldError = ev
                            pendingUsage.clear()
                        } else {
                            pendingUsage.forEach { emit(it) }
                            pendingUsage.clear()
                            emit(ev)
                        }
                    }

                    is ChatEvent.Done -> {
                        pendingUsage.forEach { emit(it) }
                        pendingUsage.clear()
                        emit(ev)
                    }
                }
            }
            // The OpenAI usage chunk arrives after Done; flush whatever the last
            // attempt still had buffered.
            pendingUsage.forEach { emit(it) }
            pendingUsage.clear()
            val err = heldError
            if (err == null || attempt >= MAX_ATTEMPTS) {
                if (err != null) emit(err)
                break
            }
            sleeper(retryDelayMs(attempt, err.retryAfterMs))
        }
    }

    private fun streamOpenAiCompat(
        baseUrl: String,
        apiKey: String,
        req: ChatCompletionRequest,
    ): Flow<ChatEvent> = flow {
        var effective = req
        while (true) {
            var rejectedStreamOptions = false
            var rejectedParallel = false
            var held = false
            openAiCompatOnce(baseUrl, apiKey, effective).collect { ev ->
                if (!held) {
                    held = true
                    if (ev is ChatEvent.Error && ev.httpCode == 400) {
                        if (effective.streamOptions != null &&
                            ev.detail.contains("stream_options", ignoreCase = true)
                        ) {
                            rejectedStreamOptions = true
                            return@collect
                        }
                        if (effective.parallelToolCalls != null) {
                            rejectedParallel = true
                            return@collect
                        }
                    }
                }
                emit(ev)
            }
            when {
                rejectedStreamOptions -> {
                    // Strict OpenAI-compatible gateways reject unknown fields with a
                    // 400 that names them: retry without the usage telemetry.
                    Timber.w("Provider rejected stream_options (strict endpoint); retrying without it")
                    effective = effective.withoutStreamOptions()
                }

                rejectedParallel -> {
                    // Same fallback for parallel_tool_calls (and any other 400 on a
                    // request that carried it): the batch is executed sequentially, so
                    // dropping the field changes nothing except compatibility.
                    Timber.w("Provider rejected parallel_tool_calls; retrying without it")
                    effective = effective.withoutParallelToolCalls()
                }

                else -> break
            }
        }
    }

    private fun openAiCompatOnce(
        baseUrl: String,
        apiKey: String,
        req: ChatCompletionRequest,
    ): Flow<ChatEvent> = postStream(
        url = "${baseUrl.trimEnd('/')}/chat/completions",
        events = { data -> sseParse(data, awaitUsage = req.streamOptions?.includeUsage == true) },
    ) {
        bearerAuth(apiKey)
        header(HttpHeaders.ContentType, ContentType.Application.Json)
        accept(ContentType.Any)
        setBody(req)
    }

    private fun streamGemini(
        baseUrl: String,
        apiKey: String,
        req: ChatCompletionRequest,
    ): Flow<ChatEvent> = postStream(
        url = "${baseUrl.trimEnd('/')}/models/${req.model}:streamGenerateContent?alt=sse",
        events = ::geminiEvents,
    ) {
        header("x-goog-api-key", apiKey)
        header(HttpHeaders.ContentType, ContentType.Application.Json)
        accept(ContentType.Any)
        setBody(toGeminiJson(req))
    }

    private fun streamAnthropic(
        baseUrl: String,
        apiKey: String,
        req: ChatCompletionRequest,
    ): Flow<ChatEvent> = postStream(
        url = "${baseUrl.trimEnd('/')}/messages",
        events = ::anthropicEvents,
    ) {
        header("x-api-key", apiKey)
        header("anthropic-version", ANTHROPIC_VERSION)
        header(HttpHeaders.ContentType, ContentType.Application.Json)
        accept(ContentType.Any)
        setBody(toAnthropicJson(req))
    }

    /**
     * The request scaffold all three providers share: POST the SSE request built by
     * [configure], reduce the data lines through [events], and guarantee exactly one
     * terminal event. A non-success status and a thrown request both resolve through
     * [resolveError], and nothing may follow the event that ends the turn — not a second
     * Done, and not an error raised while the response is being closed.
     *
     * The request is configured by a builder lambda rather than as a body value because
     * `setBody` captures the body's static type: posting an `Any`-typed body would set
     * Ktor's content-negotiation body type to `Any` and lose the JSON serializer the
     * request was encoded with.
     */
    private fun postStream(
        url: String,
        events: (Flow<String>) -> Flow<ChatEvent>,
        configure: HttpRequestBuilder.() -> Unit,
    ): Flow<ChatEvent> = callbackFlow {
        var terminalSent = false

        suspend fun sendTerminal(event: ChatEvent) {
            if (!terminalSent) {
                terminalSent = true
                send(event)
            }
        }

        try {
            http.preparePost(url) {
                this.configure()
                timeout { requestTimeoutMillis = null }
            }.execute { resp ->
                if (!resp.status.isSuccess()) {
                    sendTerminal(resolveError(resp, null))
                    close()
                    return@execute
                }
                events(sseEvents(resp.bodyAsChannel(), idleTimeoutMs)).collect {
                    // Mark the stream terminal the moment Done passes: while the usage
                    // chunk is still awaited, a transport failure must not surface a late
                    // error after the already-completed answer.
                    if (it is ChatEvent.Done) terminalSent = true
                    send(it)
                }
                terminalSent = true
            }
            close()
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            val resp = (e as? ClientRequestException)?.response
                ?: (e as? ServerResponseException)?.response
            sendTerminal(resolveError(resp, e))
            close()
        }
    }

    companion object {
        internal val json = Json { ignoreUnknownKeys = true }

        internal fun isRetryable(err: ChatEvent.Error): Boolean {
            return err.retryable && when (err.httpCode) {
                null -> true
                429 -> true
                in 500..599 -> true
                else -> false
            }
        }

        internal const val RETRY_BACKOFF_MS = 1_000L
        internal const val MAX_ATTEMPTS = 3
        internal const val SOCKET_TIMEOUT_MS = 300_000L

        /** Upper bound on an honored server `Retry-After` so one huge value cannot stall a turn. */
        internal const val MAX_RETRY_AFTER_MS = 60_000L

        /**
         * Exponential backoff with jitter, never shorter than a server `Retry-After`,
         * which is itself capped at [MAX_RETRY_AFTER_MS].
         */
        internal fun retryDelayMs(
            attempt: Int,
            retryAfterMs: Long?,
            randomFraction: Double = Random.nextDouble(),
        ): Long {
            val base = RETRY_BACKOFF_MS shl (attempt - 1).coerceIn(0, 16)
            val jittered = base + (base * randomFraction / 2).toLong()
            val honored = (retryAfterMs ?: 0L).coerceAtMost(MAX_RETRY_AFTER_MS)
            return maxOf(jittered, honored)
        }

        /** Parses the seconds form of `Retry-After`; HTTP-date form is ignored. */
        internal fun retryAfterMs(resp: io.ktor.client.statement.HttpResponse?): Long? =
            resp?.headers?.get(HttpHeaders.RetryAfter)?.trim()?.toLongOrNull()
                ?.takeIf { it >= 0 }?.times(1000L)

        /**
         * One OkHttp-backed client shared by every [LlmClient] instance for the whole
         * process lifetime: creating one per session leaked dispatcher threads and
         * connection pools. Never closed - it lives as long as the app.
         */
        private val sharedClient: HttpClient by lazy {
            HttpClient(OkHttp) {
                install(ContentNegotiation) {
                    json(Json {
                        ignoreUnknownKeys = true
                        encodeDefaults = true
                        explicitNulls = false
                    })
                }
                install(SSE)
                install(HttpTimeout) {
                    requestTimeoutMillis = 120_000
                    connectTimeoutMillis = 30_000
                    socketTimeoutMillis = SOCKET_TIMEOUT_MS
                }
            }
        }

        fun defaultClient(): HttpClient = sharedClient
    }
}
