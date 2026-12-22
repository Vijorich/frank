package app.frank.chatvm

import app.cash.turbine.test
import app.frank.chat.ChatStore
import app.frank.chat.StoredMessage
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.llm.ChatEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

/**
 * Regression coverage for the transcript revision signal (TurnPersist.mutate):
 * the transcript write, its revision bump and their pairing publish as ONE
 * atomic snapshot (TurnPersist.transcript), and the UiState combine consumes
 * that single flow for both fields — so anything keyed on the revision, the
 * context-usage recompute in ChatScreen, always reads the settled transcript.
 * This is the contract that replaced the old fixed settle delay, which guessed
 * how long a store write takes.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatTranscriptRevisionTest {

    private val main = UnconfinedTestDispatcher()

    private lateinit var dir: File
    private lateinit var store: ChatStore

    @Before
    fun setUp() {
        Dispatchers.setMain(main)
        dir = Files.createTempDirectory("transcriptrev").toFile()
        store = TestStores.chat(TestDb.forDir(dir), File(dir, "chats"))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private suspend fun vm(chatId: String, scope: CoroutineScope, llm: FakeLlm): ChatViewModel {
        val h = ChatVmDepsHarness(chatVmOkEngine())
        val connId = h.seedConnectedProvider("f", "gpt")
        h.awaitProvider(connId)
        h.selectCloud(connId, "gpt")
        val runtime = h.runtime()
        return ChatViewModel(
            chatId = chatId,
            store = store,
            runManager = ChatRunManager(
                store = store,
                runtime = lazyOf(runtime),
                scope = scope,
                ioHop = IoHop.Direct,
                llmOverride = llm,
            ),
            runtime = runtime,
        )
    }

    private fun doneRound(text: String) =
        listOf(ChatEvent.Token(text), ChatEvent.Done(text, emptyList(), "stop"))

    @Test
    fun `in-place edit bumps revision with the write`() = runTest {
        val chat = store.create()
        val v = vm(chat.id, backgroundScope, FakeLlm(doneRound("hi")))

        v.send("go")
        v.sendJob?.join()
        val user = v.messages.value.first { it.role == "user" }
        val revisionBefore = v.transcriptRevision.value

        // Same shape the old editGeneration bump covered (size unchanged), but
        // the signal now arrives from the write itself.
        v.editUserMessage(user.id, "edited")
        v.sendJob?.join()

        assertTrue(
            "revision must bump on an in-place edit",
            v.transcriptRevision.value > revisionBefore,
        )
        assertEquals("edited", v.messages.value.first { it.role == "user" }.text)
        assertEquals("edited", store.get(chat.id)!!.messages.first { it.role == "user" }.text)
    }

    @Test
    fun `settled uiState carries the bumped revision with the edited transcript`() = runTest {
        val chat = store.create()
        val v = vm(chat.id, backgroundScope, FakeLlm(doneRound("hi")))

        v.send("go")
        v.sendJob?.join()
        val user = v.messages.value.first { it.role == "user" }
        val revisionBefore = v.transcriptRevision.value

        v.editUserMessage(user.id, "edited")
        v.sendJob?.join()
        assertTrue(v.transcriptRevision.value > revisionBefore)

        // The ordering contract, as the screen observes it: the assembled
        // UiState takes messages and transcriptRevision from ONE atomic
        // snapshot flow (TurnPersist.transcript), so by the time it carries
        // the bumped revision the transcript it exposes has the write that
        // bumped it — no settle delay is involved anywhere. This pins the
        // settled contract; the never-stale-pairing guarantee itself is
        // structural (single-flow publication in TurnPersist.mutate).
        v.uiState.test {
            val s = awaitItem()
            assertTrue(s.transcriptRevision > revisionBefore)
            assertEquals("edited", s.messages.first { it.role == "user" }.text)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `reloading an unchanged transcript does not bump the revision`() = runTest {
        val chat = store.create()
        val h = ChatVmDepsHarness(chatVmOkEngine())
        val mgr = ChatRunManager(
            store = store,
            runtime = lazyOf(h.runtime()),
            scope = backgroundScope,
            ioHop = IoHop.Direct,
            llmOverride = FakeLlm(doneRound("hi")),
        )
        val session = mgr.session(chat.id)

        // An empty store load is a no-op transform: it must publish nothing,
        // or every cold VM init would restart the context-usage effect.
        session.loadTranscript()
        assertEquals(emptyList<StoredMessage>(), session.messages.value)
        assertEquals(0L, session.transcriptRevision.value)
    }

    @Test
    fun `settled turn leaves final text and a bumped revision in uiState`() = runTest {
        val chat = store.create()
        val v = vm(chat.id, backgroundScope, FakeLlm(doneRound("the answer")))

        val revisionBefore = v.transcriptRevision.value
        v.send("go")
        v.sendJob?.join()

        v.uiState.test {
            val s = awaitItem()
            assertTrue("settle must bump the revision", s.transcriptRevision > revisionBefore)
            assertEquals("the answer", s.messages.lastOrNull { it.role == "assistant" }?.text)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
