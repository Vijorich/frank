package app.frank.llm

import app.frank.connections.ProviderKind
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Transient-failure retry: what is retried, how long it waits, what is not re-billed. */
class LlmClientRetryTest : LlmSseHarness() {

    @Test
    fun `m5 - retryable statuses recover after one retry`() = runTest {
        listOf(
            HttpStatusCode.TooManyRequests to """{"error":{"message":"slow down"}}""",
            HttpStatusCode.InternalServerError to """{"error":{"message":"boom"}}""",
        ).forEach { (status, body) ->
            var hits = 0
            val http = scriptHttp(
                listOf(Script(status, body), Script(HttpStatusCode.OK, okStreamBody("Hi"))),
                onRequest = { hits++ },
            )
            val events =
                LlmClient(http, idleTimeoutMs = 0).streamChat("https://api.test", "key", chatReq())
                    .toList()
            assertEquals("$status attempts", 2, hits)
            assertEquals(ChatEvent.Token("Hi"), events[0])
            val done = events.last() as ChatEvent.Done
            assertEquals("Hi", done.content)
            assertTrue("$status emitted an error", events.none { it is ChatEvent.Error })
        }
    }

    @Test
    fun `m5 - persistent 429 exhausts all attempts then surfaces one typed error`() = runTest {
        var hits = 0
        val http = scriptHttp(
            listOf(
                Script(HttpStatusCode.TooManyRequests, """{"error":{"message":"slow down"}}"""),
            ),
            onRequest = { hits++ },
        )
        val events =
            LlmClient(http, idleTimeoutMs = 0).streamChat("https://api.test", "key", chatReq())
                .toList()
        assertEquals(LlmClient.MAX_ATTEMPTS, hits)
        val errors = events.filterIsInstance<ChatEvent.Error>()
        assertEquals(1, errors.size)
        assertEquals(429, errors.single().httpCode)
        assertEquals(ProviderErrorKind.RATE_LIMIT, errors.single().kind)
        assertTrue(errors.single().detail.contains("slow down"))
    }

    @Test
    fun `m5 - 401 fails immediately with no retry (auth is not transient)`() = runTest {
        var hits = 0
        val http = scriptHttp(
            listOf(
                Script(
                    HttpStatusCode.Unauthorized,
                    """{"error":{"message":"Incorrect API key"}}"""
                )
            ),
            onRequest = { hits++ },
        )
        val events =
            LlmClient(http, idleTimeoutMs = 0).streamChat("https://api.test", "key", chatReq())
                .toList()
        assertEquals(1, hits)
        val err = events.single() as ChatEvent.Error
        assertEquals(401, err.httpCode)
        assertEquals(ProviderErrorKind.AUTH, err.kind)
        assertTrue(err.detail.contains("Incorrect API key"))
    }

    @Test
    fun `m5 - partial content then transport error does NOT retry (duplicate risk)`() = runTest {
        var n = 0
        val engine = MockEngine { _ ->
            n++
            respond(
                content = ByteReadChannel(
                    """data: {"id":"c","choices":[{"delta":{"content":"H"},"finish_reason":null}]}""" +
                        "\r\n\r\n",
                ),
                status = HttpStatusCode.OK,
                headers = headersOf("Content-Type", "text/event-stream"),
            )
        }
        val http = HttpClient(engine) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
        val events =
            LlmClient(http, idleTimeoutMs = 0).streamChat("https://api.test", "key", chatReq())
                .toList()
        assertEquals(1, n)
        assertEquals(ChatEvent.Token("H"), events[0])
        // The channel ends after one chunk with no finish_reason: that is a truncation,
        // not a complete answer — and the partial content must not be retried
        // (duplicate risk), so exactly one attempt ran.
        val err = events.last() as ChatEvent.Error
        assertEquals(ProviderErrorKind.TRUNCATED_STREAM, err.kind)

        var factoryCalls = 0
        val probeFlow = LlmClient(http).withRetryIfTransient {
            factoryCalls++
            flow {
                emit(ChatEvent.Token("half"))
                emit(ChatEvent.Error(ProviderErrorKind.NETWORK, "reset", httpCode = null))
            }
        }
        val probeEvents = probeFlow.toList()
        assertEquals(1, factoryCalls)
        assertEquals(ChatEvent.Token("half"), probeEvents[0])
        assertTrue(probeEvents.last() is ChatEvent.Error)
    }

    @Test
    fun `m5 - transport failure with no http code is retryable`() = runTest {
        assertTrue(LlmClient.isRetryable(ChatEvent.Error(ProviderErrorKind.NETWORK, "reset", httpCode = null)))
        assertTrue(LlmClient.isRetryable(ChatEvent.Error(ProviderErrorKind.RATE_LIMIT, "limit", httpCode = 429)))
        assertTrue(LlmClient.isRetryable(ChatEvent.Error(ProviderErrorKind.SERVER, "boom", httpCode = 503)))
        assertTrue(!LlmClient.isRetryable(ChatEvent.Error(ProviderErrorKind.AUTH, "bad key", httpCode = 401)))
        assertTrue(!LlmClient.isRetryable(ChatEvent.Error(ProviderErrorKind.PROVIDER, "bad req", httpCode = 400)))
        // Deterministic configuration errors a re-POST cannot fix opt out explicitly.
        assertTrue(!LlmClient.isRetryable(ChatEvent.Error(ProviderErrorKind.NON_STREAMING, "no sse", retryable = false)))
    }

