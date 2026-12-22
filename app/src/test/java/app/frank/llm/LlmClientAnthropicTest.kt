package app.frank.llm

import app.frank.connections.ProviderKind
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Anthropic Messages wire: stop reasons, usage, truncation and error frames. */
class LlmClientAnthropicTest : LlmSseHarness() {

    @Test
    fun `anthropic stops reading after message_stop`() = runTest {
        captures.clear()
        val body = """data: {"type":"message_stop"}""" + "\r\n\r\n" +
            """data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"LATE"}}""" +
            "\r\n\r\n"
        val events = LlmClient(captureHttp(body), idleTimeoutMs = 0)
            .streamChat("https://api.test", "key", chatReq(), ProviderKind.ANTHROPIC_COMPAT)
            .toList()
        assertEquals(1, events.size)
        assertTrue(events.single() is ChatEvent.Done)
    }

    @Test
    fun `anthropic mid-stream error frame surfaces terminal error`() = runTest {
        captures.clear()
        val body =
            """data: {"type":"message_start","message":{"id":"m","usage":{"input_tokens":10}}}""" + "\r\n\r\n" +
                """data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"partial"}}""" + "\r\n\r\n" +
                """data: {"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}""" + "\r\n\r\n"
        val events = LlmClient(captureHttp(body), idleTimeoutMs = 0)
            .streamChat("https://api.test", "key", chatReq(), ProviderKind.ANTHROPIC_COMPAT)
            .toList()
        // message_start usage stays ahead of the content it preceded in the raw stream.
        assertEquals(ChatEvent.Usage(inputTokens = 10), events[0])
        assertEquals(ChatEvent.Token("partial"), events[1])
        val err = events[2] as ChatEvent.Error
        assertEquals(ProviderErrorKind.PROVIDER, err.kind)
        assertEquals("Overloaded", err.detail)
        assertTrue("no Done may follow an error frame", events.none { it is ChatEvent.Done })
    }

    @Test
    fun `anthropic max_tokens stop reason maps to length`() = runTest {
        captures.clear()
        val body =
            """data: {"type":"message_start","message":{"id":"m","usage":{"input_tokens":10}}}""" + "\r\n\r\n" +
                """data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"cut"}}""" + "\r\n\r\n" +
                """data: {"type":"message_delta","delta":{"stop_reason":"max_tokens"},"usage":{"output_tokens":8}}""" + "\r\n\r\n" +
                """data: {"type":"message_stop"}""" + "\r\n\r\n"
        val events = LlmClient(captureHttp(body), idleTimeoutMs = 0)
            .streamChat("https://api.test", "key", chatReq(), ProviderKind.ANTHROPIC_COMPAT)
            .toList()
        assertEquals("length", (events.last() as ChatEvent.Done).finishReason)
    }

    @Test
    fun `anthropic eof without message stop surfaces a truncation error`() = runTest {
        captures.clear()
        val body =
            """data: {"type":"message_start","message":{"id":"m","usage":{"input_tokens":10}}}""" + "\r\n\r\n" +
                """data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"partial"}}""" + "\r\n\r\n"
        val events = LlmClient(captureHttp(body), idleTimeoutMs = 0)
            .streamChat("https://api.test", "key", chatReq(), ProviderKind.ANTHROPIC_COMPAT)
            .toList()
        assertTrue("expected a terminal Error, got $events", events.last() is ChatEvent.Error)
        assertTrue(
            "no Done may be synthesized from a truncated stream",
            events.none { it is ChatEvent.Done })
    }

    @Test
    fun `anthropic eof after a delivered stop reason still completes`() = runTest {
        captures.clear()
        val body =
            """data: {"type":"message_start","message":{"id":"m","usage":{"input_tokens":10}}}""" + "\r\n\r\n" +
                """data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"done text"}}""" + "\r\n\r\n" +
                """data: {"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":3}}""" + "\r\n\r\n"
        val events = LlmClient(captureHttp(body), idleTimeoutMs = 0)
            .streamChat("https://api.test", "key", chatReq(), ProviderKind.ANTHROPIC_COMPAT)
            .toList()
        val done = events.last() as ChatEvent.Done
        assertEquals("stop", done.finishReason)
        assertEquals("done text", done.content)
        assertTrue(events.none { it is ChatEvent.Error })
    }

    @Test
    fun `anthropic usage events flow from message_start and message_delta`() = runTest {
        val body =
            """data: {"type":"message_start","message":{"id":"m","usage":{"input_tokens":900,"cache_read_input_tokens":800,"cache_creation_input_tokens":50,"output_tokens":1}}}""" + "\r\n\r\n" +
                """data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Yo"}}""" + "\r\n\r\n" +
                """data: {"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":12}}""" + "\r\n\r\n" +
                """data: {"type":"message_stop"}""" + "\r\n\r\n"
        val events = LlmClient(captureHttp(body), idleTimeoutMs = 0)
            .streamChat("https://api.test", "key", chatReq(), ProviderKind.ANTHROPIC_COMPAT)
            .toList()
        val usages = events.filterIsInstance<ChatEvent.Usage>()
        assertEquals(2, usages.size)
        assertEquals(900, usages[0].inputTokens)
        assertEquals(800, usages[0].cachedReadTokens)
        assertEquals(50, usages[0].cacheWriteTokens)
        assertEquals(12, usages[1].outputTokens)
        assertTrue(events.any { it is ChatEvent.Done })
    }

