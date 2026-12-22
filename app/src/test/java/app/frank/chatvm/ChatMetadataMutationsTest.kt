package app.frank.chatvm

import app.frank.chat.ChatStore
import app.frank.db.TestDb
import app.frank.db.TestStores
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatMetadataMutationsTest {

    private lateinit var store: ChatStore

    @Before
    fun setUp() {
        val chatDir = Files.createTempDirectory("chatmeta").toFile()
        store = TestStores.chat(TestDb.forDir(chatDir), File(chatDir, "chats"))
    }

    private fun vm(chatId: String, scope: kotlinx.coroutines.CoroutineScope): ChatViewModel {
        val h = ChatVmDepsHarness(chatVmOkEngine())
        val runtime = h.runtime()
        return ChatViewModel(
            chatId = chatId,
            store = store,
            runManager = ChatRunManager(
                store = store,
                runtime = lazyOf(runtime),
                scope = scope,
                ioHop = IoHop.Direct,
                toolsOverride = ToolExecutorPort.NoOp(),
                toolDefsOverride = { emptyList() },
                toolServerNameOverride = { null },
            ),
            runtime = runtime,
        )
    }

    @Test
    fun `rename trims, persists, then calls back`() = runTest {
        val id = store.create().id
        val v = vm(id, this)
        var reported: String? = null
        v.rename("  Story Time  ") { reported = it }?.join()
        assertEquals("Story Time", store.session(id)?.title)
        assertEquals("Story Time", reported)
    }

    @Test
    fun `rename blank is a no-op`() = runTest {
        val id = store.create().id
        val v = vm(id, this)
        assertNull(v.rename("   "))
        assertEquals("New chat", store.session(id)?.title)
    }

    @Test
    fun `setPersona persists`() = runTest {
        val id = store.create().id
        val v = vm(id, this)
        v.setPersona("p42").join()
        assertEquals("p42", store.session(id)?.personaId)
    }
}
