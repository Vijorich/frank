package app.frank.chat

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.runtime.snapshots.SnapshotStateList
import app.frank.capture.PhotoAttachment
import app.frank.capture.awaitingEncode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The pending-attachment holder must survive activity recreation: the saved-state
 * bundle carries only URIs, and a restored row comes back as a pending encode while
 * the duplicate-URI and count guards keep working on the restored list.
 */
class PendingPhotosSaverTest {

    private fun save(photos: SnapshotStateList<PhotoAttachment>): Any? =
        with(PendingPhotosSaver) { SaverScope { true }.save(photos) }

    @Test
    fun `save keeps only uris and restore brings pending rows back`() {
        val photos = mutableStateListOf(
            PhotoAttachment(
                uri = "content://media/1",
                dataUrl = "data:image/jpeg;base64,AA",
                barcode = "4600682000000",
                pending = false,
            ),
            PhotoAttachment(uri = "content://media/2", pending = true),
        )

        val saved = save(photos)
        assertEquals(listOf("content://media/1", "content://media/2"), saved)

        val restored = PendingPhotosSaver.restore(saved!!)
        assertNotNull(restored)
        assertEquals(listOf("content://media/1", "content://media/2"), restored!!.map { it.uri })
        // Encoded payloads are re-derived: every restored row is a pending encode, so
        // awaitingEncode stays true (and the send guard keeps refusing) until it lands.
        assertTrue("restored rows must await re-encoding", restored.awaitingEncode)
        assertTrue(restored.all { it.dataUrl == null && it.pending })
    }

    @Test
    fun `restored list keeps duplicate detection working`() {
        val photos = mutableStateListOf(PhotoAttachment(uri = "content://media/1"))
        val restored = PendingPhotosSaver.restore(save(photos)!!)!!

        assertTrue(restored.any { it.uri == "content://media/1" })
        assertNull(restored.firstOrNull { it.uri == "content://media/9" })
    }
}
