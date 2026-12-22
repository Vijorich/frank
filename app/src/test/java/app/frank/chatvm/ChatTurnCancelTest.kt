@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package app.frank.chatvm

import app.frank.llm.ChatCompletionRequest
import app.frank.llm.ChatEvent
import app.frank.llm.FunctionCall
import app.frank.llm.LlmClient
import app.frank.connections.ProviderKind
import app.frank.llm.ToolCall
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatTurnCancelTest : ChatTurnHarness() {

    @Test
    fun `length finish offers continue and continueGeneration resumes`() = runTest {
        val chat = store.create()
        val llm = FakeLlm(
            listOf(ChatEvent.Token("partial"), ChatEvent.Done("partial", emptyList(), "length")),
            listOf(ChatEvent.Token(" rest"), ChatEvent.Done(" rest", emptyList(), "stop")),
        )
        val v = vm(chat.id, this, llm)
        v.sendAndWait("hi")
        assertTrue(v.canContinue.value)

        v.continueGeneration()
        v.sendJob?.join()

        assertEquals(2, llm.requests.size)
        assertFalse(v.canContinue.value)
        val msgs = store.get(chat.id)!!.messages
        assertEquals(listOf("user", "assistant", "assistant"), msgs.map { it.role })
        assertEquals("partial", msgs[1].text)
        assertEquals(" rest", msgs[2].text)
        // No duplicate user message: continuation reuses the existing context.
        assertEquals(1, msgs.count { it.role == "user" })
    }

    @Test
    fun `stop finish does not offer continue`() = runTest {
        val chat = store.create()
        val v = vm(chat.id, this, FakeLlm(listOf(ChatEvent.Done("all", emptyList(), "stop"))))
        v.sendAndWait("hi")
        assertFalse(v.canContinue.value)
    }

    @Test
    fun `cancel prevents second llm round`() = runTest {
        val chat = store.create()
        val call = ToolCall(id = "c1", function = FunctionCall("any", "{}"))
        val llm = FakeLlm(listOf(ChatEvent.Done("", listOf(call), "tool_calls")))
        val exe = object : ToolExecutorPort {
            override suspend fun execute(call: ToolCall) =
                ToolResultData(call.id, call.function.name, "ok", false)
        }
        val v = vm(chat.id, this, llm, exe)
        v.send("x")
        v.cancel()
        v.sendJob?.join()
        assertTrue(llm.requests.size <= 1)
    }

    @Test
    fun `stop mid-stream settles runStatus to idle`() = runTest {
        val chat = store.create()
        val started = CompletableDeferred<Unit>()
        val hanging = object : LlmClient() {
            override fun streamChat(
                baseUrl: String,
                apiKey: String,
                req: ChatCompletionRequest,
                kind: ProviderKind?,
            ): Flow<ChatEvent> = flow {
                emit(ChatEvent.Token("partial"))
                started.complete(Unit)
                awaitCancellation()
            }
        }
        val v = connectedHarness().vm(
            store = store,
            chatId = chat.id,
            scope = backgroundScope,
            llm = hanging,
            tools = ToolExecutorPort.NoOp()
        )
        v.send("hi")
        started.await()
        assertTrue(v.runStatus.value is RunStatus.Thinking)
        v.cancel()
        v.sendJob?.join()
        assertFalse(v.isRunning.value)
        assertEquals(RunStatus.Idle, v.runStatus.value)
    }
}
