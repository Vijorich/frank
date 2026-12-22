package app.frank.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhotoAttachmentTest {

    @Test
    fun `dataUrl null until encoded`() {
        val a = PhotoAttachment(uri = "content://x/1")
        assertNull(a.dataUrl)
    }

    @Test
    fun `barcode null until detected`() {
        val a = PhotoAttachment(uri = "file:///tmp/a.jpg")
        assertNull(a.barcode)
    }

    @Test
    fun `defaults are jpeg with zero dims`() {
        val a = PhotoAttachment(uri = "content://x/2")
        assertEquals("image/jpeg", a.mimeType)
        assertEquals(0, a.width)
        assertEquals(0, a.height)
        assertEquals(0L, a.sizeBytes)
    }
}
