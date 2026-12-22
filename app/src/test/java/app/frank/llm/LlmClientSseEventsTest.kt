package app.frank.llm

import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The raw SSE frame reader: frame joining, keep-alive skipping and the idle timeout. */
class LlmClientSseEventsTest : LlmSseHarness() {

    @Test
    fun `sseEvents joins multi-line data payloads and skips keep-alives`() = runTest {
        val raw = ": ping\r\n" +
            "data: {\"id\":\"c\",\"choices\":[{\"delta\":{\"content\":\"a\r\n" +
            "data: b\"},\"finish_reason\":null}]}\r\n" +
            "\r\n" +
            "data: [DONE]\r\n" +
            "\r\n"
        val events = sseEvents(ByteReadChannel(raw)).toList()
        assertEquals(2, events.size)
        assertTrue("joined payload expected, got ${events[0]}", events[0].contains("\"a\nb\""))
        assertEquals("[DONE]", events[1])
    }

    @Test
    fun `silent channel trips the idle timeout as provider stalled`() {
        val channel = ByteChannel()
        val ex = assertThrows(ProviderStalledException::class.java) {
            runBlocking { sseEvents(channel, idleTimeoutMs = 100).toList() }
        }
        assertTrue(ex.message!!.contains("stalled"))
        channel.close()
    }

    @Test
    fun `idle timeout does not fire while events keep arriving`() = runTest {
        val raw =
            "data: {\"id\":\"c\",\"choices\":[{\"delta\":{\"content\":\"a\"},\"finish_reason\":null}]}\r\n\r\n" +
                "data: {\"id\":\"c\",\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\r\n\r\n"
        val events = sseEvents(ByteReadChannel(raw), idleTimeoutMs = 60_000).toList()
        assertEquals(2, events.size)
    }
}
