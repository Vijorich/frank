package app.frank

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class AtomicFilesTest {

    private fun freshDir(): File = Files.createTempDirectory("atomicfiles").toFile()

    @Test
    fun `atomicMove replaces an existing target`() {
        val dir = freshDir()
        val target = File(dir, "data.json").apply { writeText("old") }
        val tmp = File(dir, "data.json.abc.tmp").apply { writeText("new") }
        atomicMove(tmp, target)
        assertEquals("new", target.readText())
        assertTrue(!tmp.exists())
    }

    @Test
    fun `atomicMove deletes tmp when both move and copy fallback fail`() {
        val dir = freshDir()
        val target = File(dir, "subdir").apply { mkdirs() }
        File(target, "occupied").writeText("x")
        val tmp = File(dir, "data.json.abc.tmp").apply { writeText("new") }
        assertThrows(Exception::class.java) { atomicMove(tmp, target) }
        assertTrue(!tmp.exists())
    }
}
