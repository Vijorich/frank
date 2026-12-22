package app.frank.connections

import app.frank.llm.LlmModel
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

private fun mockClient(engine: MockEngine) = HttpClient(engine) {
    install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
}

class ConnectionValidatorTest {

    @Test
    fun `200 returns Connected with model ids`() = runTest {
        val engine = MockEngine {
            respond(
                """{"data":[{"id":"gpt-4o"},{"id":"gpt-4o-mini"}]}""",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val status = ConnectionValidator(mockClient(engine))
            .validate(ProviderKind.OPENAI_COMPAT, null, "sk-x")
        assertEquals(
            ConnectionStatus.Connected(
                listOf(
                    LlmModel("gpt-4o"),
                    LlmModel("gpt-4o-mini")
                )
            ), status
        )
    }

    @Test
    fun `200 with non-JSON body returns HttpError invalid response`() = runTest {
        val engine = MockEngine {
            respond(
                "<html><body>not json</body></html>",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "text/html"),
            )
        }
        val status = ConnectionValidator(mockClient(engine))
            .validate(ProviderKind.OPENAI_COMPAT, null, "k")
        assertEquals(ConnectionStatus.HttpError(200, "invalid /models response"), status)
    }

    @Test
    fun `parses provider-reported context length when present`() = runTest {
        val engine = MockEngine {
            respond(
                """{"data":[{"id":"deepseek-chat","context_length":64000},{"id":"no-context"}]}""",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val status = ConnectionValidator(mockClient(engine))
            .validate(ProviderKind.OPENAI_COMPAT, null, "sk-x")
        val models = (status as ConnectionStatus.Connected).models
        assertEquals(64_000, models.first { it.id == "deepseek-chat" }.context)
        assertEquals(null, models.first { it.id == "no-context" }.context)
    }

    @Test
    fun `sends bearer auth header`() = runTest {
        val engine = MockEngine { request ->
            assertEquals("Bearer sk-key", request.headers[HttpHeaders.Authorization])
            respond(
                """{"data":[]}""",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        ConnectionValidator(mockClient(engine)).validate(ProviderKind.OPENAI_COMPAT, null, "sk-key")
    }

    @Test
    fun `401 returns HttpError invalid key`() = runTest {
        val engine = MockEngine { respondError(HttpStatusCode.Unauthorized) }
        val status = ConnectionValidator(mockClient(engine)).validate(
            ProviderKind.OPENAI_COMPAT,
            null,
            "bad"
        )
        assertEquals(ConnectionStatus.HttpError(401, "Invalid API key"), status)
    }

    @Test
    fun `404 returns HttpError no models endpoint`() = runTest {
        val engine = MockEngine { respondError(HttpStatusCode.NotFound) }
        val status =
            ConnectionValidator(mockClient(engine)).validate(ProviderKind.OPENAI_COMPAT, null, "k")
        assertEquals(ConnectionStatus.HttpError(404, "No /models endpoint"), status)
    }

    @Test
    fun `500 returns HttpError with body snippet`() = runTest {
        val engine = MockEngine { respond("server exploded", HttpStatusCode.InternalServerError) }
        val status =
            ConnectionValidator(mockClient(engine)).validate(ProviderKind.OPENAI_COMPAT, null, "k")
        assertEquals(ConnectionStatus.HttpError(500, "server exploded"), status)
    }

    @Test
    fun `io exception returns NetworkError`() = runTest {
        val engine = MockEngine { throw IOException("boom") }
        val status =
            ConnectionValidator(mockClient(engine)).validate(ProviderKind.OPENAI_COMPAT, null, "k")
        assertTrue(status is ConnectionStatus.NetworkError)
    }

    @Test
    fun `cleartext io exception names the network policy instead of unreachable`() = runTest {
        val engine = MockEngine {
            throw IOException("CLEARTEXT communication to api.test not permitted by network security policy")
        }
        val status =
            ConnectionValidator(mockClient(engine)).validate(ProviderKind.OPENAI_COMPAT, null, "k")
        assertEquals(
            ConnectionStatus.NetworkError("cleartext HTTP blocked by network policy; use https://"),
            status,
        )
    }

    @Test
    fun `wrapped cleartext io exception is found in the cause chain`() = runTest {
        // OkHttp wraps the cleartext-blocked IOException (RouteException etc.), so the
        // CLEARTEXT marker may sit on a cause, not on the outermost message.
        val engine = MockEngine {
            throw IOException(
                "Failed to connect to api.test",
                IOException("CLEARTEXT communication to api.test not permitted by network security policy"),
            )
        }
        val status =
            ConnectionValidator(mockClient(engine)).validate(ProviderKind.OPENAI_COMPAT, null, "k")
        assertEquals(
            ConnectionStatus.NetworkError("cleartext HTTP blocked by network policy; use https://"),
            status,
        )
    }

    @Test
    fun `non-IO exception returns failed status instead of propagating`() = runTest {
        val engine = MockEngine { throw IllegalStateException("malformed url") }
        val status =
            ConnectionValidator(mockClient(engine)).validate(ProviderKind.OPENAI_COMPAT, null, "k")
        assertTrue(status is ConnectionStatus.NetworkError)
    }

    @Test
    fun `cancellation is rethrown, not swallowed into a status`() = runTest {
        val engine = MockEngine { throw kotlinx.coroutines.CancellationException("cancelled") }
        try {
            ConnectionValidator(mockClient(engine)).validate(ProviderKind.OPENAI_COMPAT, null, "k")
            org.junit.Assert.fail("expected CancellationException")
        } catch (e: kotlinx.coroutines.CancellationException) {
            // expected
        }
    }

    @Test
    fun `anthropic sends x-api-key header`() = runTest {
        val engine = MockEngine { request ->
            assertEquals("sk-ant-key", request.headers["x-api-key"])
            assertEquals("2023-06-01", request.headers["anthropic-version"])
            assertEquals(null, request.headers[HttpHeaders.Authorization])
            respond(
                """{"data":[{"id":"claude-sonnet-4-20250514"}]}""",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        val status = ConnectionValidator(mockClient(engine))
            .validate(ProviderKind.ANTHROPIC_COMPAT, null, "sk-ant-key")
        assertEquals(
            ConnectionStatus.Connected(listOf(LlmModel("claude-sonnet-4-20250514"))),
            status
        )
    }

    @Test
    fun `anthropic default base URL joins v1 slash models with single slash`() = runTest {
        var requested: String? = null
        val engine = MockEngine { request ->
            requested = request.url.toString()
            respond(
                """{"data":[]}""",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        ConnectionValidator(mockClient(engine)).validate(ProviderKind.ANTHROPIC_COMPAT, null, "k")
        assertEquals("https://api.anthropic.com/v1/models", requested)
    }

    @Test
    fun `openai-compat base joins single slash with and without trailing slash`() = runTest {
        for (base in listOf("https://api.test/v1", "https://api.test/v1/")) {
            var requested: String? = null
            val engine = MockEngine { request ->
                requested = request.url.toString()
                respond(
                    """{"data":[]}""",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "application/json")
                )
            }
            ConnectionValidator(mockClient(engine))
                .validate(ProviderKind.OPENAI_COMPAT, base, "k")
            assertEquals("https://api.test/v1/models", requested)
        }
    }

    @Test
    fun `a blank key sends no auth header - the keyless loopback case`() = runTest {
        val requests = mutableListOf<io.ktor.http.Headers>()
        val engine = MockEngine { request ->
            requests += request.headers
            respond(
                """{"data":[{"id":"local-model"}]}""",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val status = ConnectionValidator(mockClient(engine))
            .validate(ProviderKind.OPENAI_COMPAT, "http://127.0.0.1:11434/v1", "")
        assertTrue(status is ConnectionStatus.Connected)
        // Strict local servers reject empty credentials: the header must be absent,
        // not present-but-empty.
        assertTrue(requests.single()[HttpHeaders.Authorization] == null)
    }

    @Test
    fun `a present key still rides the Authorization header`() = runTest {
        val requests = mutableListOf<io.ktor.http.Headers>()
        val engine = MockEngine { request ->
            requests += request.headers
            respond(
                """{"data":[{"id":"m"}]}""",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        ConnectionValidator(mockClient(engine))
            .validate(ProviderKind.OPENAI_COMPAT, null, "sk-x")
        assertTrue(requests.single()[HttpHeaders.Authorization] == "Bearer sk-x")
    }
}
