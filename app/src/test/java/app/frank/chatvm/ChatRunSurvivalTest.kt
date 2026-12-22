@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package app.frank.chatvm

import app.frank.chat.ChatStore
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.llm.ChatCompletionRequest
import app.frank.llm.ChatEvent
import app.frank.llm.LlmClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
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
class ChatRunSurvivalTest {

    private lateinit var dir: File
    private lateinit var store: ChatStore

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("chatrunsurv").toFile()
        store = TestStores.chat(TestDb.forDir(dir), File(dir, "chats"))
    }

    private class GatedLlm(private val gate: CompletableDeferred<Unit>) : LlmClient() {
        val requests = mutableListOf<ChatCompletionRequest>()

        override fun streamChat(
            baseUrl: String,
            apiKey: String,
            req: ChatCompletionRequest,
            kind: app.frank.connections.ProviderKind?,
        ): Flow<ChatEvent> = flow {
            requests += req
            emit(ChatEvent.Token("part"))
            gate.await()
            emit(ChatEvent.Token(" done"))
            emit(ChatEvent.Done("part done", emptyList(), "stop"))
        }
    }

    private suspend fun connectedHarness(): ChatVmDepsHarness {
        val h = ChatVmDepsHarness(chatVmOkEngine())
        val connId = h.seedConnectedProvider("f", "gpt")
        h.awaitProvider(connId)
        h.selectCloud(connId, "gpt")
        return h
    }

    private fun TestScope.awaitUntil(timeoutMs: Long = 5_000, cond: () -> Boolean) {
        app.frank.awaitUntil("chat run condition", timeoutMs, intervalMs = 10) {
            runCurrent()
            cond()
        }
    }

    @Test
    fun `turn survives view model recreation`() = runTest {
        val chat = store.create()
        val gate = CompletableDeferred<Unit>()
        val llm = GatedLlm(gate)
        val h = connectedHarness()
        val mgr = ChatRunManager(
            store, runtime = lazyOf(h.runtime()), scope = this, ioHop = IoHop.Direct,
            llmOverride = llm, toolsOverride = ToolExecutorPort.NoOp(),
        )

        val v1 = chatVmOver(mgr, chat.id)
        awaitUntil { v1.loaded.value }
        v1.send("hi")
        awaitUntil { v1.messages.value.any { it.role == "assistant" } }

        assertTrue("v1 busy", v1.busy)
        assertTrue("anyActive during run", mgr.anyActive.value)

        val v2 = chatVmOver(mgr, chat.id)
        awaitUntil { v2.loaded.value }
        assertTrue("v2 sees running", v2.isRunning.value)
        assertEquals(2, v2.messages.value.size)
        assertEquals("part", v2.messages.value.last().text)

        gate.complete(Unit)
        v2.sendJob?.join()

        assertFalse(mgr.anyActive.value)
        assertFalse(v2.isRunning.value)
        assertEquals(RunStatus.Idle, v2.runStatus.value)
        assertEquals(2, v2.messages.value.size)
        assertEquals("part done", v2.messages.value.last().text)
    }

    @Test
    fun `unexpected cancellation marks partial reply interrupted`() = runTest {
        val chat = store.create()
        val gate = CompletableDeferred<Unit>()
        val llm = GatedLlm(gate)
        val h = connectedHarness()
        val job = SupervisorJob()
        val mgrScope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + job)
        val mgr = ChatRunManager(
            store, runtime = lazyOf(h.runtime()), scope = mgrScope, ioHop = IoHop.Direct,
            llmOverride = llm, toolsOverride = ToolExecutorPort.NoOp(),
        )

        val v = chatVmOver(mgr, chat.id)
        awaitUntil { v.loaded.value }
        v.send("hi")
        awaitUntil { v.messages.value.lastOrNull()?.role == "assistant" }
        assertEquals("part", v.messages.value.last { it.role == "assistant" }.text)

        job.cancel()
        awaitUntil { !mgr.anyActive.value }

        val after = v.messages.value.last { it.role == "assistant" }
        assertEquals(true, after.interrupted)
        assertFalse(mgr.anyActive.value)
    }

    @Test
    fun `a settled turn is never markable as interrupted`() = runTest {
        val chat = store.create()
        val h = connectedHarness()
        val mgr = ChatRunManager(
            store, runtime = lazyOf(h.runtime()), scope = this, ioHop = IoHop.Direct,
            llmOverride = FakeLlm(
                listOf(
                    ChatEvent.Token("done"),
                    ChatEvent.Done("done", emptyList(), "stop")
                )
            ),
            toolsOverride = ToolExecutorPort.NoOp(),
        )
        val v = chatVmOver(mgr, chat.id)
        awaitUntil { v.loaded.value }
        v.send("hi")
        v.sendJob?.join()

        val assistant = v.messages.value.last { it.role == "assistant" }
        assertEquals("done", assistant.text)
        assertFalse(assistant.interrupted)

        // The gate closed when the reply completed: neither a stale stop tap nor a
        // leftover fallback id can flag the delivered message interrupted.
        mgr.session(chat.id).loop.markInterrupted()
        assertFalse(v.messages.value.last { it.role == "assistant" }.interrupted)
    }

    @Test
    fun `manual cancel through the manager keeps interrupted marking`() = runTest {
        val chat = store.create()
        val gate = CompletableDeferred<Unit>()
        val llm = GatedLlm(gate)
        val mgr = ChatRunManager(
            store,
            runtime = lazyOf(connectedHarness().runtime()),
            scope = this,
            ioHop = IoHop.Direct,
            llmOverride = llm,
            toolsOverride = ToolExecutorPort.NoOp(),
        )

        val v = chatVmOver(mgr, chat.id)
        awaitUntil { v.loaded.value }
        v.send("hi")
        awaitUntil { v.busy && v.messages.value.any { it.role == "assistant" } }
        assertTrue("v busy", v.busy)

        v.cancel()
        v.sendJob?.join()

        val assistant = v.messages.value.last { it.role == "assistant" }
        assertEquals(true, assistant.interrupted)
        assertFalse(mgr.anyActive.value)
    }
}
