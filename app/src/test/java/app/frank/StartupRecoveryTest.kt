package app.frank

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.backup.FakeVault
import app.frank.db.DatabaseFactory
import app.frank.connections.KeyVault
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** The startup gate's last resort: keep the files, clear the settings, come back in a
 *  new process. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class StartupRecoveryTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val defaultRestart = StartupRecovery.restartProcess
    private val defaultVaultFactory = KeyVault.factory

    @After
    fun restoreSeams() {
        StartupRecovery.restartProcess = defaultRestart
        KeyVault.factory = defaultVaultFactory
    }

    @Test
    fun `reset quarantines the database and clears the preferences`() {
        val dbFile = context.getDatabasePath(DatabaseFactory.DB_NAME)
        dbFile.parentFile?.mkdirs()
        dbFile.writeText("released bytes")
        File("${dbFile.path}-wal").writeText("wal")
        val storeDir = File(context.filesDir, StartupRecovery.DATASTORE_DIR).apply { mkdirs() }
        File(storeDir, "ui.preferences_pb").writeText("prefs")
        File(storeDir, "onboarding.preferences_pb").writeText("prefs")
        val chatPhotos = File(context.filesDir, "chats/abc/photos").apply { mkdirs() }
        File(chatPhotos, "p.jpg").writeText("jpeg")
        val progressPhotos = File(context.filesDir, "progress_photos").apply { mkdirs() }
        File(progressPhotos, "1-abc.jpg").writeText("jpeg")
        val vault = FakeVault().apply {
            put("provider-1", "key")
            put("backup-auto", "password")
        }
        KeyVault.factory = { vault }

        StartupRecovery.wipeLocalData(context)

        // Nothing is deleted outright: the database is preserved for diagnosis, so the
        // live path is clear and the next process creates a fresh one.
        assertFalse(dbFile.exists())
        assertFalse(File("${dbFile.path}-wal").exists())
        assertTrue(storeDir.listFiles().isNullOrEmpty())
        // Photos belong to the discarded data and are not repairable: they go.
        assertFalse(File(context.filesDir, "chats").exists())
        assertFalse(progressPhotos.exists())
        // The vault holds the provider keys and the auto-backup password; their rows
        // leave with the database, so an entry left behind would be unreachable.
        assertTrue(vault.values.isEmpty())
        val quarantined = File(context.filesDir, DatabaseFactory.QUARANTINE_DIR)
            .listFiles().orEmpty()
            .flatMap { it.listFiles().orEmpty().toList() }
            .filter { it.name == DatabaseFactory.DB_NAME }
        assertEquals(1, quarantined.size)
        assertEquals("released bytes", quarantined.single().readText())
    }

    @Test
    fun `a reset with no database leaves nothing behind`() {
        StartupRecovery.wipeLocalData(context)

        assertFalse(context.getDatabasePath(DatabaseFactory.DB_NAME).exists())
        assertFalse(File(context.filesDir, DatabaseFactory.QUARANTINE_DIR).exists())
    }

    @Test
    fun `restart goes through the process seam`() {
        var restarts = 0
        StartupRecovery.restartProcess = { restarts++ }

        StartupRecovery.restart(context)

        assertEquals(1, restarts)
    }
}
