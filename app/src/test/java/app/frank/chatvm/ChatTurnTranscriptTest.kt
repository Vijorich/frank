@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package app.frank.chatvm

import app.frank.chat.usage
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.llm.ChatEvent
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatTurnTranscriptTest : ChatTurnHarness() {

    @Test
    fun `plain answer user then final assistant`() = runTest {
        val chat = store.create()
        val llm = FakeLlm(
            listOf(
                ChatEvent.Token("Hello"),
                ChatEvent.Token(" world"),
                ChatEvent.Done("Hello world", emptyList(), "stop"),
            )
        )
        val v = vm(chat.id, this, llm)
        v.sendAndWait("hi")
        val msgs = store.get(chat.id)!!.messages
        assertEquals(2, msgs.size)
        assertEquals("user", msgs[0].role)
        assertEquals("assistant", msgs[1].role)
        assertEquals("Hello world", msgs[1].text)
    }

    @Test
    fun `provider usage lands on the assistant message`() = runTest {
        val chat = store.create()
        val llm = FakeLlm(
            listOf(
                ChatEvent.Token("Hi"),
                ChatEvent.Usage(
                    inputTokens = 176,
                    cachedReadTokens = 1024,
                    cacheWriteTokens = 50,
                    outputTokens = 8
                ),
                ChatEvent.Done("Hi", emptyList(), "stop"),
            )
        )
        val v = vm(chat.id, this, llm)
        v.sendAndWait("hi")
        val assistant = store.get(chat.id)!!.messages.last { it.role == "assistant" }
        assertEquals(176, assistant.usage?.inputTokens)
        assertEquals(1024, assistant.usage?.cachedReadTokens)
        assertEquals(50, assistant.usage?.cacheWriteTokens)
        assertEquals(8, assistant.usage?.outputTokens)
    }

    @Test
    fun `re-entering chat restores assistant message from disk`() = runTest {
        val chat = store.create()
        val llm = FakeLlm(
            listOf(
                ChatEvent.Token("Hello"),
                ChatEvent.Token(" world"),
                ChatEvent.Done("Hello world", emptyList(), "stop"),
            )
        )
        val v1 = vm(chat.id, this, llm)
        v1.sendAndWait("hi")
        val v2 = vm(chat.id, this, llm)
        runCurrent()
        val msgs = v2.messages.value
        assertEquals(2, msgs.size)
        assertEquals("user", msgs[0].role)
        assertEquals("assistant", msgs[1].role)
        assertEquals("Hello world", msgs[1].text)
    }

    @Test
    fun `multi-turn chat keeps assistant messages after re-entry (prod throttle)`() = runTest {
        val prodDir = Files.createTempDirectory("chatvmprod").toFile()
        val prodStore = TestStores.chat(
            TestDb.forDir(prodDir),
            File(prodDir, "chats"),
            sessionSyncIntervalMs = 500L
        )
        val chat = prodStore.create()
        val llm = FakeLlm(
            listOf(ChatEvent.Token("First"), ChatEvent.Done("First", emptyList(), "stop")),
            listOf(ChatEvent.Token("Second"), ChatEvent.Done("Second", emptyList(), "stop")),
        )
        val h = ChatVmDepsHarness(chatVmOkEngine())
        val connId = h.seedConnectedProvider("f", "gpt")
        h.awaitProvider(connId)
        h.selectCloud(connId, "gpt")
        val v1 = h.vm(
            store = prodStore,
            chatId = chat.id,
            scope = this,
            llm = llm,
            tools = ToolExecutorPort.NoOp()
        )
        v1.sendAndWait("one")
        v1.sendAndWait("two")
        val disk = prodStore.get(chat.id)!!.messages
        assertEquals(listOf("user", "assistant", "user", "assistant"), disk.map { it.role })
        val manager = h.manager(prodStore, this, llm)
        val v2 = chatVmOver(manager, chat.id)
        runCurrent()
        assertEquals(
            listOf("user", "assistant", "user", "assistant"),
            v2.messages.value.map { it.role })
        assertEquals("First", v2.messages.value[1].text)
        assertEquals("Second", v2.messages.value[3].text)
    }

    @Test
    fun `isRunning false after turn completes`() = runTest {
        val chat = store.create()
        val v = vm(chat.id, this, FakeLlm(listOf(ChatEvent.Done("ok", emptyList(), "stop"))))
        v.sendAndWait("hi")
        assertFalse(v.isRunning.value)
    }

    @Test
    fun `reasoning-only reply is kept in the transcript`() = runTest {
        val chat = store.create()
        val llm = FakeLlm(
            listOf(
                ChatEvent.Reasoning("deep "),
                ChatEvent.Reasoning("thought"),
                ChatEvent.Done("", emptyList(), "stop", reasoning = "deep thought"),
            )
        )
        val v = vm(chat.id, this, llm)
        v.sendAndWait("hi")
        val msgs = store.get(chat.id)!!.messages
        assertEquals(listOf("user", "assistant"), msgs.map { it.role })
        assertFalse(msgs[1].isError)
        assertEquals("", msgs[1].text)
        assertEquals("deep thought", msgs[1].reasoning)
    }

    @Test
    fun `user images sent as parts to api`() = runTest {
        val chat = store.create()
        val llm = FakeLlm(listOf(ChatEvent.Done("ok", emptyList(), "stop")))
        val v = vm(chat.id, this, llm)
        v.sendAndWait("look", listOf("data:image/jpeg;base64,ABC=="))
        val userMsg = llm.requests.first().messages.last { it.role == "user" }
        val arr = userMsg.content as JsonArray
        val types = arr.map { (it as JsonObject)["type"].toString().trim('"') }
        assertTrue(types.contains("text"))
        assertTrue(types.contains("image_url"))
    }
}
