@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package app.frank.chatvm

import app.frank.llm.ChatCompletionRequest
import app.frank.llm.ChatEvent
import app.frank.llm.FunctionCall
import app.frank.llm.LlmClient
import app.frank.connections.ProviderKind
import app.frank.llm.ToolCall
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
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
class ChatTurnToolRoundTest : ChatTurnHarness() {

    @Test
    fun `one tool round produces user-assistant-tool-assistant`() = runTest {
        val chat = store.create()
        val call =
            ToolCall(id = "c1", function = FunctionCall("get_weather", "{\"city\":\"Paris\"}"))
        val llm = FakeLlm(
            listOf(ChatEvent.Done("", listOf(call), "tool_calls")),
            listOf(ChatEvent.Token("sunny"), ChatEvent.Done("sunny", emptyList(), "stop")),
        )
        val exe = object : ToolExecutorPort {
            override suspend fun execute(call: ToolCall) =
                ToolResultData(call.id, call.function.name, "sunny", false)
        }
        val v = vm(chat.id, this, llm, exe)
        v.sendAndWait("paris?")
        val msgs = store.get(chat.id)!!.messages
        assertEquals(listOf("user", "assistant", "tool", "assistant"), msgs.map { it.role })
        assertTrue(msgs[1].toolCalls.isNotEmpty())
        assertEquals("c1", msgs[2].toolCallId)
        assertEquals("get_weather", msgs[2].toolName)
        assertEquals("sunny", msgs[2].text)
        assertEquals("sunny", msgs[3].text)
        assertEquals(RunStatus.Idle, v.runStatus.value)
    }

    @Test
    fun `second llm request includes the tool message`() = runTest {
        val chat = store.create()
        val call = ToolCall(id = "c1", function = FunctionCall("get", "{}"))
        val llm = FakeLlm(
            listOf(ChatEvent.Done("", listOf(call), "tool_calls")),
            listOf(ChatEvent.Done("x", emptyList(), "stop")),
        )
        val exe = object : ToolExecutorPort {
            override suspend fun execute(call: ToolCall) =
                ToolResultData(call.id, call.function.name, "R", false)
        }
        val v = vm(chat.id, this, llm, exe)
        v.sendAndWait("hi")
        assertEquals(2, llm.requests.size)
        assertTrue(llm.requests[1].messages.any { it.role == "tool" && it.toolCallId == "c1" })
    }

    @Test
    fun `assistant reasoning is persisted but never echoed back to the provider`() = runTest {
        val chat = store.create()
        val call = ToolCall(id = "c1", function = FunctionCall("get", "{}"))
        val llm = FakeLlm(
            listOf(
                ChatEvent.Reasoning("let me "),
                ChatEvent.Reasoning("check"),
                ChatEvent.Done("", listOf(call), "tool_calls"),
            ),
            listOf(ChatEvent.Done("x", emptyList(), "stop")),
        )
        val exe = object : ToolExecutorPort {
            override suspend fun execute(call: ToolCall) =
                ToolResultData(call.id, call.function.name, "R", false)
        }
        val v = vm(chat.id, this, llm, exe)
        v.sendAndWait("hi")
        assertEquals(2, llm.requests.size)
        // Strict providers reject reasoning_content echoes: the wire request must not
        // carry any trace of the stored chain-of-thought.
        assertFalse(
            llm.requests[1].messages.any {
                it.role == "assistant" && it.toString().contains("let me check")
            },
        )
        val persisted = store.get(chat.id)!!.messages.first { it.role == "assistant" }
        assertEquals("let me check", persisted.reasoning)
    }

    @Test
    fun `three tool rounds then final (PLAN spec)`() = runTest {
        val chat = store.create()
        val calls = (1..3).map { ToolCall(id = "c$it", function = FunctionCall("fn$it", "{}")) }
        val llm = FakeLlm(
            listOf(ChatEvent.Done("", listOf(calls[0]), "tool_calls")),
            listOf(ChatEvent.Done("", listOf(calls[1]), "tool_calls")),
            listOf(ChatEvent.Done("", listOf(calls[2]), "tool_calls")),
            listOf(ChatEvent.Done("done", emptyList(), "stop")),
        )
        val exe = object : ToolExecutorPort {
            override suspend fun execute(call: ToolCall) =
                ToolResultData(call.id, call.function.name, "ok", false)
        }
        val v = vm(chat.id, this, llm, exe)
        v.sendAndWait("go")
        assertEquals(
            listOf(
                "user",
                "assistant",
                "tool",
                "assistant",
                "tool",
                "assistant",
                "tool",
                "assistant"
            ),
            store.get(chat.id)!!.messages.map { it.role })
        assertEquals(4, llm.requests.size)
    }

