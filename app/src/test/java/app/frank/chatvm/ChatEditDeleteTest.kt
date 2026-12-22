@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package app.frank.chatvm

import app.frank.chat.ChatStore
import app.frank.chat.StoredMessage
import app.frank.connections.ProviderKind
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.llm.ChatCompletionRequest
import app.frank.llm.ChatEvent
import app.frank.llm.LlmClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatEditDeleteTest {

    private lateinit var dir: File
    private lateinit var store: ChatStore

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("chatvmtest").toFile()
        store = TestStores.chat(TestDb.forDir(dir), File(dir, "chats"))
    }

    private suspend fun vm(chatId: String, scope: CoroutineScope, llm: LlmClient): ChatViewModel {
        val h = ChatVmDepsHarness(chatVmOkEngine())
        val connId = h.seedConnectedProvider("f", "gpt")
        h.awaitProvider(connId)
        h.selectCloud(connId, "gpt")
        return h.vm(
            store = store,
            chatId = chatId,
            scope = scope,
            llm = llm,
            tools = ToolExecutorPort.NoOp(),
        )
    }

    private suspend fun ChatViewModel.sendAndWait(text: String) {
        send(text)
        sendJob?.join()
    }

    private class HangingLlm : LlmClient() {
        val requests = mutableListOf<ChatCompletionRequest>()
        override fun streamChat(
            baseUrl: String,
            apiKey: String,
            req: ChatCompletionRequest,
            kind: ProviderKind?,
        ): Flow<ChatEvent> {
            requests += req
            return flow { awaitCancellation() }
        }
    }

    @Test
    fun `edit replaces text keeps createdAt and calls no llm`() = runTest {
        val chat = store.create()
        val llm = FakeLlm(listOf(ChatEvent.Done("ok", emptyList(), "stop")))
        val v = vm(chat.id, this, llm)
        v.sendAndWait("hi")
        val before = store.get(chat.id)!!.messages.first()

        v.editUserMessage(before.id, "  edited hi  ")
        v.sendJob?.join()

        val after = store.get(chat.id)!!.messages.first()
        assertEquals("edited hi", after.text)
        assertEquals(before.createdAt, after.createdAt)
        assertEquals(1, llm.requests.size)
        assertEquals("edited hi", v.messages.value.first().text)
        val assistant = store.get(chat.id)!!.messages[1]
        assertEquals("ok", assistant.text)
    }

    @Test
    fun `regenerate drops follow-ups and re-runs with edited history`() = runTest {
        val chat = store.create()
        val llm = FakeLlm(
            listOf(
                ChatEvent.Token("first reply"),
                ChatEvent.Done("first reply", emptyList(), "stop")
            ),
            listOf(
                ChatEvent.Token("second reply"),
                ChatEvent.Done("second reply", emptyList(), "stop")
            ),
        )
        val v = vm(chat.id, this, llm)
        v.sendAndWait("original question")
        val userId = store.get(chat.id)!!.messages.first().id
        assertEquals(2, store.get(chat.id)!!.messages.size)

        v.editUserMessage(userId, "edited question", regenerate = true)
        v.sendJob?.join()

        val msgs = store.get(chat.id)!!.messages
        assertEquals(listOf("user", "assistant"), msgs.map { it.role })
        assertEquals("edited question", msgs[0].text)
        assertEquals("second reply", msgs[1].text)
        assertEquals(msgs.map { it.id }, v.messages.value.map { it.id })

        assertEquals(2, llm.requests.size)
        val regen = llm.requests[1]
        assertEquals(2, regen.messages.size)
        val userApi = regen.messages.last { it.role == "user" }
        val parts = userApi.content as JsonArray
        val textPart = parts.first {
            (it as JsonObject)["type"].toString().trim('"') == "text"
        } as JsonObject
        assertEquals("\"edited question\"", textPart["text"].toString())
        assertTrue(regen.messages.none { it.role == "assistant" })
        assertFalse(v.isRunning.value)
        assertEquals(RunStatus.Idle, v.runStatus.value)
    }

    @Test
    fun `edit ignored while a run is active`() = runTest {
        val chat = store.create()
        val llm = HangingLlm()
        val v = vm(chat.id, backgroundScope, llm)
        v.send("hi")
        parkUntilRunning(v)
        val userId = store.get(chat.id)!!.messages.first().id

        v.editUserMessage(userId, "mutated")

        assertEquals("hi", store.get(chat.id)!!.messages.first().text)
        assertEquals("Wait for the current reply to finish", v.error.value)
        assertEquals(1, llm.requests.size)

        v.cancel()
        parkUntilIdle(v)
        assertFalse(v.isRunning.value)
    }

    @Test
    fun `delete ignored while a run is active`() = runTest {
        val chat = store.create()
        val llm = HangingLlm()
        val v = vm(chat.id, backgroundScope, llm)
        v.send("hi")
        parkUntilRunning(v)
        val userId = store.get(chat.id)!!.messages.first().id

        v.deleteUserMessage(userId)

        assertEquals(1, store.get(chat.id)!!.messages.size)
        assertEquals("Wait for the current reply to finish", v.error.value)

        v.cancel()
        parkUntilIdle(v)
    }

    private suspend fun TestScope.parkUntilRunning(v: ChatViewModel) {
        app.frank.awaitUntil("chat run starts", intervalMs = 10) {
            runCurrent()
            v.isRunning.value
        }
    }

    private suspend fun TestScope.parkUntilIdle(v: ChatViewModel) {
        app.frank.awaitUntil("chat run stops", intervalMs = 10) {
            runCurrent()
            !v.isRunning.value
        }
    }

    @Test
    fun `delete removes the user message and its reply`() = runTest {
        val chat = store.create()
        val llm = FakeLlm(listOf(ChatEvent.Done("ok", emptyList(), "stop")))
        val v = vm(chat.id, this, llm)
        v.sendAndWait("hi")
        val userId = store.get(chat.id)!!.messages.first().id

        v.deleteUserMessage(userId)

        val msgs = store.get(chat.id)!!.messages
        assertTrue(msgs.isEmpty())
        assertTrue(v.messages.value.isEmpty())
        assertEquals(1, llm.requests.size)
    }

    @Test
    fun `delete of a mid-conversation user message keeps later turns`() = runTest {
        val chat = store.create()
        val llm = FakeLlm(
            listOf(ChatEvent.Done("reply 1", emptyList(), "stop")),
            listOf(ChatEvent.Done("reply 2", emptyList(), "stop")),
        )
        val v = vm(chat.id, this, llm)
        v.sendAndWait("q1")
        v.sendAndWait("q2")
        val firstUserId = store.get(chat.id)!!.messages.first().id

        v.deleteUserMessage(firstUserId)

        val msgs = store.get(chat.id)!!.messages
        assertEquals(listOf("user", "assistant"), msgs.map { it.role })
        assertEquals("q2", msgs[0].text)
        assertEquals("reply 2", msgs[1].text)
    }

    @Test
    fun `delete of assistant or unknown id is a no-op`() = runTest {
        val chat = store.create()
        val llm = FakeLlm(listOf(ChatEvent.Done("ok", emptyList(), "stop")))
        val v = vm(chat.id, this, llm)
        v.sendAndWait("hi")
        val assistantId = store.get(chat.id)!!.messages[1].id

        v.deleteUserMessage(assistantId)
        v.deleteUserMessage("ghost")

        assertEquals(2, store.get(chat.id)!!.messages.size)
    }

    @Test
    fun `retryFailedAssistant regenerates from the failed turn`() = runTest {
        val chat = store.create()
        val llm = FakeLlm(
            listOf(ChatEvent.Token("reply 1"), ChatEvent.Done("reply 1", emptyList(), "stop")),
            listOf(ChatEvent.Token("reply 2"), ChatEvent.Done("reply 2", emptyList(), "stop")),
            listOf(ChatEvent.Token("reply 3"), ChatEvent.Done("reply 3", emptyList(), "stop")),
        )
        val v = vm(chat.id, this, llm)
        v.sendAndWait("q1")
        v.sendAndWait("q2")
        val msgsBefore = store.get(chat.id)!!.messages
        assertEquals(listOf("user", "assistant", "user", "assistant"), msgsBefore.map { it.role })

        val failedId = msgsBefore[1].id
        store.updateMessage(chat.id, failedId) { it.copy(isError = true) }
        val fresh = vm(chat.id, this, llm)
        runCurrent()
        val acted = fresh.retryFailedAssistant(failedId)
        fresh.sendJob?.join()

        assertTrue(acted)
        val msgs = store.get(chat.id)!!.messages
        assertEquals(listOf("user", "assistant"), msgs.map { it.role })
        assertEquals("q1", msgs[0].text)
        assertEquals("reply 3", msgs[1].text)
        assertEquals(3, llm.requests.size)
        val regen = llm.requests[2]
        assertEquals(1, regen.messages.count { it.role == "user" })
    }

    @Test
    fun `retryFailedAssistant regenerates a photo-only failed turn`() = runTest {
        val chat = store.create()
        // Photo-only message: blank text. The retry used to call editUserMessage with
        // blank text, which returned early while reporting success.
        store.appendMessage(
            chat.id,
            StoredMessage(role = "user", text = "", images = listOf("chat/photos/x-0.jpg"))
        )
        store.appendMessage(chat.id, StoredMessage(role = "assistant", text = "", isError = true))
        val llm = FakeLlm(listOf(ChatEvent.Done("reply", emptyList(), "stop")))
        val v = vm(chat.id, this, llm)
        runCurrent()
        val failedId = store.get(chat.id)!!.messages.last().id

        val acted = v.retryFailedAssistant(failedId)
        v.sendJob?.join()

        assertTrue(acted)
        val msgs = store.get(chat.id)!!.messages
        assertEquals(listOf("user", "assistant"), msgs.map { it.role })
        assertEquals("", msgs[0].text)
        assertEquals("reply", msgs[1].text)
        assertEquals(1, llm.requests.size)
    }

    @Test
    fun `retryFailedAssistant ignores healthy bubbles and mid-run state`() = runTest {
        val chat = store.create()
        val llm = HangingLlm()
        val v = vm(chat.id, backgroundScope, llm)
        v.send("hi")
        parkUntilRunning(v)
        val userId = store.get(chat.id)!!.messages.first().id

        assertFalse(v.retryFailedAssistant(userId))
        assertEquals(1, store.get(chat.id)!!.messages.size)

        v.cancel()
        parkUntilIdle(v)

        assertFalse(v.retryFailedAssistant(userId))
        assertFalse(v.retryFailedAssistant("ghost"))
    }

    @Test
    fun `retryLastTurn regenerates the failed turn in place`() = runTest {
        val chat = store.create()
        val llm = FakeLlm(
            listOf(ChatEvent.Done("reply 1", emptyList(), "stop")),
            listOf(ChatEvent.Done("reply 2", emptyList(), "stop")),
        )
        val v = vm(chat.id, this, llm)
        v.sendAndWait("q1")
        val failedId = store.get(chat.id)!!.messages[1].id
        store.updateMessage(chat.id, failedId) { it.copy(isError = true) }
        val fresh = vm(chat.id, this, llm)
        runCurrent()

        val acted = fresh.retryLastTurn()
        fresh.sendJob?.join()

        assertTrue(acted)
        val msgs = store.get(chat.id)!!.messages
        assertEquals(listOf("user", "assistant"), msgs.map { it.role })
        assertEquals("q1", msgs[0].text)
        assertEquals("reply 2", msgs[1].text)
    }

    @Test
    fun `retryLastTurn re-runs an orphaned user message without duplicating`() = runTest {
        val chat = store.create()
        store.appendMessage(chat.id, StoredMessage(role = "user", text = "q1"))
        val llm = FakeLlm(listOf(ChatEvent.Done("reply", emptyList(), "stop")))
        val v = vm(chat.id, this, llm)
        runCurrent()

        val acted = v.retryLastTurn()
        v.sendJob?.join()

        assertTrue(acted)
        val msgs = store.get(chat.id)!!.messages
        assertEquals(listOf("user", "assistant"), msgs.map { it.role })
        assertEquals("q1", msgs[0].text)
        assertEquals("reply", msgs[1].text)
    }

    @Test
    fun `retryLastTurn with a healthy reply returns false`() = runTest {
        val chat = store.create()
        val llm = FakeLlm(listOf(ChatEvent.Done("reply", emptyList(), "stop")))
        val v = vm(chat.id, this, llm)
        v.sendAndWait("q1")

        val acted = v.retryLastTurn()

        assertFalse(acted)
        assertEquals(listOf("user", "assistant"), store.get(chat.id)!!.messages.map { it.role })
    }

    @Test
    fun `edit blank or unknown or assistant id is a no-op`() = runTest {
        val chat = store.create()
        val llm = FakeLlm(listOf(ChatEvent.Done("ok", emptyList(), "stop")))
        val v = vm(chat.id, this, llm)
        v.sendAndWait("hi")
        val assistantId = store.get(chat.id)!!.messages[1].id

        v.editUserMessage(store.get(chat.id)!!.messages.first().id, "   ")
        v.editUserMessage(assistantId, "mutated")
        v.editUserMessage("ghost", "mutated")

        assertEquals("hi", store.get(chat.id)!!.messages.first().text)
        assertEquals("ok", store.get(chat.id)!!.messages[1].text)
    }

    @Test
    fun `busy is true while a turn hangs`() = runTest {
        val chat = store.create()
        store.appendMessage(chat.id, StoredMessage(role = "user", text = "q1"))
        val v = vm(chat.id, this, HangingLlm())
        runCurrent()
        assertFalse(v.busy)

        v.send("go")
        runCurrent()
        assertTrue(v.busy)

        v.cancel()
        runCurrent()
    }

    @Test
    fun `loaded flips true after the initial transcript load`() = runTest {
        val chat = store.create()
        store.appendMessage(chat.id, StoredMessage(role = "user", text = "q1"))
        val v = vm(chat.id, this, FakeLlm(listOf(ChatEvent.Done("ok", emptyList(), "stop"))))
        runCurrent()
        assertTrue(v.loaded.value)
    }
}
