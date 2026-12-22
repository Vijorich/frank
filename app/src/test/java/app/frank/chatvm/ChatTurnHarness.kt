package app.frank.chatvm

import app.frank.chat.ChatStore
import app.frank.db.TestDb
import app.frank.db.TestStores
import kotlinx.coroutines.CoroutineScope
import org.junit.Before
import java.io.File
import java.nio.file.Files

/**
 * One turn-loop fixture: a real [ChatStore] over a temp directory, so persistence
 * assertions read the same file the app would, plus the connected-provider wiring
 * most turn tests need.
 */
abstract class ChatTurnHarness {

    protected lateinit var store: ChatStore

    @Before
    fun setUpStore() {
        val dir = Files.createTempDirectory("chatvmtest").toFile()
        store = TestStores.chat(TestDb.forDir(dir), File(dir, "chats"))
    }

    /** A VM over [store] with a seeded connected provider unless [registryOK] is false. */
    protected suspend fun vm(
        chatId: String,
        scope: CoroutineScope,
        llm: FakeLlm,
        tools: ToolExecutorPort = ToolExecutorPort.NoOp(),
        registryOK: Boolean = true,
    ): ChatViewModel {
        val h = ChatVmDepsHarness(chatVmOkEngine())
        if (registryOK) {
            val connId = h.seedConnectedProvider("f", "gpt")
            h.awaitProvider(connId)
            h.selectCloud(connId, "gpt")
        }
        return h.vm(store = store, chatId = chatId, scope = scope, llm = llm, tools = tools)
    }

    protected suspend fun ChatViewModel.sendAndWait(
        text: String,
        images: List<String> = emptyList()
    ) {
        send(text, images)
        sendJob?.join()
    }

    protected suspend fun connectedHarness(): ChatVmDepsHarness {
        val h = ChatVmDepsHarness(chatVmOkEngine())
        val connId = h.seedConnectedProvider("f", "gpt")
        h.awaitProvider(connId)
        h.selectCloud(connId, "gpt")
        return h
    }
}