    @Test
    fun `runStatus walks connecting tool-use processing idle`() = runTest {
        val chat = store.create()
        val call = ToolCall(id = "c1", function = FunctionCall("log_meal", "{}"))
        val llm = FakeLlm(
            listOf(ChatEvent.Done("", listOf(call), "tool_calls")),
            listOf(ChatEvent.Token("ok"), ChatEvent.Done("ok", emptyList(), "stop")),
        )
        lateinit var vmRef: ChatViewModel
        val insideExec = mutableListOf<RunStatus>()
        val exe = object : ToolExecutorPort {
            override suspend fun execute(call: ToolCall): ToolResultData {
                insideExec += vmRef.runStatus.value
                return ToolResultData(call.id, call.function.name, "logged", false)
            }
        }
        val mgr = ChatRunManager(
            store = store,
            runtime = lazyOf(connectedHarness().runtime()),
            scope = backgroundScope,
            ioHop = IoHop.Direct,
            llmOverride = llm,
            toolsOverride = exe,
            toolServerNameOverride = { "nutrition" },
        )
        val v = chatVmOver(mgr, chat.id)
        vmRef = v
        v.sendAndWait("log it")

        val tu = insideExec.filterIsInstance<RunStatus.ToolUse>().singleOrNull()
        assertNotNull(tu)
        assertEquals("log_meal", tu!!.toolName)
        assertEquals("nutrition", tu.serverName)
        assertEquals(RunStatus.Idle, v.runStatus.value)
        assertFalse(v.isRunning.value)
    }

    @Test
    fun `NoOp executor returns isError tool result`() = runTest {
        val chat = store.create()
        val call = ToolCall(id = "c1", function = FunctionCall("get", "{}"))
        val llm = FakeLlm(
            listOf(ChatEvent.Done("", listOf(call), "tool_calls")),
            listOf(ChatEvent.Done("done", emptyList(), "stop")),
        )
        val v = vm(chat.id, this, llm, ToolExecutorPort.NoOp())
        v.sendAndWait("hi")
        val toolMsg = store.get(chat.id)!!.messages.first { it.role == "tool" }
        assertTrue(toolMsg.isError)
        assertTrue(toolMsg.text.contains("not connected"))
    }

    @Test
    fun `streamed tool arguments surface a named pending-tool status`() = runTest {
        val chat = store.create()
        val call = ToolCall(id = "c1", function = FunctionCall("log_meal", "{}"))
        val release = CompletableDeferred<Unit>()
        var round = 0
        val llm = object : LlmClient() {
            override fun streamChat(
                baseUrl: String,
                apiKey: String,
                req: ChatCompletionRequest,
                kind: ProviderKind?,
            ): Flow<ChatEvent> {
                round++
                return if (round == 1) {
                    flow {
                        emit(ChatEvent.ToolCallDelta("log_meal"))
                        emit(ChatEvent.ToolCallDelta(null))
                        release.await()
                        emit(ChatEvent.Done("", listOf(call), "tool_calls"))
                    }
                } else {
                    flowOf(ChatEvent.Token("ok"), ChatEvent.Done("ok", emptyList(), "stop"))
                }
            }
        }
        val exe = object : ToolExecutorPort {
            override suspend fun execute(call: ToolCall) =
                ToolResultData(call.id, call.function.name, "logged", false)
        }
        val h = connectedHarness()
        val mgr = ChatRunManager(
            store = store,
            runtime = lazyOf(h.runtime()),
            scope = backgroundScope,
            ioHop = IoHop.Direct,
            llmOverride = llm,
            toolsOverride = exe,
            toolServerNameOverride = { "nutrition" },
        )
        val v = chatVmOver(mgr, chat.id)
        v.send("log it")
        // The announced wire name rides the throttled pending status while the
        // arguments stream; the later deltas without a name keep it.
        val pending = v.runStatus.first { it is RunStatus.ToolPending } as RunStatus.ToolPending
        assertEquals("log_meal", pending.toolName)
        release.complete(Unit)
        v.sendJob?.join()
        assertEquals(RunStatus.Idle, v.runStatus.value)
    }
}
