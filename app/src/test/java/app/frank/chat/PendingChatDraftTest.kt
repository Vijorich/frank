package app.frank.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingChatDraftTest {

    @Test
    fun `claim succeeds exactly once per offer`() {
        PendingChatDraft.offer("Estimate this")
        assertTrue(PendingChatDraft.claim())
        assertFalse(PendingChatDraft.claim())
    }

    @Test
    fun `consume returns text and photo together once, then clears`() {
        val photo = PendingChatPhoto(uri = "content://cache/photo_1.jpg", tempPath = "/cache/photo_1.jpg")
        PendingChatDraft.offer("Estimate this", photo)

        val consumed = PendingChatDraft.consume()
        assertEquals("Estimate this", consumed?.text)
        assertEquals(photo, consumed?.photo)

        assertNull(PendingChatDraft.consume())
    }

    @Test
    fun `consume clears only the payload, not the request counter`() {
        PendingChatDraft.offer("First")
        val first = PendingChatDraft.request.value
        PendingChatDraft.consume()
        // The counter never resets: consumers key on the change, not the value.
        assertTrue(PendingChatDraft.request.value >= first)
        PendingChatDraft.offer("Second")
        assertTrue(PendingChatDraft.request.value > first)
    }

    @Test
    fun `photo is optional`() {
        PendingChatDraft.offer("Plain draft")
        val consumed = PendingChatDraft.consume()
        assertEquals("Plain draft", consumed?.text)
        assertNull(consumed?.photo)
    }
}
