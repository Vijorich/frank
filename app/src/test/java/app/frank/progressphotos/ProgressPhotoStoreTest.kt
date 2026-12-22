package app.frank.progressphotos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class ProgressPhotoStoreTest {

    private fun store(): ProgressPhotoStore =
        ProgressPhotoStore(createTempDirectory("photos").toFile())

    @Test
    fun `add writes a stamped file and list returns it newest first`() {
        val store = store()
        val old = store.add("jpeg-bytes".toByteArray(), nowEpochMs = 1_000)
        val new = store.add("jpeg-bytes-2".toByteArray(), nowEpochMs = 2_000)
        assertNotNull(old)
        assertNotNull(new)

        val list = store.list()
        assertEquals(2, list.size)
        assertEquals(new!!.id, list.first().id)
        assertEquals(2_000L, list.first().takenAtEpochMs)
        assertTrue(list.all { it.file.name.endsWith(".jpg") })
    }

    @Test
    fun `empty bytes add nothing`() {
        val store = store()
        assertNull(store.add(ByteArray(0)))
        assertTrue(store.list().isEmpty())
    }

    @Test
    fun `delete removes the file and refuses path tricks`() {
        val store = store()
        val photo = store.add("x".toByteArray(), nowEpochMs = 5)!!
        assertTrue(store.delete(photo.id))
        assertTrue(store.list().isEmpty())
        assertFalse(store.delete("../escape.jpg"))
        assertFalse(store.delete("nested/path.jpg"))
    }

    @Test
    fun `files without a parseable stamp are skipped by the listing`() {
        val dir = createTempDirectory("photos").toFile()
        val store = ProgressPhotoStore(dir)
        store.add("x".toByteArray(), nowEpochMs = 7)
        File(dir, "garbage.jpg").writeText("no stamp")
        assertEquals(1, store.list().size)
    }
}
