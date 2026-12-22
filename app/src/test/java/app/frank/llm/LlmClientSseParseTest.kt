package app.frank.llm

import app.cash.turbine.test
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** OpenAI-compatible wire parsing and the terminal-event policy of the parser. */
class LlmClientSseParseTest : LlmSseHarness() {

    @Test
    fun `two token chunks then done`() = runTest {
        val ev = sseParse(
            lines(
                """{"id":"c","choices":[{"delta":{"content":"Hel"},"finish_reason":null}]}""",
                """{"id":"c","choices":[{"delta":{"content":"lo"},"finish_reason":null}]}""",
                """{"id":"c","choices":[{"delta":{},"finish_reason":"stop"}]}""",
            ),
        )
        ev.test {
            assertEquals(ChatEvent.Token("Hel"), awaitItem())
            assertEquals(ChatEvent.Token("lo"), awaitItem())
            val done = awaitItem()
            assertTrue(done is ChatEvent.Done)
            assertEquals("Hello", (done as ChatEvent.Done).content)
            assertEquals("stop", done.finishReason)
            awaitComplete()
        }
    }

    @Test
    fun `tool call assembled across chunks`() = runTest {
        val ev = sseParse(
            lines(
                """{"id":"c","choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_1","type":"function","function":{"name":"fn","arguments":""}}]},"finish_reason":null}]}""",
                """{"id":"c","choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"{\"a\":"}}]},"finish_reason":null}]}""",
                """{"id":"c","choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"1}"}}]},"finish_reason":null}]}""",
                """{"id":"c","choices":[{"delta":{},"finish_reason":"tool_calls"}]}""",
            ),
        )
        ev.test {
            assertTrue(awaitItem() is ChatEvent.ToolCallDelta)
            assertTrue(awaitItem() is ChatEvent.ToolCallDelta)
            val done = awaitItem() as ChatEvent.Done
            assertEquals(1, done.toolCalls.size)
            val tc = done.toolCalls[0]
            assertEquals("call_1", tc.id)
            assertEquals("fn", tc.function.name)
            assertEquals("{\"a\":1}", tc.function.arguments)
            assertEquals("tool_calls", done.finishReason)
            awaitComplete()
        }
    }

    @Test
    fun `reasoning chunks concatenate into Done reasoning`() = runTest {
        val ev = sseParse(
            lines(
                """{"id":"c","choices":[{"delta":{"reasoning_content":"think"},"finish_reason":null}]}""",
                """{"id":"c","choices":[{"delta":{"reasoning_content":"ing"},"finish_reason":null}]}""",
                """{"id":"c","choices":[{"delta":{"content":"answer"},"finish_reason":null}]}""",
                """{"id":"c","choices":[{"delta":{},"finish_reason":"tool_calls"}]}""",
            ),
        )
        ev.test {
            assertEquals(ChatEvent.Reasoning("think"), awaitItem())
            assertEquals(ChatEvent.Reasoning("ing"), awaitItem())
            assertEquals(ChatEvent.Token("answer"), awaitItem())
            val done = awaitItem() as ChatEvent.Done
            assertEquals("thinking", done.reasoning)
            assertEquals("answer", done.content)
            assertEquals("tool_calls", done.finishReason)
            awaitComplete()
        }
    }

    @Test
    fun `usage chunk after finish_reason is parsed when awaited`() = runTest {
        val ev = sseParse(
            lines(
                """{"id":"c","choices":[{"delta":{"content":"Hi"},"finish_reason":null}]}""",
                """{"id":"c","choices":[{"delta":{},"finish_reason":"stop"}]}""",
                """{"id":"c","choices":[],"usage":{"prompt_tokens":1200,"completion_tokens":8,"prompt_tokens_details":{"cached_tokens":1024}}}""",
                """{"id":"c","choices":[{"delta":{"content":"LATE"},"finish_reason":null}]}""",
            ),
            awaitUsage = true,
        )
        ev.test {
            assertEquals(ChatEvent.Token("Hi"), awaitItem())
            assertTrue(awaitItem() is ChatEvent.Done)
            val usage = awaitItem() as ChatEvent.Usage
            assertEquals(176, usage.inputTokens)
            assertEquals(1024, usage.cachedReadTokens)
            assertEquals(8, usage.outputTokens)
            awaitComplete()
        }
    }