    @Test
    fun `anthropic thinking signature is carried on the tool call`() = runTest {
        captures.clear()
        val body =
            """data: {"type":"message_start","message":{"id":"m","usage":{"input_tokens":10}}}""" + "\r\n\r\n" +
                """data: {"type":"content_block_start","index":0,"content_block":{"type":"thinking"}}""" + "\r\n\r\n" +
                """data: {"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"plan"}}""" + "\r\n\r\n" +
                """data: {"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"sig-123"}}""" + "\r\n\r\n" +
                """data: {"type":"content_block_stop","index":0}""" + "\r\n\r\n" +
                """data: {"type":"content_block_start","index":1,"content_block":{"type":"tool_use","id":"call1","name":"search_food"}}""" + "\r\n\r\n" +
                """data: {"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":"{\"query\":\"oats\"}"}}""" + "\r\n\r\n" +
                """data: {"type":"content_block_stop","index":1}""" + "\r\n\r\n" +
                """data: {"type":"message_delta","delta":{"stop_reason":"tool_use"},"usage":{"output_tokens":5}}""" + "\r\n\r\n" +
                """data: {"type":"message_stop"}""" + "\r\n\r\n"
        val events = LlmClient(captureHttp(body), idleTimeoutMs = 0)
            .streamChat("https://api.test", "key", chatReq(), ProviderKind.ANTHROPIC_COMPAT)
            .toList()
        val done = events.last() as ChatEvent.Done
        assertEquals("plan", done.reasoning)
        val call = done.toolCalls.single()
        assertEquals("call1", call.id)
        assertEquals("search_food", call.function.name)
        assertEquals(
            listOf(ThinkingBlock(type = "thinking", thinking = "plan", signature = "sig-123")),
            call.function.thinkingBlocks,
        )
        assertEquals(null, call.function.thoughtSignature)
    }

    @Test
    fun `thinking block without a signature is not stored for replay`() = runTest {
        captures.clear()
        val body =
            """data: {"type":"content_block_start","index":0,"content_block":{"type":"thinking"}}""" + "\r\n\r\n" +
                """data: {"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"unsigned"}}""" + "\r\n\r\n" +
                """data: {"type":"content_block_stop","index":0}""" + "\r\n\r\n" +
                """data: {"type":"content_block_start","index":1,"content_block":{"type":"tool_use","id":"call1","name":"search_food"}}""" + "\r\n\r\n" +
                """data: {"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":"{}"}}""" + "\r\n\r\n" +
                """data: {"type":"content_block_stop","index":1}""" + "\r\n\r\n" +
                """data: {"type":"message_delta","delta":{"stop_reason":"tool_use"}}""" + "\r\n\r\n" +
                """data: {"type":"message_stop"}""" + "\r\n\r\n"
        val events = LlmClient(captureHttp(body), idleTimeoutMs = 0)
            .streamChat("https://api.test", "key", chatReq(), ProviderKind.ANTHROPIC_COMPAT)
            .toList()
        val done = events.last() as ChatEvent.Done
        assertTrue(done.toolCalls.single().function.thinkingBlocks.isEmpty())
    }

    @Test
    fun `anthropic multiple thinking and redacted blocks are captured in order`() = runTest {
        captures.clear()
        val body =
            """data: {"type":"content_block_start","index":0,"content_block":{"type":"thinking"}}""" + "\r\n\r\n" +
                """data: {"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"one"}}""" + "\r\n\r\n" +
                """data: {"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"s1"}}""" + "\r\n\r\n" +
                """data: {"type":"content_block_stop","index":0}""" + "\r\n\r\n" +
                """data: {"type":"content_block_start","index":1,"content_block":{"type":"redacted_thinking","data":"opaque"}}""" + "\r\n\r\n" +
                """data: {"type":"content_block_stop","index":1}""" + "\r\n\r\n" +
                """data: {"type":"content_block_start","index":2,"content_block":{"type":"thinking"}}""" + "\r\n\r\n" +
                """data: {"type":"content_block_delta","index":2,"delta":{"type":"thinking_delta","thinking":"two"}}""" + "\r\n\r\n" +
                """data: {"type":"content_block_delta","index":2,"delta":{"type":"signature_delta","signature":"s2"}}""" + "\r\n\r\n" +
                """data: {"type":"content_block_stop","index":2}""" + "\r\n\r\n" +
                """data: {"type":"content_block_start","index":3,"content_block":{"type":"tool_use","id":"call1","name":"search_food"}}""" + "\r\n\r\n" +
                """data: {"type":"content_block_delta","index":3,"delta":{"type":"input_json_delta","partial_json":"{}"}}""" + "\r\n\r\n" +
                """data: {"type":"content_block_stop","index":3}""" + "\r\n\r\n" +
                """data: {"type":"message_delta","delta":{"stop_reason":"tool_use"}}""" + "\r\n\r\n" +
                """data: {"type":"message_stop"}""" + "\r\n\r\n"
        val events = LlmClient(captureHttp(body), idleTimeoutMs = 0)
            .streamChat("https://api.test", "key", chatReq(), ProviderKind.ANTHROPIC_COMPAT)
            .toList()
        val done = events.last() as ChatEvent.Done
        assertEquals(
            listOf(
                ThinkingBlock(type = "thinking", thinking = "one", signature = "s1"),
                ThinkingBlock(type = "redacted_thinking", data = "opaque"),
                ThinkingBlock(type = "thinking", thinking = "two", signature = "s2"),
            ),
            done.toolCalls.single().function.thinkingBlocks,
        )
    }
}
