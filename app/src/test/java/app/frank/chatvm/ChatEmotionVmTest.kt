package app.frank.chatvm

import app.frank.chat.ChatStore
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.llm.ChatEvent
import app.frank.llm.LlmClient
import app.frank.llm.ProviderErrorKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
class ChatEmotionVmTest {

    private lateinit var dir: File
    private lateinit var store: ChatStore

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("r33bvm").toFile()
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

    private fun errorScript() =
        listOf(ChatEvent.Token("partial"), ChatEvent.Error(ProviderErrorKind.SERVER, "conn died", 500))

    @Test
    fun `error lands as headline and detail, not in the message body`() = runTest {
        val chat = store.create()
        val v = vm(chat.id, this, FakeLlm(errorScript()))
        v.sendAndWait("x")
        val assistant = v.messages.value.last()
        assertEquals("partial", assistant.text)
        assertTrue(assistant.isError)
        assertFalse(assistant.text.contains("⚠"))
        // The raw provider text never leaks into the bubble body: it is persisted
        // as the detail behind the localized headline.
        assertFalse(assistant.text.contains("conn died"))
        assertEquals("HTTP 500\nconn died", assistant.errorDetail)
        assertNotNull(assistant.errorHeadline)
    }

    @Test
    fun `a successful resend clears the sticky error state`() = runTest {
        val chat = store.create()
        val llm = FakeLlm(errorScript(), listOf(ChatEvent.Done("back up", emptyList(), "stop")))
        val v = vm(chat.id, this, llm)
        v.sendAndWait("first")
        assertTrue(v.messages.value.last().isError)
        v.sendAndWait("second")
        assertNull(v.error.value)
        assertEquals("back up", v.messages.value.last().text)
        assertFalse(v.messages.value.last().isError)
    }

    @Test
    fun `after failed run both running flags are false`() = runTest {
        val chat = store.create()
        val v = vm(chat.id, this, FakeLlm(errorScript()))
        v.sendAndWait("x")

        val status = v.runStatus.value
        assertTrue(status is RunStatus.Error)
        assertFalse(status.running)
        assertFalse(v.isRunning.value)
    }
}
