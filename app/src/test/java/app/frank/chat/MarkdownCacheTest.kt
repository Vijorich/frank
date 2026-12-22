package app.frank.chat

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MarkdownCacheTest {

    @Test
    fun `second call serves cache same instance`() {
        val a = parsedMarkdown("m1", "hello **world**")
        val b = parsedMarkdown("m1", "hello **world**")
        assertSame(a, b)
    }

    @Test
    fun `edit same id new text parses fresh`() {
        val a = parsedMarkdown("m2", "v1")
        val b = parsedMarkdown("m2", "v2")
        assertNotSame(a, b)
    }

    @Test
    fun `cached flag reflects cache`() {
        assertFalse(markdownCached("m3-cached", "x"))
        parsedMarkdown("m3-cached", "x")
        assertTrue(markdownCached("m3-cached", "x"))
    }

    @Test
    fun `cold messages excludes streaming cached and non assistant`() {
        parsedMarkdown("warm-1", "warm")
        val warm = StoredMessage(id = "warm-1", role = "assistant", text = "warm")
        val cold = StoredMessage(id = "cold-1", role = "assistant", text = "**cold**")
        val streaming = StoredMessage(id = "stream-1", role = "assistant", text = "tok")
        val user = StoredMessage(id = "u1", role = "user", text = "hi")
        val emptyText = StoredMessage(id = "e1", role = "assistant", text = "")

        val msgs = listOf(user, warm, cold, streaming, emptyText)

        assertEquals(
            listOf("cold-1"),
            coldAssistantMessages(msgs, streamingId = "stream-1").map { it.id })
    }

    @Test
    fun `cold messages ignores last text length change`() {
        parsedMarkdown("warm-1", "warm")
        val warm = StoredMessage(id = "warm-1", role = "assistant", text = "warm")
        val cold = StoredMessage(id = "cold-1", role = "assistant", text = "**cold**")
        val msgs = listOf(warm, cold)

        val before = coldAssistantMessages(msgs, null).map { it.id }
        val changed =
            msgs.map { if (it.id == "cold-1") it.copy(text = "**cold** extended text") else it }
        val after = coldAssistantMessages(changed, null).map { it.id }

        assertEquals(before, after)
        assertEquals(listOf("cold-1"), after)
    }

    @Test
    fun `cold messages overflow beyond cache stable under last text change`() {
        repeat(128) { parsedMarkdown("w$it", "hello **world** $it") }
        val msgs = (0 until 128).map {
            StoredMessage(
                id = "w$it",
                role = "assistant",
                text = "hello **world** $it"
            )
        } +
            StoredMessage(id = "last", role = "assistant", text = "short")

        val a = coldAssistantMessages(msgs, null).map { it.id }
        val changed =
            msgs.map { if (it.id == "last") it.copy(text = "a much longer final text") else it }
        val b = coldAssistantMessages(changed, null).map { it.id }

        assertEquals(a, b)
        assertEquals(listOf("last"), a)
    }
}
