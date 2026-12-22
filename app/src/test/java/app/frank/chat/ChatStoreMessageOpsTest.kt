package app.frank.chat

import androidx.test.core.app.ApplicationProvider
import app.frank.db.TestDb
import app.frank.db.TestStores
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** Message-level store operations: removal and truncation share one fixture. */
@RunWith(RobolectricTestRunner::class)
class ChatStoreMessageOpsTest {

    private var counter = 0

    private fun freshStore(): Pair<ChatStore, File> {
        val dir = File(
            ApplicationProvider.getApplicationContext<android.app.Application>().filesDir,
            "msgops_${counter++}_${System.nanoTime()}",
        )
        dir.deleteRecursively()
        return TestStores.chat(TestDb.forDir(dir), File(dir, "chats")) to dir
    }

    @Test
    fun `remove deletes only the target message`() {
        val (store) = freshStore()
        val s = store.create()
        val a = StoredMessage(role = "user", text = "hi")
        val b = StoredMessage(role = "assistant", text = "")
        store.appendMessage(s.id, a)
        store.appendMessage(s.id, b)

        store.removeMessage(s.id, b.id)

        assertEquals(listOf(a.id), store.get(s.id)!!.messages.map { it.id })
    }

    @Test
    fun `remove unknown id is a no-op`() {
        val (store) = freshStore()
        val s = store.create()
        store.appendMessage(s.id, StoredMessage(role = "user", text = "hi"))

        store.removeMessage(s.id, "nope")

        assertEquals(1, store.get(s.id)!!.messages.size)
    }

    @Test
    fun `removing last message leaves empty chat`() {
        val (store) = freshStore()
        val s = store.create()
        val m = StoredMessage(role = "assistant", text = "")
        store.appendMessage(s.id, m)

        store.removeMessage(s.id, m.id)

        assertTrue(store.get(s.id)!!.messages.isEmpty())
        assertTrue(store.sessions.value.any { it.id == s.id })
    }

    @Test
    fun `truncate keeps messages through target inclusive`() {
        val (store) = freshStore()
        val s = store.create()
        val a = StoredMessage(role = "user", text = "one")
        val b = StoredMessage(role = "assistant", text = "two")
        val c = StoredMessage(role = "user", text = "three")
        val d = StoredMessage(role = "assistant", text = "four")
        listOf(a, b, c, d).forEach { store.appendMessage(s.id, it) }

        store.truncateAfter(s.id, b.id)

        assertEquals(listOf(a.id, b.id), store.get(s.id)!!.messages.map { it.id })
    }

    @Test
    fun `truncate unknown id is a no-op`() {
        val (store) = freshStore()
        val s = store.create()
        store.appendMessage(s.id, StoredMessage(role = "user", text = "one"))
        store.appendMessage(s.id, StoredMessage(role = "assistant", text = "two"))

        store.truncateAfter(s.id, "nope")

        assertEquals(2, store.get(s.id)!!.messages.size)
    }

    @Test
    fun `truncate when target already last skips the write`() {
        val (store) = freshStore()
        val s = store.create()
        val a = StoredMessage(role = "user", text = "one")
        val b = StoredMessage(role = "assistant", text = "two")
        store.appendMessage(s.id, a)
        store.appendMessage(s.id, b)
        val writesBefore = store.opWriteCount

        store.truncateAfter(s.id, b.id)

        assertEquals(writesBefore, store.opWriteCount)
        assertEquals(listOf(a.id, b.id), store.get(s.id)!!.messages.map { it.id })
    }

    @Test
    fun `truncate persists across reload and bumps updatedAt`() {
        val (store, dir) = freshStore()
        val s = store.create()
        val a = StoredMessage(role = "user", text = "one")
        val b = StoredMessage(role = "assistant", text = "two")
        val c = StoredMessage(role = "assistant", text = "three")
        listOf(a, b, c).forEach { store.appendMessage(s.id, it) }
        val updatedAtBefore = store.sessions.value.first { it.id == s.id }.updatedAt

        store.truncateAfter(s.id, a.id)

        assertEquals(listOf(a.id), store.get(s.id)!!.messages.map { it.id })
        assertEquals(
            listOf(a.id),
            TestStores.chat(TestDb.forDir(dir), File(dir, "chats"))
                .get(s.id)!!.messages.map { it.id })
        assertTrue(store.sessions.value.first { it.id == s.id }.updatedAt >= updatedAtBefore)
    }

    @Test
    fun `truncate patches the index without reload`() {
        val (store) = freshStore()
        val s = store.create()
        listOf("one", "two", "three").forEachIndexed { i, t ->
            store.appendMessage(
                s.id,
                StoredMessage(role = if (i % 2 == 0) "user" else "assistant", text = t)
            )
        }
        val reloadsAfterInit = store.opIndexReloadCount
        val keepId = store.get(s.id)!!.messages.first().id

        store.truncateAfter(s.id, keepId)

        assertEquals(reloadsAfterInit, store.opIndexReloadCount)
        assertTrue(store.sessions.value.any { it.id == s.id })
    }

    @Test
    fun `truncate on missing chat is a no-op`() {
        val (store) = freshStore()
        store.create()
        store.truncateAfter("ghost", "any")
        assertEquals(0, store.get("ghost")?.messages?.size ?: 0)
    }
}
