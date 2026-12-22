package app.frank.capture

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class CachePurgeTest {

    private val now = 1_000_000_000_000L

    private fun freshDir(): File {
        val dir = File(
            ApplicationProvider.getApplicationContext<android.app.Application>().cacheDir,
            "purgetest_${System.nanoTime()}",
        )
        dir.deleteRecursively()
        dir.mkdirs()
        return dir
    }

    private fun file(dir: File, name: String, ageMs: Long): File =
        File(dir, name).apply {
            writeBytes(byteArrayOf(1))
            setLastModified(now - ageMs)
        }

    @Test
    fun `deletes file older than 24h`() {
        val dir = freshDir()
        val old = file(dir, "old.jpg", CachePurge.MAX_AGE_MS + 1)
        val deleted = CachePurge.purge(dir, now)
        assertEquals(1, deleted)
        assertFalse(old.exists())
    }

    @Test
    fun `keeps file newer than 24h`() {
        val dir = freshDir()
        val fresh = file(dir, "fresh.jpg", 60_000)
        val deleted = CachePurge.purge(dir, now)
        assertEquals(0, deleted)
        assertTrue(fresh.exists())
    }

    @Test
    fun `exactly at boundary is deleted`() {
        val dir = freshDir()
        file(dir, "edge.jpg", CachePurge.MAX_AGE_MS)
        assertEquals(1, CachePurge.purge(dir, now))
    }

    @Test
    fun `mixed ages delete only old, count matches`() {
        val dir = freshDir()
        file(dir, "a.jpg", CachePurge.MAX_AGE_MS * 2)
        file(dir, "b.jpg", CachePurge.MAX_AGE_MS + 5)
        file(dir, "c.jpg", 1_000)
        file(dir, "d.jpg", 24L * 60 * 60 * 1000 - 1)
        assertEquals(2, CachePurge.purge(dir, now))
        assertEquals(listOf("c.jpg", "d.jpg"), dir.listFiles()!!.map { it.name }.sorted())
    }

    @Test
    fun `nonexistent dir returns zero`() {
        val dir = File("/no/such/dir_${System.nanoTime()}")
        assertEquals(0, CachePurge.purge(dir, now))
    }

    @Test
    fun `empty dir returns zero`() {
        assertEquals(0, CachePurge.purge(freshDir(), now))
    }
}