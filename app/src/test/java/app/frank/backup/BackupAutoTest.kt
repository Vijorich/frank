package app.frank.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class BackupAutoTest {

    private fun stamp(hoursAgo: Long): String =
        "frank-backup-" + java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")
            .withZone(java.time.ZoneId.systemDefault())
            .format(Instant.now().minusSeconds(hoursAgo * 3600)) + ".fbk"

    @Test
    fun `retention keeps the newest maxCopies by the timestamp in the name`() {
        val names = listOf("readme.txt", stamp(1), stamp(50), stamp(100), stamp(200))
        val toDelete = pickBackupsToDelete(names, maxCopies = 3)
        assertEquals(1, toDelete.size)
        // The oldest archive (largest hours-ago) goes, the foreign file stays.
        assertEquals(names[4], toDelete.single())
    }

    @Test
    fun `retention never deletes below the cap or foreign files`() {
        val names = listOf("other-app.txt", "frank-backup-not-a-date.fbk")
        assertTrue(pickBackupsToDelete(names, maxCopies = 3).isEmpty())
        assertTrue(pickBackupsToDelete(listOf(stamp(1)), maxCopies = 3).isEmpty())
    }

    @Test
    fun `remind fires only in remind mode and when the last backup is stale`() {
        val now = System.currentTimeMillis()
        val weekAgo = Instant.ofEpochMilli(now).minusSeconds(8 * 24 * 3600).toString()
        val fresh = Instant.ofEpochMilli(now).minusSeconds(3600).toString()

        assertTrue(shouldRemindBackup(BackupAutoSettings.Mode.REMIND, weekAgo, now))
        assertFalse(shouldRemindBackup(BackupAutoSettings.Mode.REMIND, fresh, now))
        // Never backed up: remind.
        assertTrue(shouldRemindBackup(BackupAutoSettings.Mode.REMIND, "", now))
        assertFalse(shouldRemindBackup(BackupAutoSettings.Mode.OFF, weekAgo, now))
        assertFalse(shouldRemindBackup(BackupAutoSettings.Mode.AUTO, weekAgo, now))
    }

    @Test
    fun `auto backup reports missing setup instead of pretending it ran`() {
        assertEquals(
            AutoBackupFailure.FOLDER_MISSING,
            autoBackupSetupFailure("", "secret"),
        )
        assertEquals(
            AutoBackupFailure.PASSWORD_MISSING,
            autoBackupSetupFailure("content://tree/backups", null),
        )
        assertNull(autoBackupSetupFailure("content://tree/backups", "secret"))
    }

    @Test
    fun `a failed SAF copy removes the partial document and the staged file`() {
        val staged = java.io.File.createTempFile("saf-staged", ".bin").apply { writeText("x") }
        var docDeleted = false
        // A throwing deleteDocument is tolerated: the staged file still goes.
        cleanupFailedSafCopy(deleteDocument = { docDeleted = true; true }, staged = staged)
        assertTrue(docDeleted)
        assertFalse(staged.exists())

        val staged2 = java.io.File.createTempFile("saf-staged", ".bin").apply { writeText("x") }
        cleanupFailedSafCopy(deleteDocument = { error("SAF provider gone") }, staged = staged2)
        assertFalse(staged2.exists())
    }

    @Test
    fun `publish stages under a partial name, verifies the copy and renames it`() {
        val (staged, saf) = publishFixture("frank-backup-20261204-1010.fbk", "archive-bytes")

        publishStagedArchive(staged, staged.name, saf::create)

        // The copy was created as `.partial` and only the verified copy was published.
        assertEquals(listOf("frank-backup-20261204-1010.fbk.partial"), saf.createdNames)
        val published = saf.docs.single()
        assertEquals("frank-backup-20261204-1010.fbk", published.name)
        assertEquals("archive-bytes", published.file.readText())
        assertFalse(staged.exists())
    }

    @Test
    fun `a short SAF copy is never published and is renamed out of the backup name`() {
        val (staged, saf) = publishFixture("frank-backup-20261204-1011.fbk", "archive-bytes")
        // The provider accepts only half the bytes, and refuses to delete the result.
        saf.truncateWrites = true
        saf.deleteFails = true

        val thrown = runCatching {
            publishStagedArchive(staged, staged.name, saf::create)
        }.exceptionOrNull()

        assertTrue("expected an IOException, got $thrown", thrown is java.io.IOException)
        // It never carried the .fbk name, and the undeletable document was renamed.
        val doc = saf.docs.single()
        assertEquals("frank-backup-20261204-1011.fbk.incomplete", doc.name)
        assertFalse(staged.exists())
    }

    @Test
    fun `startup sweep deletes staged auto-backup archives but leaves foreign files`() {
        val cache = java.nio.file.Files.createTempDirectory("backup-sweep").toFile()
        val exports = java.io.File(cache, "exports").apply { mkdirs() }
        // A process death between the archive write and the SAF publish leaves this.
        val staged = java.io.File(exports, "frank-backup-20261204-1010.fbk").apply { writeText("x") }
        val tmp = java.io.File(exports, "frank-backup-20261204-1010.fbk.abc.tmp").apply { writeText("x") }
        val foreign = java.io.File(exports, "someone-elses.fbk").apply { writeText("x") }
        val importDir = java.io.File(cache, "frank-import-photos-1").apply { mkdirs() }

        sweepStaleBackupTemp(cache)

        assertFalse(staged.exists())
        assertFalse(tmp.exists())
        assertFalse(importDir.exists())
        assertTrue(foreign.exists())
    }

    private fun publishFixture(
        name: String,
        content: String,
    ): Pair<java.io.File, FakeSafTree> {
        val root = java.nio.file.Files.createTempDirectory("saf-publish").toFile()
        val cacheDir = java.io.File(root, "cache").apply { mkdirs() }
        val safDir = java.io.File(root, "saf").apply { mkdirs() }
        val staged = java.io.File(cacheDir, name).apply { writeText(content) }
        return staged to FakeSafTree(safDir)
    }
}

/** A minimal in-memory SAF folder: DocumentFile needs the Android SAF runtime. */
private class FakeSafTree(private val dir: java.io.File) {
    val docs = mutableListOf<FakeSafDoc>()
    val createdNames = mutableListOf<String>()
    var truncateWrites = false
    var deleteFails = false

    fun create(displayName: String): ArchiveSafTarget {
        createdNames += displayName
        return FakeSafDoc(java.io.File(dir, displayName), displayName, this).also { docs += it }
    }
}

private class FakeSafDoc(
    var file: java.io.File,
    var name: String,
    private val tree: FakeSafTree,
) : ArchiveSafTarget {
    override fun openOutput(): java.io.OutputStream = object : java.io.OutputStream() {
        private val buffer = java.io.ByteArrayOutputStream()
        override fun write(b: Int) = buffer.write(b)
        override fun write(b: ByteArray, off: Int, len: Int) = buffer.write(b, off, len)
        override fun close() {
            val bytes = buffer.toByteArray()
            file.writeBytes(bytes.copyOf(if (tree.truncateWrites) bytes.size / 2 else bytes.size))
        }
    }

    override fun openInput(): java.io.InputStream? =
        if (file.exists()) file.inputStream() else null

    override fun delete(): Boolean = if (tree.deleteFails) false else file.delete()

    override fun renameTo(displayName: String): Boolean {
        val destination = java.io.File(file.parentFile, displayName)
        if (!file.renameTo(destination)) return false
        file = destination
        name = displayName
        return true
    }
}
