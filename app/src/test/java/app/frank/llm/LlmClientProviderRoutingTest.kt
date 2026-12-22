package app.frank.llm

import app.frank.connections.ProviderKind
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which wire and auth an explicit or omitted provider kind selects. */
class LlmClientProviderRoutingTest : LlmSseHarness() {

    @Test
    fun `m4 - OpenAI-compat kind with anthropic-looking host uses OpenAI wire and Bearer auth`() =
        runTest {
            captures.clear()
            val events = LlmClient(captureHttp(openAiOkBody), idleTimeoutMs = 0)
                .streamChat(
                    "https://my-gateway.example/anthropic.com/v1",
                    "key",
                    chatReq(),
                    ProviderKind.OPENAI_COMPAT
                )
                .toList()
            assertTrue(events.last() is ChatEvent.Done)

            val c = captures.single()
            assertTrue(
                "expected chat completions, got ${c.url}",
                c.url.endsWith("/chat/completions")
            )
            assertEquals("Bearer key", c.auth)
            assertNull(c.apiKey)
            assertNull(c.anthropicVersion)
            assertEquals("m", c.bodyJson["model"]!!.jsonPrimitive.content)
            assertTrue(c.bodyJson.containsKey("messages"))
            assertTrue(!c.bodyJson.containsKey("system"))
        }

    @Test
    fun `m4 - ANTHROPIC_COMPAT kind on a non-anthropic host uses Messages wire and x-api-key`() =
        runTest {
            captures.clear()
            val events = LlmClient(captureHttp(anthropicOkBody), idleTimeoutMs = 0)
                .streamChat(
                    "https://proxy.example.com/v1",
                    "key",
                    chatReq(),
                    ProviderKind.ANTHROPIC_COMPAT
                )
                .toList()
            assertTrue(events.last() is ChatEvent.Done)

            val c = captures.single()
            assertTrue("expected messages endpoint, got ${c.url}", c.url.endsWith("/messages"))
            assertNull(c.auth)
            assertEquals("key", c.apiKey)
            assertEquals("2023-06-01", c.anthropicVersion)
            assertTrue(c.bodyJson.containsKey("max_tokens"))
            assertTrue(c.bodyJson.containsKey("messages"))
        }

    @Test
    fun `m4 - strict gateway 400 on parallel_tool_calls retries without it`() = runTest {
        captures.clear()
        val bodies = mutableListOf<JsonObject>()
        val http = scriptHttp(
            listOf(
                Script(
                    HttpStatusCode.BadRequest,
                    """{"error":{"message":"Unknown parameter: parallel_tool_calls"}}""",
                ),
                Script(HttpStatusCode.OK, openAiOkBody),
            ),
            onRequest = { req ->
                bodies += Json.parseToJsonElement((req.body as TextContent).text).jsonObject
            },
        )
        val events = LlmClient(http, idleTimeoutMs = 0).streamChat(
            "https://api.test",
            "key",
            chatReq().copy(parallelToolCalls = false),
        ).toList()
        assertEquals(2, bodies.size)
        assertEquals(false, bodies[0]["parallel_tool_calls"]?.jsonPrimitive?.content?.toBoolean())
        assertFalse(bodies[1].containsKey("parallel_tool_calls"))
        assertTrue(events.last() is ChatEvent.Done)
    }

    @Test
    fun `m4 - omitted kind falls back to OpenAI route even on anthropic dot com`() = runTest {
        captures.clear()
        val events = LlmClient(captureHttp(openAiOkBody), idleTimeoutMs = 0)
            .streamChat("https://api.anthropic.com/v1", "key", chatReq())
            .toList()
        assertTrue(events.last() is ChatEvent.Done)

        val c = captures.single()
        assertTrue("expected chat completions, got ${c.url}", c.url.endsWith("/chat/completions"))
        assertEquals("Bearer key", c.auth)
        assertNull(c.apiKey)
    }
}
