package app.frank.llm

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals

/**
 * Mock HTTP engines and SSE bodies shared by the `LlmClient` streaming tests. The
 * mock engines answer from in-memory channels so a test can assert on the exact
 * request that went out as well as the events that came back.
 */
abstract class LlmSseHarness {

    /** A mock data-line flow: [chunks] then the `[DONE]` sentinel. */
    protected fun lines(vararg chunks: String): Flow<String?> = flow {
        chunks.forEach { emit(it) }
        emit("[DONE]")
    }

    protected fun chatReq() =
        ChatCompletionRequest(model = "m", messages = listOf(ChatMessageDto.of("user", "hi")))

    protected fun mockChannelHttp(
        body: String,
        status: HttpStatusCode,
        contentType: String
    ): HttpClient {
        val engine = MockEngine { _ ->
            respond(
                content = ByteReadChannel(body),
                status = status,
                headers = headersOf("Content-Type", contentType),
            )
        }
        return HttpClient(engine) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
    }

    /** Streams [body] through the real client and returns its single terminal error. */
    protected fun streamErrorMock(
        body: String,
        status: HttpStatusCode,
        contentType: ContentType,
    ): ChatEvent.Error = runBlocking {
        val events = LlmClient(
            mockChannelHttp(body, status, contentType.toString()),
            idleTimeoutMs = 0,
        ).streamChat("https://api.test", "key", chatReq()).toList()
        assertEquals("expected exactly one terminal event, got $events", 1, events.size)
        events.single() as ChatEvent.Error
    }

    protected val openAiOkBody =
        "data: {\"id\":\"c\",\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\r\n\r\n" +
            "data: [DONE]\r\n\r\n"

    protected val anthropicOkBody =
        "data: {\"type\":\"message_stop\"}\r\n\r\n"

    class Capture(req: HttpRequestData) {
        val url: String = req.url.toString()
        val auth: String? = req.headers[HttpHeaders.Authorization]
        val apiKey: String? = req.headers["x-api-key"]
        val anthropicVersion: String? = req.headers["anthropic-version"]
        val bodyJson: JsonObject by lazy {
            val text = (req.body as TextContent).text
            Json.parseToJsonElement(text).jsonObject
        }
    }

    protected val captures = mutableListOf<Capture>()

    protected fun captureHttp(
        response: String,
        status: HttpStatusCode = HttpStatusCode.OK
    ): HttpClient {
        val engine = MockEngine { req ->
            captures += Capture(req)
            respond(
                content = ByteReadChannel(response), status = status,
                headers = headersOf("Content-Type", "text/event-stream")
            )
        }
        return HttpClient(engine) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
    }

    class Script(
        val status: HttpStatusCode,
        val body: String,
    )

    /** Answers request n with script n, pinning the last script once exhausted. */
    protected fun scriptHttp(
        scripts: List<Script>,
        contentType: String = "text/event-stream",
        onRequest: (HttpRequestData) -> Unit = {},
    ): HttpClient {
        var n = 0
        val engine = MockEngine { req ->
            onRequest(req)
            val s = scripts[minOf(n, scripts.lastIndex)]
            n++
            respond(
                content = ByteReadChannel(s.body),
                status = s.status,
                headers = headersOf("Content-Type", contentType),
            )
        }
        return HttpClient(engine) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
    }

    protected fun okStreamBody(text: String) =
        """data: {"id":"c","choices":[{"delta":{"content":"$text"},"finish_reason":null}]}""" +
            "\r\n\r\ndata: {\"id\":\"c\",\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}" +
            "\r\n\r\ndata: [DONE]\r\n\r\n"

    protected fun anthropicTokenBody(text: String) =
        """data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"$text"}}""" +
            "\r\n\r\ndata: {\"type\":\"message_stop\"}\r\n\r\n"
}
