package app.frank.chatvm

import app.frank.chat.ChatStore
import app.frank.chat.StoredMessage
import app.frank.chat.isUnstarted
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.personas.Persona
import app.frank.personas.PersonaRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.time.Duration.Companion.seconds

@RunWith(RobolectricTestRunner::class)
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ChatListViewModelTest {

    private lateinit var store: ChatStore
    private lateinit var vmScope: CoroutineScope

    @Before
    fun setUp() {
        val chatDir = Files.createTempDirectory("chatlistvm").toFile()
        store = TestStores.chat(TestDb.forDir(chatDir), File(chatDir, "chats"))
        vmScope = CoroutineScope(Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        vmScope.cancel()
    }

    private fun vm(
        onIo: IoHop = IoHop.Direct,
        personaRepo: PersonaRepository? = null,
        scope: CoroutineScope = vmScope,
    ) = ChatListViewModel(
        deps = ChatListDeps.preview(store),
        execScope = scope,
        onIo = onIo,
        personaRepo = personaRepo,
    )

    private fun personaRepo(): PersonaRepository =
        PersonaRepository(TestStores.personas(TestDb.inMemory()))

    private class FlakyIoHop : IoHop {
        var fail = false

        override suspend operator fun <T> invoke(block: () -> T): T {
            if (fail) throw IOException("injected")
            return block()
        }

        override suspend fun <T> invokeSuspend(block: suspend () -> T): T {
            if (fail) throw IOException("injected")
            return block()
        }
    }

    private suspend fun <T> watch(v: ChatListViewModel, block: suspend () -> T): T {
        v.state.first()
        return block()
    }

    private suspend fun until(pred: () -> Boolean) {
        var spins = 0
        while (!pred() && spins++ < 500) yield()
        assertTrue("condition not met after 500 yields", pred())
    }

    @Test
    fun `sessions mirror carries the store index`() = runTest {
        val started = store.create()
        store.appendMessage(started.id, StoredMessage(role = "user", text = "hi"))
        store.create()
        val v = vm()
        watch(v) {
            until { v.state.value.sessions.isNotEmpty() }
        }
        assertEquals(
            store.sessions.value.filterNot { it.isUnstarted }.map { it.id },
            v.state.value.sessions.map { it.id },
        )
    }

    @Test
    fun `an unstarted chat stays out of the list until its first message`() = runTest {
        val chat = store.create()
        val v = vm()
        watch(v) {
            until { v.state.value.sessions.none { it.id == chat.id } }
            store.appendMessage(chat.id, StoredMessage(role = "user", text = "First words"))
            until { v.state.value.sessions.any { it.id == chat.id } }
        }
    }

    @Test
    fun `createChat persists then hands back the new chat id`() = runTest {
        val v = vm()
        var handed: String? = null
        watch(v) {
            v.createChat { handed = it }
            until { handed != null }
        }
        assertNotNull(handed)
        withTimeout(2.seconds) { until { store.sessions.value.any { it.id == handed } } }
    }

    @Test
    fun `deleteChat removes the chat`() = runTest {
        val id = store.create().id
        store.appendMessage(id, StoredMessage(role = "user", text = "hi"))
        val v = vm()
        watch(v) {
            until { v.state.value.sessions.any { it.id == id } }
            v.deleteChat(id)
            until { v.state.value.sessions.none { it.id == id } }
        }
        assertTrue(store.sessions.value.none { it.id == id })
    }

    @Test
    fun `deleteChat emits ChatDeleted and undoDeleteChat restores the chat`() = runTest {
        val id = store.create().id
        store.rename(id, "Doomed")
        val v = vm()
        watch(v) {
            v.deleteChat(id)
            until { v.state.value.sessions.none { it.id == id } }
            assertEquals(
                ChatListEffect.ChatDeleted(id),
                withTimeout(2.seconds) { v.effects.first() })
            v.undoDeleteChat(id)
            until { v.state.value.sessions.any { it.id == id } }
        }
        assertEquals("Doomed", store.session(id)?.title)
    }

    @Test
    fun `onChatLeft deletes an empty chat`() = runTest {
        val id = store.create().id
        val v = vm()
        watch(v) {
            v.onChatLeft(id)
            until { v.state.value.sessions.none { it.id == id } }
        }
        assertTrue(store.sessions.value.none { it.id == id })
    }

    @Test
    fun `onChatLeft keeps a chat with messages`() = runTest {
        val id = store.create().id
        store.appendMessage(id, StoredMessage(role = "user", text = "hi"))
        val v = vm()
        watch(v) {
            v.onChatLeft(id)
            until { v.state.value.sessions.any { it.id == id } }
        }
        assertTrue(store.sessions.value.any { it.id == id })
    }

    @Test
    fun `createChat prunes empty chats before creating`() = runTest {
        val empty = store.create().id
        val full = store.create()
        store.appendMessage(full.id, StoredMessage(role = "user", text = "keep"))
        val v = vm()
        var handed: String? = null
        watch(v) {
            v.createChat { handed = it }
            until { handed != null }
        }
        assertNotNull(handed)
        assertTrue(store.sessions.value.none { it.id == empty })
        assertTrue(store.sessions.value.any { it.id == full.id })
        assertTrue(store.sessions.value.any { it.id == handed })
    }

    @Test
    fun `renameChat trims and persists`() = runTest {
        val id = store.create().id
        val v = vm()
        watch(v) {
            v.renameChat(id, "  Grocery run  ")
            until { v.state.value.sessions.firstOrNull { it.id == id }?.title == "Grocery run" }
        }
        assertEquals("Grocery run", store.session(id)?.title)
    }

    @Test
    fun `renameChat blank is a no-op before any io hop`() = runTest {
        val id = store.create().id
        val v = vm()
        v.renameChat(id, "   ")
        assertEquals("New chat", store.session(id)?.title)
    }

    @Test
    fun `unassigned chats follow selected persona and renames reactively`() = runTest {
        val repo = personaRepo()
        val default = repo.store.getDefault()
        val selected = Persona(name = "Selected", emoji = "S", systemPrompt = "selected")
        repo.store.upsert(selected)
        val unassigned = store.create()
        val assigned = store.create(default.id)
        val v = vm(personaRepo = repo)

        watch(v) {
            assertEquals(default.id, v.state.value.personaFor(unassigned)?.id)
            repo.select(selected.id)
            until { v.state.value.currentPersona?.id == selected.id }
            assertEquals(selected.id, v.state.value.personaFor(unassigned)?.id)
            assertEquals(default.id, v.state.value.personaFor(assigned)?.id)

            repo.store.upsert(selected.copy(name = "Renamed", emoji = "R"))
            until { v.state.value.personaFor(unassigned)?.name == "Renamed" }
            assertEquals("R", v.state.value.personaFor(unassigned)?.emoji)
            assertEquals(default.id, v.state.value.personaFor(assigned)?.id)
        }
    }

    @Test
    fun `one state snapshot carries sessions search hits and personas`() = runTest {
        val repo = personaRepo()
        val selected = Persona(name = "Selected", systemPrompt = "selected")
        repo.store.upsert(selected)
        repo.select(selected.id)
        val chat = store.create()
        store.appendMessage(chat.id, StoredMessage(role = "user", text = "Needle in body"))
        val v = vm(personaRepo = repo, scope = backgroundScope)
        val snapshots = mutableListOf<ChatListUiState>()
        val collector = launch { v.state.collect { snapshots += it } }
        runCurrent()

        v.onQueryChange("Needle")
        advanceTimeBy(300)
        runCurrent()

        val snapshot = v.state.value
        assertTrue(snapshot.sessions.any { it.id == chat.id })
        assertTrue(snapshot.contentHits[chat.id]?.contains("Needle") == true)
        assertEquals(selected.id, snapshot.personaFor(chat)?.id)
        assertSame(snapshot, snapshots.last())
        collector.cancel()
    }

    @Test
    fun `search failure exposes error and retry reloads hits`() = runTest {
        val chat = store.create()
        store.appendMessage(chat.id, StoredMessage(role = "user", text = "Needle in body"))
        val io = FlakyIoHop().apply { fail = true }
        val v = vm(onIo = io, scope = backgroundScope)
        val collector = launch { v.state.collect {} }
        runCurrent()

        v.onQueryChange("Needle")
        advanceTimeBy(300)
        runCurrent()
        assertEquals(ChatListError.Search, v.state.value.error)
        assertTrue(v.state.value.contentHits.isEmpty())

        io.fail = false
        v.retry(ChatListError.Search) {}
        advanceTimeBy(300)
        runCurrent()
        assertNull(v.state.value.error)
        assertTrue(v.state.value.contentHits[chat.id]?.contains("Needle") == true)
        collector.cancel()
    }

    @Test
    fun `create and delete failures do not emit success and retry completes them`() = runTest {
        val io = FlakyIoHop().apply { fail = true }
        val v = vm(onIo = io)
        var handed: String? = null

        watch(v) {
            v.createChat { handed = it }
            until { v.state.value.error == ChatListError.Create }
            assertNull(handed)

            io.fail = false
            v.retry(ChatListError.Create) { handed = it }
            until { handed != null && v.state.value.error == null }
            val id = requireNotNull(handed)
            val nextEffect = async { v.effects.first() }

            io.fail = true
            v.deleteChat(id)
            until { v.state.value.error == ChatListError.Delete(id) }
            assertTrue(nextEffect.isActive)
            assertTrue(store.sessions.value.any { it.id == id })

            io.fail = false
            v.retry(ChatListError.Delete(id)) {}
            assertEquals(
                ChatListEffect.ChatDeleted(id),
                withTimeout(2.seconds) { nextEffect.await() },
            )
            until { v.state.value.error == null }
        }
    }

    @Test
    fun `undo and rename failures retain their retry payloads`() = runTest {
        val id = store.create().id
        store.rename(id, "Original")
        val io = FlakyIoHop()
        val v = vm(onIo = io)

        watch(v) {
            v.deleteChat(id)
            until { v.state.value.sessions.none { it.id == id } }

            io.fail = true
            v.undoDeleteChat(id)
            until { v.state.value.error == ChatListError.UndoDelete(id) }
            assertNull(store.session(id))

            io.fail = false
            v.retry(ChatListError.UndoDelete(id)) {}
            until { v.state.value.sessions.any { it.id == id } }
            assertNull(v.state.value.error)

            io.fail = true
            v.renameChat(id, "Renamed")
            until { v.state.value.error == ChatListError.Rename(id, "Renamed") }
            assertEquals("Original", store.session(id)?.title)

            io.fail = false
            v.retry(ChatListError.Rename(id, "Renamed")) {}
            until { store.session(id)?.title == "Renamed" && v.state.value.error == null }
        }
    }
}
