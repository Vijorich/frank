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
class ChatStoreOrphanSweepTest {

    private fun freshStore(): ChatStore {
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        val dir = File(ctx.filesDir, "chatsweep_${System.nanoTime()}")
        dir.deleteRecursively()
        return TestStores.chat(
            TestDb.forDir(dir),
            File(dir, "chats"),
            strings = { resId, args -> ctx.getString(resId, *args) })
    }

    @Test
    fun `unreferenced photo past grace period is deleted, referenced photo kept`() {
        val store = freshStore()
        val s = store.create()
        val now = System.currentTimeMillis()
        val old = now - 48L * 60 * 60 * 1000

        store.appendMessage(s.id, StoredMessage(role = "user", text = "with photo"))
        val msg = store.get(s.id)!!.messages.last()
        val keptRel = store.writePhoto(s.id, msg.id, 0, byteArrayOf(1, 2, 3))
        val orphanRel = store.writePhoto(s.id, msg.id, 7, byteArrayOf(4, 5, 6))
        store.updateMessage(s.id, msg.id) { it.copy(images = listOf(keptRel)) }
        // Age both files past the grace window.
        File(store.photoFile(keptRel)!!.parent, File(keptRel).name).setLastModified(old)
        File(store.photoFile(orphanRel)!!.parent, File(orphanRel).name).setLastModified(old)

        val deleted = store.sweepOrphanPhotos(nowMs = now)

        assertEquals(1, deleted)
        assertTrue(store.photoFile(keptRel)!!.isFile)
        assertFalse(store.photoFile(orphanRel)!!.exists())
    }

    @Test
    fun `young unreferenced photo survives the grace window`() {
        val store = freshStore()
        val s = store.create()
        store.appendMessage(s.id, StoredMessage(role = "user", text = "hi"))
        val msg = store.get(s.id)!!.messages.last()
        val rel = store.writePhoto(s.id, msg.id, 0, byteArrayOf(1))

        val deleted = store.sweepOrphanPhotos(nowMs = System.currentTimeMillis())

        assertEquals(0, deleted)
        assertTrue(store.photoFile(rel)!!.isFile)
    }

    @Test
    fun `empty session photo dirs are removed`() {
        val store = freshStore()
        val s = store.create()
        store.appendMessage(s.id, StoredMessage(role = "user", text = "hi"))
        val msg = store.get(s.id)!!.messages.last()
        val rel = store.writePhoto(s.id, msg.id, 0, byteArrayOf(1))
        val photo = store.photoFile(rel)!!
        photo.setLastModified(System.currentTimeMillis() - 48L * 60 * 60 * 1000)
        val sessionDir = photo.parentFile!!.parentFile!!

        store.sweepOrphanPhotos(nowMs = System.currentTimeMillis())

        assertFalse(sessionDir.exists())
    }
}