    @Test
    fun `the usage probe reads exactly one event after finish_reason`() = runTest {
        var extraPulls = 0
        val upstream = flow<String?> {
            emit("""{"id":"c","choices":[{"delta":{},"finish_reason":"stop"}]}""")
            emit("""{"id":"c","choices":[],"usage":{"prompt_tokens":10,"completion_tokens":2}}""")
            while (true) {
                extraPulls++
                emit("""{"id":"c","choices":[{"delta":{"content":"LATE"},"finish_reason":null}]}""")
            }
        }
        val events = sseParse(upstream, awaitUsage = true).toList()
        assertEquals(2, events.size)
        assertTrue(events[0] is ChatEvent.Done)
        assertEquals(10, (events[1] as ChatEvent.Usage).inputTokens)
        assertEquals(1, extraPulls)
    }

    @Test
    fun `zero-chunk stream surfaces error, not a silent empty done`() = runTest {
        sseParse(lines()).test {
            val err = awaitItem()
            assertTrue("expected Error, got $err", err is ChatEvent.Error)
            awaitComplete()
        }
    }

    @Test
    fun `mid-stream error frame surfaces terminal error, not a synthesized done`() = runTest {
        val ev = sseParse(
            lines(
                """{"id":"c","choices":[{"delta":{"content":"partial"},"finish_reason":null}]}""",
                """{"error":{"message":"content filter","code":"content_filter_error"}}""",
            ),
        )
        ev.test {
            assertEquals(ChatEvent.Token("partial"), awaitItem())
            val err = awaitItem()
            assertTrue("expected Error, got $err", err is ChatEvent.Error)
            assertEquals(ProviderErrorKind.PROVIDER, (err as ChatEvent.Error).kind)
            assertEquals("content filter", err.detail)
            awaitComplete()
        }
    }

    @Test
    fun `error frame without message surfaces generic provider error`() = runTest {
        val ev = sseParse(lines("""{"error":{"code":"x"}}"""))
        ev.test {
            assertTrue(awaitItem() is ChatEvent.Error)
            awaitComplete()
        }
    }

    @Test
    fun `eof after content without finish reason is a truncation error, not a done`() = runTest {
        val ev = sseParse(
            // Plain flow: the stream ends by EOF with content but no finish_reason
            // chunk and no [DONE] — the reply was cut mid-stream.
            flowOf(
                """{"id":"c","choices":[{"delta":{"content":"partial"},"finish_reason":null}]}""",
            ),
        )
        ev.test {
            assertEquals(ChatEvent.Token("partial"), awaitItem())
            val err = awaitItem()
            assertTrue("expected Error, got $err", err is ChatEvent.Error)
            awaitComplete()
        }
    }

    @Test
    fun `missing tool call id synthesizes stable per-index id`() = runTest {
        val ev = sseParse(
            lines(
                """{"id":"c","choices":[{"delta":{"tool_calls":[{"index":0,"type":"function","function":{"name":"fn","arguments":"{}"}}]},"finish_reason":null}]}""",
                """{"id":"c","choices":[{"delta":{},"finish_reason":"tool_calls"}]}""",
            ),
        )
        ev.test {
            awaitItem()
            val done = awaitItem() as ChatEvent.Done
            assertEquals("call_0", done.toolCalls.single().id)
            awaitComplete()
        }
    }

    @Test
    fun `mock engine streams tokens and done`() = runTest {
        val body =
            "data: {\"id\":\"c\",\"choices\":[{\"delta\":{\"content\":\"Hi\"},\"finish_reason\":null}]}\r\n\r\n" +
                "data: {\"id\":\"c\",\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\r\n\r\ndata: [DONE]\r\n\r\n"
        val events = LlmClient(
            mockChannelHttp(body, HttpStatusCode.OK, "text/event-stream"),
            idleTimeoutMs = 0
        )
            .streamChat("https://api.test", "key", chatReq()).toList()
        assertEquals(ChatEvent.Token("Hi"), events[0])
        val done = events.last() as ChatEvent.Done
        assertEquals("Hi", done.content)
        assertEquals("stop", done.finishReason)
    }

    @Test
    fun `sseParse stops pulling upstream once finish_reason is seen`() = runTest {
        var extraPulls = 0
        val upstream = flow<String?> {
            emit("""{"id":"c","choices":[{"delta":{"content":"Hi"},"finish_reason":null}]}""")
            emit("""{"id":"c","choices":[{"delta":{},"finish_reason":"stop"}]}""")
            while (true) {
                extraPulls++
                emit("""{"id":"c","choices":[{"delta":{"content":"LATE"},"finish_reason":null}]}""")
            }
        }
        val events = sseParse(upstream).toList()
        assertEquals(ChatEvent.Token("Hi"), events[0])
        val done = events[1] as ChatEvent.Done
        assertEquals("stop", done.finishReason)
        assertEquals(2, events.size)
        // takeWhile probes exactly one more item after Done, then cancels upstream.
        assertEquals(1, extraPulls)
    }
}
