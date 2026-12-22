package app.frank.chatvm

import androidx.test.core.app.ApplicationProvider
import app.frank.connections.ProviderKind
import app.frank.context.TokenCounter
import app.frank.llm.ChatEvent
import app.frank.llm.FunctionCall
import app.frank.llm.ToolCall
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatTurnBudgetTest : ChatTurnHarness() {

    @Test
    fun `max 32 rounds caps and surfaces error`() = runTest {
        val chat = store.create()
        val call = ToolCall(id = "r", function = FunctionCall("inf", "{}"))
        val llm = FakeLlm(*Array(40) { listOf(ChatEvent.Done("", listOf(call), "tool_calls")) })
        val exe = object : ToolExecutorPort {
            override suspend fun execute(call: ToolCall) =
                ToolResultData(call.id, call.function.name, "ok", false)
        }
        val v = vm(chat.id, this, llm, exe)
        v.sendAndWait("spam")
        assertEquals(32, llm.requests.size)
        assertNotNull(v.error.value)
        assertTrue(v.error.value!!.contains("32"))
        // The cap is visible in the transcript too, not only in the status.
        val msgs = store.get(chat.id)!!.messages
        assertEquals(v.error.value, msgs.last().errorHeadline)
        assertTrue(msgs.last().isError)
        assertEquals("assistant", msgs.last().role)
    }

    @Test
    fun `turn token budget stops round 2 with the budget error, not max rounds`() = runTest {
        val chat = store.create()
        val call = ToolCall(id = "c1", function = FunctionCall("fn1", "{}"))
        val llm = FakeLlm(
            // Round 1 bills 501k tokens via its usage event, then asks for a tool.
            // The budget sits far above round 1's pre-flight input estimate (the
            // real tool schemas bill a few thousand) but far below what was spent.
            listOf(
                ChatEvent.Usage(inputTokens = 500_000, outputTokens = 1_000),
                ChatEvent.Done("", listOf(call), "tool_calls"),
            ),
            // Round 2 must never be billed: 501k spent > 100k budget stops first.
            listOf(ChatEvent.Done("never billed", emptyList(), "stop")),
        )
        val exe = object : ToolExecutorPort {
            override suspend fun execute(call: ToolCall) =
                ToolResultData(call.id, call.function.name, "ok", false)
        }
        val h = ChatVmDepsHarness(chatVmOkEngine())
        val connId = h.seedConnectedProvider("f", "gpt")
        h.awaitProvider(connId)
        h.selectCloud(connId, "gpt")
        val settings = ChatSettings(ApplicationProvider.getApplicationContext())
        settings.setMaxTurnTokens(100_000L)
        val v = h.vm(
            store = store,
            chatId = chat.id,
            scope = this,
            llm = llm,
            tools = exe,
            runtimeOverride = h.runtime(chatSettingsOverride = settings),
        )
        v.sendAndWait("go")
        // Round 1 ran (the gate must not fire before anything is billed) and its
        // tool executed; round 2 was stopped by the budget gate pre-billing.
        assertEquals(1, llm.requests.size)
        assertEquals(
            listOf("user", "assistant", "tool", "assistant"),
            store.get(chat.id)!!.messages.map { it.role })
        assertNotNull(v.error.value)
        assertTrue(v.error.value!!.contains("100000"))
        // capped = false on the budget path: the max-rounds error stays suppressed.
        assertFalse(v.error.value!!.contains("Stopped after"))
        val msgs = store.get(chat.id)!!.messages
        assertTrue(msgs.last().isError)
        assertEquals("assistant", msgs.last().role)
    }

    @Test
    fun `no usage event still bills the local estimate against the budget`() = runTest {
        val exe = object : ToolExecutorPort {
            override suspend fun execute(call: ToolCall) =
                ToolResultData(call.id, call.function.name, "ok", false)
        }
        val call = ToolCall(id = "c1", function = FunctionCall("fn1", "{}"))

        // Probe run with no budget: captures the real round-1 request so the budget can
        // sit strictly between the round-1 and round-2 estimates (history only grows,
        // so round 2 re-estimates higher). A probe is needed because the estimate is
        // dominated by the system prompt plus the real tool schemas.
        val probeChat = store.create()
        val probeLlm = FakeLlm(
            listOf(ChatEvent.Done("", listOf(call), "tool_calls")),
            listOf(ChatEvent.Done("done", emptyList(), "stop")),
        )
        val probeH = ChatVmDepsHarness(chatVmOkEngine())
        val probeConn = probeH.seedConnectedProvider("f", "gpt")
        probeH.awaitProvider(probeConn)
        probeH.selectCloud(probeConn, "gpt")
        val probeVm = probeH.vm(
            store = store,
            chatId = probeChat.id,
            scope = this,
            llm = probeLlm,
            tools = exe
        )
        probeVm.sendAndWait("go")
        val req = probeLlm.requests.first()
        val counter = TokenCounter.forCloud("gpt", ProviderKind.OPENAI_COMPAT)
        val sysText = (req.messages.first().content as JsonPrimitive).content
        val roundOneEstimate = counter.count(sysText) + counter.toolDefTokens(req.tools.orEmpty()) +
            MessageMapper.trimCloudHistory(req.messages, Int.MAX_VALUE / 4, counter).tokens

        val budget = roundOneEstimate.toLong() * 3 / 2
        val chat = store.create()
        val llm = FakeLlm(
            // No usage event on any round: only the estimate fallback can bill round 1.
            listOf(ChatEvent.Done("", listOf(call), "tool_calls")),
            listOf(ChatEvent.Done("never billed", emptyList(), "stop")),
        )
        val h = ChatVmDepsHarness(chatVmOkEngine())
        val connId = h.seedConnectedProvider("f", "gpt")
        h.awaitProvider(connId)
        h.selectCloud(connId, "gpt")
        val settings = ChatSettings(ApplicationProvider.getApplicationContext())
        settings.setMaxTurnTokens(budget)
        val v = h.vm(
            store = store,
            chatId = chat.id,
            scope = this,
            llm = llm,
            tools = exe,
            runtimeOverride = h.runtime(chatSettingsOverride = settings),
        )
        v.sendAndWait("go")
        // Round 1 ran and its estimate was billed; round 2 stopped pre-flight by the
        // accumulated estimate. Without the fallback the turn would finish normally.
        assertEquals(1, llm.requests.size)
        assertNotNull(v.error.value)
        assertTrue(v.error.value!!.contains(budget.toString()))
        assertFalse(v.error.value!!.contains("Stopped after"))
        val msgs = store.get(chat.id)!!.messages
        assertTrue(msgs.last().isError)
        assertEquals("assistant", msgs.last().role)
    }
}
