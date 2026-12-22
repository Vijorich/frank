@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package app.frank.chatvm

import androidx.test.core.app.ApplicationProvider
import app.frank.StringsResolver
import app.frank.chat.StoredMessage
import app.frank.connections.ConnectionStatus
import app.frank.connections.ProviderKind
import app.frank.llm.ChatCompletionRequest
import app.frank.llm.ChatEvent
import app.frank.llm.LlmClient
import app.frank.llm.ProviderErrorKind
import app.frank.models.ModelRef
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatTurnRecoveryTest : ChatTurnHarness() {

    @Test
    fun `failure outside the stream becomes an error bubble, not a crash`() = runTest {
        val chat = store.create()
        val statuses = mutableListOf<RunStatus>()
        val msgsFlow = MutableStateFlow(store.get(chat.id)!!.messages)
        val runner = TurnRunner(
            chatId = chat.id,
            store = store,
            llm = FakeLlm(listOf(ChatEvent.Done("never", emptyList(), "stop"))),
            tools = ToolExecutorPort.NoOp(),
            // Bare test harness: a fixed headline stands in for the localized
            // string; the raw failure must land in the copied detail, not here.
            strings = StringsResolver { _, _ -> "turn failed" },
            systemPrompt = { throw IllegalStateException("db down") },
            toolDefs = { emptyList() },
            toolServerName = { null },
            parseDispatcher = Dispatchers.Unconfined,
            observer = object : TurnObserver {
                override fun setCanContinue(value: Boolean) {}
                override fun setStatus(status: RunStatus) { statuses += status }
                override fun setRunning(value: Boolean) {}
                override fun setError(message: String?) {}
                override fun setStreamingMessageId(id: String?) {}
                override fun markTurnSettled() {}
                override fun messages(): List<StoredMessage> = msgsFlow.value
                override suspend fun appendMessage(msg: StoredMessage) {
                    store.appendMessage(chat.id, msg)
                    msgsFlow.update { it + msg }
                }
                override suspend fun updateMessage(
                    id: String,
                    patch: (StoredMessage) -> StoredMessage,
                ) {
                    store.updateMessage(chat.id, id, patch)
                    msgsFlow.update { list ->
                        list.map { if (it.id == id) patch(it) else it }
                    }
                }
                override suspend fun removeMessage(id: String) {
                    store.removeMessage(chat.id, id)
                    msgsFlow.update { list -> list.filterNot { it.id == id } }
                }
                override fun currentStatus(): RunStatus = statuses.lastOrNull() ?: RunStatus.Idle
            },
        )
        runner.runTurn(ReadyBackend("http://x", "k", "m", ProviderKind.OPENAI_COMPAT))
        assertTrue(statuses.any { it is RunStatus.Error && it.message == "turn failed" })
        val persisted = store.get(chat.id)!!.messages
        assertTrue(persisted.last().isError)
        assertEquals("assistant", persisted.last().role)
        assertEquals("turn failed", persisted.last().errorHeadline)
        assertEquals("db down", persisted.last().errorDetail)
    }

    @Test
    fun `deferred offline turn auto-starts when a provider connects`() = runTest {
        val chat = store.create()
        val h = ChatVmDepsHarness(chatVmOkEngine())
        val llm = FakeLlm(listOf(ChatEvent.Token("ok"), ChatEvent.Done("ok", emptyList(), "stop")))
        val v = h.vm(
            store = store,
            chatId = chat.id,
            scope = backgroundScope,
            llm = llm,
            tools = ToolExecutorPort.NoOp(),
        )
        v.send("hi")
        v.sendJob?.join()
        assertNotNull("expected a no-provider error", v.error.value)
        assertEquals(listOf("hi"), v.messages.value.map { it.text })

        val connId = h.seedConnectedProvider("p", "gpt")
        h.selectCloud(connId, "gpt")

        // The connectivity watcher fires on the test scheduler, but the provider
        // refresh inside backend resolution is real async work; poll both clocks.
        val deadline = System.currentTimeMillis() + 15_000
        var msgs = store.get(chat.id)!!.messages
        while (msgs.none { it.role == "assistant" } && System.currentTimeMillis() < deadline) {
            advanceUntilIdle()
            withContext(Dispatchers.Default) { delay(25) }
            msgs = store.get(chat.id)!!.messages
        }
        assertTrue("deferred turn never started: $msgs", msgs.any { it.role == "assistant" })
        assertEquals(listOf("user", "assistant"), msgs.map { it.role })
        assertEquals("ok", msgs[1].text)
        assertEquals(1, llm.requests.size)
        assertEquals(1, msgs.count { it.role == "user" })
    }

    @Test
    fun `error event commits isError and ends run`() = runTest {
        val chat = store.create()
        val llm = FakeLlm(
            listOf(ChatEvent.Token("partial"), ChatEvent.Error(ProviderErrorKind.SERVER, "conn died", 500))
        )
        val v = vm(chat.id, this, llm)
        v.sendAndWait("x")
        val msgs = store.get(chat.id)!!.messages
        assertEquals(2, msgs.size)
        assertTrue(msgs[1].isError)
        assertEquals("partial", msgs[1].text)
        // The raw provider text never lands in the bubble body: it lives in the
        // persisted detail behind the localized headline.
        assertFalse(msgs[1].text.contains("conn died"))
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertEquals(ctx.getString(app.frank.R.string.error_provider_server), msgs[1].errorHeadline)
        assertEquals("HTTP 500\nconn died", msgs[1].errorDetail)
        assertFalse(v.isRunning.value)
    }

    @Test
    fun `guard blocks send with no provider connected`() = runTest {
        val chat = store.create()
        // backgroundScope: a failed backend resolution parks a connectivity watcher
        // that outlives the turn itself.
        val v = vm(chat.id, backgroundScope, FakeLlm(), registryOK = false)
        v.send("hi")
        v.sendJob?.join()
        assertNotNull(v.error.value)
        assertEquals(listOf("hi"), store.get(chat.id)!!.messages.map { it.text })
    }

    @Test
    fun `error event sets runStatus Error`() = runTest {
        val chat = store.create()
        val llm = FakeLlm(
            listOf(ChatEvent.Token("partial"), ChatEvent.Error(ProviderErrorKind.SERVER, "conn died", 500))
        )
        val v = vm(chat.id, this, llm)
        v.sendAndWait("x")
        val st = v.runStatus.value
        assertTrue(st is RunStatus.Error)
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertEquals(ctx.getString(app.frank.R.string.error_provider_server), (st as RunStatus.Error).message)
    }

    @Test
    fun `a dead selected provider reports itself, not pick-a-model`() = runTest {
        // The validator inside the harness registry answers /models with a 500:
        // the ToolRound refresh of the selected provider must not resurrect it.
        val h = ChatVmDepsHarness(
            MockEngine { respond("server down", HttpStatusCode.InternalServerError) },
        )
        val selectedId = h.seedConnectedProvider("Selected", "gpt")
        h.seedConnectedProvider("Other", "m2")
        h.selectCloud(selectedId, "gpt")
        // Drop the selected provider's status: dead at resolve time, key still in
        // the vault — exactly the state after its server went away.
        h.registry.seedStatusForPreview(selectedId, ConnectionStatus.Disconnected)

        val llm = FakeLlm(listOf(ChatEvent.Done("never", emptyList(), "stop")))
        val chat = store.create()
        val manager = h.manager(store, backgroundScope, llm)
        val v = chatVmOver(manager, chat.id)
        v.send("hi")
        v.sendJob?.join()

        assertEquals(
            "Selected, your selected provider, is not reachable. Check it in AI connections",
            v.error.value,
        )
        // Connectivity semantics, NOT model-missing: the alive second provider must
        // not turn this diagnosis into "pick a model".
        assertFalse(manager.session(chat.id).tools.lastResolveWasModelMissing)
    }

    @Test
    fun `continue-on re-dispatches the failed turn on the other provider`() = runTest {
        val h = ChatVmDepsHarness(chatVmOkEngine())
        val deadId = h.seedConnectedProvider("Dead", "gpt1")
        val aliveId = h.seedConnectedProvider("Alive", "m2")
        h.selectCloud(deadId, "gpt1")

        var calls = 0
        val llm = object : LlmClient() {
            override fun streamChat(
                baseUrl: String,
                apiKey: String,
                req: ChatCompletionRequest,
                kind: ProviderKind?,
            ): Flow<ChatEvent> = flow {
                calls++
                if (calls == 1) {
                    emit(ChatEvent.Error(ProviderErrorKind.SERVER, "dead provider", 500))
                } else {
                    emit(ChatEvent.Token("recovered"))
                    emit(ChatEvent.Done("recovered", emptyList(), "stop"))
                }
            }
        }
        val chat = store.create()
        val mgr = ChatRunManager(
            store = store,
            runtime = lazyOf(h.runtime()),
            scope = backgroundScope,
            ioHop = IoHop.Direct,
            llmOverride = llm,
        )
        val v = chatVmOver(mgr, chat.id)
        v.send("hi")
        v.sendJob?.join()
        assertTrue(v.messages.value.last().isError)
        assertEquals(1, calls)

        // The explicit one-tap failover: no auto-retry ran (the failure was a stream
        // error, not a resolve failure), so only this tap may re-dispatch.
        assertTrue(v.continueOn(aliveId, "m2"))
        v.sendJob?.join()

        assertEquals(2, calls)
        val last = v.messages.value.last()
        assertEquals("recovered", last.text)
        assertFalse(last.isError)
        assertNull(v.error.value)
        // Sanity: the failover never touched the user's model selection.
        assertEquals(ModelRef.Cloud(deadId, "gpt1"), h.modelSelection.current.value)
    }
}
