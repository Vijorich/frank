package app.frank.db

import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteException
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.personas.Persona
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class DatabaseFactoryTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    private val defaultDriverProvider = DatabaseFactory.driverProvider

    @After
    fun restoreDriver() {
        DatabaseFactory.driverProvider = defaultDriverProvider
    }

    @Test
    fun `corrupt database file is quarantined and replaced by a working empty one`() {
        val corrupt = "this is definitely not sqlite"
        val file = File(context.cacheDir, "corrupt-${System.nanoTime()}.db")
        file.parentFile?.mkdirs()
        file.writeText(corrupt)

        // Robolectric's framework SQLite silently recreates a non-database file instead
        // of throwing, so the driver here reproduces the device behaviour: every open of
        // the corrupt path fails while the file still holds non-SQLite bytes (Room retries
        // connection opens), and the rebuild after quarantine opens a fresh file.
        val delegate = DatabaseFactory.defaultDriver()
        val targetPath = file.absolutePath
        val corruptionHits = AtomicInteger(0)
        DatabaseFactory.driverProvider = {
            object : SQLiteDriver {
                override fun open(fileName: String): SQLiteConnection {
                    val opened = File(fileName)
                    if (fileName == targetPath && opened.exists() && opened.length() > 0 &&
                        !looksLikeSqliteDatabase(opened)
                    ) {
                        corruptionHits.incrementAndGet()
                        throw SQLiteException("file is not a database")
                    }
                    return delegate.open(fileName)
                }
            }
        }

        val db = runBlocking { DatabaseFactory.open(context, file) }
        runBlocking {
            assertEquals(emptyList<Persona>(), db.personaDao().all())
            db.personaDao().upsertAll(listOf(Persona(id = "ok", name = "Recovered", systemPrompt = "p")))
            assertEquals(1, db.personaDao().all().size)
        }
        db.close()
        assertTrue(file.length() > 0)

        // The corrupt file was preserved (moved, not deleted) before the rebuild.
        val quarantined = File(context.filesDir, DatabaseFactory.QUARANTINE_DIR)
            .listFiles().orEmpty()
            .flatMap { dir -> dir.listFiles().orEmpty().toList() }
            .filter { it.name == file.name }
        assertEquals(1, quarantined.size)
        assertEquals(corrupt, quarantined.single().readText())
        // Every open of the corrupt bytes failed until the recovery path moved them.
        assertTrue(corruptionHits.get() > 0)
    }

    private fun looksLikeSqliteDatabase(file: File): Boolean =
        file.inputStream().use { input ->
            val header = ByteArray(16)
            input.read(header) == 16 && String(header, Charsets.ISO_8859_1) == "SQLite format 3\u0000"
        }

    @Test
    fun `quarantine keeps the db and every sidecar it finds`() {
        val dir = File(context.cacheDir, "quarantine-sidecars-${System.nanoTime()}").apply { mkdirs() }
        val file = File(dir, "frank.db").apply { writeText("corrupt") }
        File("${file.path}-wal").writeText("wal")
        File("${file.path}-journal").writeText("journal")

        val outcome = DatabaseFactory.quarantineDatabase(context, file)

        assertEquals(listOf("frank.db", "frank.db-journal", "frank.db-wal"), outcome.moved.sorted())
        assertTrue(outcome.failed.isEmpty())
        assertEquals("corrupt", File(outcome.dir, "frank.db").readText())
        assertEquals("journal", File(outcome.dir, "frank.db-journal").readText())
        // Moved, not copied: the originals are gone so a rebuild cannot see them.
        assertTrue(!file.exists())
        assertTrue(!File("${file.path}-wal").exists())
    }

    @Test
    fun `only corruption messages are treated as a corrupt database`() {
        assertTrue(DatabaseFactory.isCorruptionMessage("file is not a database"))
        assertTrue(DatabaseFactory.isCorruptionMessage("database disk image is malformed"))
        assertEquals(
            false,
            DatabaseFactory.isCorruptionMessage("no such table: meals"),
        )
        assertEquals(false, DatabaseFactory.isCorruptionMessage(null))
    }

    @Test
    fun `file database survives close and reopen via factory`() {
        val file = File(context.cacheDir, "reopen-${System.nanoTime()}.db")
        val first = runBlocking { DatabaseFactory.open(context, file) }
        runBlocking {
            first.personaDao().upsertAll(listOf(Persona(id = "keep", name = "Kept", systemPrompt = "p")))
        }
        first.close()

        val second = runBlocking { DatabaseFactory.open(context, file) }
        runBlocking {
            assertEquals(listOf("Kept"), second.personaDao().all().map { it.name })
            second.close()
        }
    }

    @Test
    fun `an up-to-date file is not snapshotted`() {
        val file = File(context.cacheDir, "no-snapshot-${System.nanoTime()}.db")
        runBlocking { DatabaseFactory.open(context, file) }.close()
        val before = File(context.filesDir, DatabaseFactory.SNAPSHOT_DIR)
            .listFiles().orEmpty().size

        DatabaseFactory.snapshotBeforeMigration(context, file)

        assertEquals(
            before,
            File(context.filesDir, DatabaseFactory.SNAPSHOT_DIR).listFiles().orEmpty().size,
        )
    }

    @Test
    fun `same-version schema mismatch is surfaced as a non-retryable open failure`() {
        val file = File(context.cacheDir, "identity-${System.nanoTime()}.db")
        runBlocking { DatabaseFactory.open(context, file) }.close()

        // Rewrite the identity hash: the file is valid SQLite and has the right
        // version, but was created by a different schema (a same-version reshape).
        val raw = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE)
        raw.execSQL("UPDATE room_master_table SET identity_hash = 'not-the-current-schema'")
        raw.close()

        var thrown: Throwable? = null
        runBlocking {
            try {
                DatabaseFactory.open(context, file)
            } catch (e: Throwable) {
                thrown = e
            }
        }
        assertTrue(
            "expected DatabaseSchemaMismatchException, got $thrown",
            thrown is DatabaseSchemaMismatchException,
        )
    }

    @Test
    fun `version bump without a migration is rethrown and leaves the file intact`() {
        val file = File(context.cacheDir, "mismatch-${System.nanoTime()}.db")
        val first = runBlocking { DatabaseFactory.open(context, file) }
        runBlocking {
            first.personaDao().upsertAll(listOf(Persona(id = "keep", name = "Kept", systemPrompt = "p")))
        }
        first.close()

        val bumped = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE)
        bumped.version = AppDatabase.VERSION + 1
        bumped.close()

        var thrown = false
        runBlocking {
            try {
                DatabaseFactory.open(context, file)
            } catch (e: IllegalStateException) {
                thrown = true
            }
        }
        assertTrue("expected IllegalStateException for a missing migration", thrown)

        // Nothing was wiped: after stepping the version back the data is still there.
        val reset = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE)
        reset.version = AppDatabase.VERSION
        reset.close()
        val reopened = runBlocking { DatabaseFactory.open(context, file) }
        runBlocking {
            assertEquals(listOf("Kept"), reopened.personaDao().all().map { it.name })
            reopened.close()
        }
    }
}
