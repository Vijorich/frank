package app.frank.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveWidgetIdsTest {

    private fun widgetMsg(id: String) = StoredMessage(
        id = id, role = "tool", toolName = "t", text = "ok", widgetUri = "ui://srv/$id",
    )

    private fun textMsg(id: String) = StoredMessage(id = id, role = "assistant", text = "hi")

    @Test
    fun `newest two widget messages render live`() {
        val msgs =
            listOf(widgetMsg("w1"), textMsg("a1"), widgetMsg("w2"), textMsg("a2"), widgetMsg("w3"))
        val live = liveWidgetIds(msgs, emptySet())
        assertEquals(setOf("w2", "w3"), live)
        assertFalse("w1" in live)
    }

    @Test
    fun `expanded set keeps older widget live`() {
        val msgs = listOf(widgetMsg("w1"), widgetMsg("w2"), widgetMsg("w3"))
        val live = liveWidgetIds(msgs, setOf("w1"))
        assertTrue("w1" in live)
        assertTrue("w2" in live)
        assertTrue("w3" in live)
    }

    @Test
    fun `fewer widgets than the cap all render`() {
        val msgs = listOf(textMsg("a1"), widgetMsg("w1"))
        val live = liveWidgetIds(msgs, emptySet(), cap = 2)
        assertEquals(setOf("w1"), live)
    }

    @Test
    fun `expansion survives new widget arrivals`() {
        val before = listOf(widgetMsg("w1"), widgetMsg("w2"))
        val after = before + widgetMsg("w3")
        val live = liveWidgetIds(after, setOf("w1"))
        assertEquals(setOf("w1", "w2", "w3"), live)
    }

    @Test
    fun `no widgets yields empty`() {
        assertTrue(liveWidgetIds(listOf(textMsg("a1"), textMsg("a2")), emptySet()).isEmpty())
    }
}
