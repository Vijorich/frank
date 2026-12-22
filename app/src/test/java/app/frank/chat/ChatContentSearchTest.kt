package app.frank.chat

import androidx.test.core.app.ApplicationProvider
import app.frank.db.TestDb
import app.frank.db.TestStores
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class ChatContentSearchTest {

    private var counter = 0

    private fun freshStore(): ChatStore {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        val dir = File(ctx.filesDir, "chatsearch_${counter++}_${System.nanoTime()}")
        dir.deleteRecursively()
        return TestStores.chat(
            TestDb.forDir(dir),
            File(dir, "chats"),
            strings = { resId, args -> ctx.getString(resId, *args) })
    }

    @Test
    fun `search finds a chat by message body and returns an excerpt`() {
        val store = freshStore()
        val hit = store.create()
        val other = store.create()
        store.appendMessage(
            hit.id,
            StoredMessage(role = "user", text = "Что есть при железодефиците вечером?")
        )
        store.appendMessage(
            other.id,
            StoredMessage(role = "user", text = "Обычный вопрос про белок")
        )

        val hits = store.searchContent("железодефицит")

        assertTrue(hits.containsKey(hit.id))
        assertFalse(hits.containsKey(other.id))
        assertTrue(hits.getValue(hit.id).contains("железодефиците"))
    }

    @Test
    fun `search is case-insensitive and blank query returns nothing`() {
        val store = freshStore()
        val s = store.create()
        store.appendMessage(
            s.id,
            StoredMessage(role = "assistant", text = "Курица с квашеной капустой")
        )

        assertTrue(store.searchContent("КВАШЕНОЙ").containsKey(s.id))
        assertTrue(store.searchContent("").isEmpty())
        assertTrue(store.searchContent("   ").isEmpty())
    }

    @Test
    fun `glob metacharacters in the query match literally`() {
        val store = freshStore()
        val s = store.create()
        store.appendMessage(
            s.id,
            StoredMessage(role = "user", text = "скидка 100% на *всё* и [скобки]")
        )

        assertTrue(store.searchContent("100%").containsKey(s.id))
        assertTrue(store.searchContent("*всё*").containsKey(s.id))
        assertTrue(store.searchContent("[скобки]").containsKey(s.id))
        assertFalse(store.searchContent("100% на ?всё").containsKey(s.id))
    }

    @Test
    fun `search only returns chats that still exist and first match excerpt`() {
        val store = freshStore()
        val a = store.create()
        val b = store.create()
        store.appendMessage(a.id, StoredMessage(role = "user", text = "первый рецепт борщ"))
        store.appendMessage(a.id, StoredMessage(role = "assistant", text = "борщ номер два"))
        store.appendMessage(b.id, StoredMessage(role = "user", text = "про борщ ничего"))

        val hits = store.searchContent("борщ")
        assertEquals(2, hits.size)
        assertTrue(hits.getValue(a.id).contains("первый рецепт"))
        store.delete(b.id)
        assertFalse(store.searchContent("борщ").containsKey(b.id))
    }

    @Test
    fun `filter unions title preview and content hits`() {
        val a = ChatSession(id = "a", updatedAt = 0L)
        val b = ChatSession(id = "b", updatedAt = 1L)
        val c = ChatSession(id = "c", updatedAt = 2L)

        val visible =
            filterSessions(listOf(a, b, c), "запеканка", mapOf("c" to "…запеканка из кабачка…"))

        assertEquals(listOf(c), visible)
    }
}
