package app.frank.chatvm

import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import app.frank.chat.ChatStore
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.llm.ChatEvent
import app.frank.llm.FunctionCall
import app.frank.llm.ProviderErrorKind
import app.frank.llm.ToolCall
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
 * Turbine coverage for the chat VM's streaming emissions (see
 * ViewModel/MVI convention: the VM exposes narrow flows instead of a single
 * UiState, but the test setup is the documented one — Turbine plus
 * `Dispatchers.setMain` for viewModelScope).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatViewModelUiThrottleTest {

    private val main = UnconfinedTestDispatcher()

    private lateinit var dir: File
    private lateinit var store: ChatStore

    @Before
    fun setUp() {
        Dispatchers.setMain(main)
        dir = Files.createTempDirectory("uithrottle").toFile()
        store = TestStores.chat(TestDb.forDir(dir), File(dir, "chats"))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private suspend fun vm(
        chatId: String,
        scope: CoroutineScope,
        llm: FakeLlm,
        flushMs: Long,
        tools: ToolExecutorPort = ToolExecutorPort.NoOp(),
    ): ChatViewModel {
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
                tokenFlushIntervalMs = flushMs,
                ioHop = IoHop.Direct,
                llmOverride = llm,
                toolsOverride = tools,
            ),
            runtime = runtime,
        )
    }

    /** Consumes emissions until [pred] matches, returning everything consumed
     *  (inclusive). Bounded by Turbine's own timeout, so a run that never reaches the
     *  expected shape fails instead of hanging the fork. */
    private suspend fun <T> ReceiveTurbine<T>.drainUntil(pred: (T) -> Boolean): List<T> {
        val seen = mutableListOf<T>()
        while (true) {
            val item = awaitItem()
            seen += item
            if (pred(item)) return seen
        }
    }

    @Test
    fun `token burst coalesces ui emissions`() = runTest {
        val chat = store.create()
        val full = (1..20).joinToString("") { "t$it" }
        val tokens = (1..20).map { ChatEvent.Token("t$it") }
        val llm = FakeLlm(tokens + ChatEvent.Done("done", emptyList(), "stop"))
        val v = vm(chat.id, backgroundScope, llm, flushMs = 150L)

        v.messages.test {
            v.send("go")
            val seen = drainUntil { state -> state.lastOrNull()?.text == full }
            v.sendJob?.join()
            cancelAndIgnoreRemainingEvents()

            assertTrue("expected ≤6 emissions, got ${seen.size}", seen.size <= 6)
            assertEquals(full, seen.last().last().text)
        }
    }

    @Test
    fun `zero interval emits on every token`() = runTest {
        val chat = store.create()
        val full = (1..10).joinToString("") { "x$it" }
        val tokens = (1..10).map { ChatEvent.Token("x$it") }
        val llm = FakeLlm(tokens + ChatEvent.Done("done", emptyList(), "stop"))
        val v = vm(chat.id, backgroundScope, llm, flushMs = 0L)

        v.messages.test {
            v.send("go")
            val seen = drainUntil { state -> state.lastOrNull()?.text == full }
            v.sendJob?.join()
            cancelAndIgnoreRemainingEvents()

            assertEquals(12, seen.size)
            assertEquals(full, seen.last().last().text)
        }
    }

    @Test
    fun `final text emits before tool round result lands`() = runTest {
        val chat = store.create()
        val call = ToolCall(id = "c1", function = FunctionCall("get_weather", "{}"))
        val llm = FakeLlm(
            listOf(
                ChatEvent.Token("ab"),
                ChatEvent.Token("c"),
                ChatEvent.Done("", listOf(call), "tool_calls"),
            ),
            listOf(ChatEvent.Done("done", emptyList(), "stop")),
        )
        val exe = object : ToolExecutorPort {
            override suspend fun execute(call: ToolCall) =
                ToolResultData(call.id, call.function.name, "sunny", false)
        }
        val v = vm(chat.id, backgroundScope, llm, flushMs = 150L, tools = exe)

        v.messages.test {
            v.send("go")
            val seen = drainUntil { state -> state.any { it.toolCallId == "c1" } }
            v.sendJob?.join()
            cancelAndIgnoreRemainingEvents()

            val toolIdx = seen.lastIndex
            assertTrue("tool result emission missing", toolIdx > 0)
            assertEquals("abc", seen[toolIdx - 1].last { it.role == "assistant" }.text)
            assertTrue(seen[toolIdx - 1].last { it.role == "assistant" }.toolCalls.isNotEmpty())
        }
    }

    @Test
    fun `streaming message id brackets the in-flight assistant message`() = runTest {
        val chat = store.create()
        val llm = FakeLlm(
            listOf(
                ChatEvent.Token("Hello"),
                ChatEvent.Done("Hello", emptyList(), "stop"),
            )
        )
        val v = vm(chat.id, backgroundScope, llm, flushMs = 150L)

        v.streamingMessageId.test {
            assertNull(awaitItem())
            v.send("hi")
            val seen = drainUntil { id -> id == null }
            v.sendJob?.join()
            cancelAndIgnoreRemainingEvents()

            val assistantId = store.get(chat.id)!!.messages.last().id
            assertEquals("assistant", store.get(chat.id)!!.messages.last().role)
            assertTrue("streaming id never surfaced", seen.contains(assistantId))
            assertNull("streaming id must clear when the run settles", v.streamingMessageId.value)
            assertNull(seen.last())
        }
    }

    @Test
    fun `streaming id clears after a tool round too`() = runTest {
        val chat = store.create()
        val call = ToolCall(id = "c1", function = FunctionCall("get", "{}"))
        val llm = FakeLlm(
            listOf(ChatEvent.Token("x"), ChatEvent.Done("", listOf(call), "tool_calls")),
            listOf(ChatEvent.Done("done", emptyList(), "stop")),
        )
        val exe = object : ToolExecutorPort {
            override suspend fun execute(call: ToolCall) =
                ToolResultData(call.id, call.function.name, "ok", false)
        }
        val v = vm(chat.id, backgroundScope, llm, flushMs = 150L, tools = exe)

        v.streamingMessageId.test {
            assertNull(awaitItem())
            v.send("go")
            // One assistant message per round, each bracketed by its own id: the first
            // null closes round one's bracket, the second is the settled turn.
            val firstRound = drainUntil { id -> id == null }
            val settled = drainUntil { id -> id == null }
            v.sendJob?.join()
            cancelAndIgnoreRemainingEvents()

            val ids = (firstRound + settled).filterNotNull().distinct()
            assertEquals(2, ids.size)
            assertNull(v.streamingMessageId.value)
        }
    }

    @Test
    fun `error finalizes ui with isError text and clears streaming id`() = runTest {
        val chat = store.create()
        val llm = FakeLlm(
            listOf(
                ChatEvent.Token("partial"),
                ChatEvent.Error(ProviderErrorKind.SERVER, "conn died", 500),
            )
        )
        val v = vm(chat.id, backgroundScope, llm, flushMs = 150L)
        v.send("x")
        v.sendJob?.join()

        val last = v.messages.value.last()
        assertTrue(last.isError)
        assertEquals("partial", last.text)
        // The failure is classified and persisted with the message, not parked in a
        // transient slot.
        assertEquals("HTTP 500\nconn died", last.errorDetail)
        assertNull(v.streamingMessageId.value)
    }
}