    @Test
    fun `m5 - non-streaming 200 response fails in one attempt (no retry)`() = runTest {
        var hits = 0
        val http = scriptHttp(
            listOf(Script(HttpStatusCode.OK, "")),
            onRequest = { hits++ },
        )
        val events =
            LlmClient(http, idleTimeoutMs = 0).streamChat("https://api.test", "key", chatReq())
                .toList()
        // The provider answered 200 with no SSE events at all: retrying would re-POST
        // the whole (billable) context three times before surfacing the same error.
        assertEquals(1, hits)
        val err = events.single() as ChatEvent.Error
        assertEquals(ProviderErrorKind.NON_STREAMING, err.kind)
        assertTrue(!LlmClient.isRetryable(err))
    }

    @Test
    fun `m5 - backoff grows exponentially and honors retry-after`() = runTest {
        val slept = mutableListOf<Long>()
        var calls = 0
        val retried = LlmClient(mockChannelHttp("", HttpStatusCode.OK, "text/event-stream"))
            .withRetryIfTransient(sleeper = { slept += it }) {
                calls++
                flowOf(
                    ChatEvent.Error(
                        ProviderErrorKind.RATE_LIMIT,
                        "slow down",
                        httpCode = 429,
                        retryAfterMs = if (calls == 1) 5_000L else null,
                    ),
                )
            }
        val events = retried.toList()
        assertEquals(LlmClient.MAX_ATTEMPTS, calls)
        assertEquals(2, slept.size)
        // Retry-After (5s) wins over the 1s base on the first wait.
        assertEquals(5_000L, slept[0])
        // Second wait: base 2000ms + up to 50% jitter.
        assertTrue("expected 2000..3000, got ${slept[1]}", slept[1] in 2_000L..3_000L)
        assertEquals(1, events.filterIsInstance<ChatEvent.Error>().size)
    }

    @Test
    fun `m5 - backoff base without retry-after is at least the base delay`() = runTest {
        assertEquals(1_000L, LlmClient.retryDelayMs(1, null, 0.0))
        assertEquals(2_000L, LlmClient.retryDelayMs(2, null, 0.0))
        assertEquals(1_500L, LlmClient.retryDelayMs(1, null, 1.0))
        assertEquals(9_000L, LlmClient.retryDelayMs(1, 9_000L, 0.0))
    }

    @Test
    fun `m5 - honored retry-after is capped so a huge value cannot stall a turn`() = runTest {
        assertEquals(LlmClient.MAX_RETRY_AFTER_MS, LlmClient.retryDelayMs(1, 3_600_000L, 0.0))
        assertEquals(60_000L, LlmClient.retryDelayMs(1, 60_000L, 0.0))
    }

    @Test
    fun `m5 - usage from a retried attempt is not double counted`() = runTest {
        var calls = 0
        val events = LlmClient().withRetryIfTransient {
            calls++
            if (calls == 1) {
                flowOf(
                    ChatEvent.Usage(inputTokens = 100),
                    ChatEvent.Error(ProviderErrorKind.NETWORK, "reset", httpCode = null),
                )
            } else {
                flowOf(
                    ChatEvent.Usage(inputTokens = 150),
                    ChatEvent.Token("hi"),
                    ChatEvent.Done("hi", emptyList(), "stop"),
                )
            }
        }.toList()
        assertEquals(2, calls)
        // The failed first attempt's input tokens are dropped; exactly the successful
        // attempt's usage is forwarded.
        val usages = events.filterIsInstance<ChatEvent.Usage>()
        assertEquals(1, usages.size)
        assertEquals(150, usages.single().inputTokens)
        // Usage stays ahead of the content it was buffered behind.
        assertEquals(ChatEvent.Usage(inputTokens = 150), events[0])
        assertEquals(ChatEvent.Token("hi"), events[1])
    }

    @Test
    fun `m5 - anthropic path retries 429 then succeeds`() = runTest {
        var hits = 0
        val http = scriptHttp(
            listOf(
                Script(HttpStatusCode.TooManyRequests, """{"error":{"message":"rate limited"}}"""),
                Script(HttpStatusCode.OK, anthropicTokenBody("Yo")),
            ),
            onRequest = { hits++ },
        )
        val events = LlmClient(http, idleTimeoutMs = 0)
            .streamChat("https://api.test", "key", chatReq(), ProviderKind.ANTHROPIC_COMPAT)
            .toList()
        assertEquals(2, hits)
        assertEquals(ChatEvent.Token("Yo"), events[0])
        val done = events.last() as ChatEvent.Done
        assertEquals("Yo", done.content)
        assertTrue(events.none { it is ChatEvent.Error })
    }
}
