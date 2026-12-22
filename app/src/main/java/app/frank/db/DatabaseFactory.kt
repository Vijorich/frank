package app.frank.db

import android.content.Context
import android.os.Build
import androidx.room3.Room
import androidx.room3.useWriterConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteException
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import timber.log.Timber
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The database file was created by a different schema at the same version
 * (Room's identity-hash mismatch). Retrying the open can never succeed: the
 * file has to be cleared/rebuilt. AppStartup uses this type to hide its Retry
 * action instead of offering a button that is guaranteed to fail again.
 */
class DatabaseSchemaMismatchException(message: String, cause: Throwable? = null) :
    IllegalStateException(message, cause)

/**
 * The corrupt database could not be replaced by a fresh one even after the original
 * was quarantined. Carries the quarantine location in its message so the startup gate
 * tells the user where the unreadable file went instead of only showing a driver error.
 */
class DatabaseRecoveryException(message: String, cause: Throwable? = null) :
    IllegalStateException(message, cause)

/** Where a corrupt database and its sidecars were moved before being recreated. */
internal class QuarantineOutcome(
    /** The quarantine directory, or null when it could not be created. */
    val dir: File?,
    /** File names moved into [dir]. */
    val moved: List<String>,
    /** File names that could not be moved (they stay where they were). */
    val failed: List<String>,
)

object DatabaseFactory {
    const val DB_NAME = "frank.db"

    /** Folder under `filesDir` where recovered databases are preserved. */
    internal const val QUARANTINE_DIR = "databases-quarantine"

    /** Folder under `filesDir` where pre-migration copies are preserved. */
    internal const val SNAPSHOT_DIR = "databases-snapshots"

    /** Pre-migration copies to keep; one upgrade needs one, the spare covers a retry. */
    private const val MAX_SNAPSHOTS = 2

    private const val IDENTITY_MISMATCH_PREFIX = "Room cannot verify the data integrity"

    /** Every file SQLite may have next to the database. */
    private val SIDECAR_SUFFIXES = listOf("-wal", "-shm", "-journal")

    /** Bundled SQLite on device (identical engine everywhere); the framework driver under
     *  Robolectric, where the bundled native library cannot load on the test JVM. */
    internal fun defaultDriver(): SQLiteDriver =
        if (Build.FINGERPRINT.contains("robolectric", ignoreCase = true)) AndroidSQLiteDriver()
        else BundledSQLiteDriver()

    /** Driver used by [build]/[open]. A test seam (same shape as
     *  [app.frank.di.AppStartup.deviceAbisProvider]) because Robolectric's framework
     *  SQLite silently recreates a non-database file instead of throwing, so the
     *  corruption-recovery path cannot be reached with [defaultDriver] there.
     *  Production never replaces it. */
    internal var driverProvider: () -> SQLiteDriver = ::defaultDriver

    /** Builds the database without opening it; tests and [open] both start here. */
    fun build(context: Context, file: File? = null): AppDatabase {
        val target = file ?: context.getDatabasePath(DB_NAME)
        return Room.databaseBuilder<AppDatabase>(context, target.absolutePath)
            .setDriver(driverProvider())
            .addMigrations(*AppDatabase.MIGRATIONS)
            .build()
    }

    /**
     * Builds and force-opens the database so a corrupt file is caught up front:
     * a [SQLiteException] quarantines the file (plus sidecars) under
     * `files/databases-quarantine/<timestamp>/` and rebuilds empty, anything else
     * (e.g. a version bump without a registered migration) is rethrown so user
     * data is never silently wiped. Before building, a pending upgrade gets a
     * best-effort copy under `files/databases-snapshots/` (see
     * [snapshotBeforeMigration]); the copy never blocks or fails the open. A
     * same-version identity-hash mismatch is
     * rethrown as [DatabaseSchemaMismatchException] so the startup error can hide
     * a Retry that is guaranteed to fail; if the rebuild after quarantining fails,
     * [DatabaseRecoveryException] carries the quarantine path to the startup gate.
     */
    suspend fun open(context: Context, file: File? = null): AppDatabase {
        val target = file ?: context.getDatabasePath(DB_NAME)
        // A pending upgrade gets a copy first: a migration that damages data must not
        // leave the only copy of it on the path the migration just rewrote.
        snapshotBeforeMigration(context, target)
        val db = build(context, target)
        val failure = runCatching { db.useWriterConnection { } }.exceptionOrNull()
        when (failure) {
            null -> return db
            is SQLiteException -> {
                // Only a corrupt file is recreated. A SQLiteException from a broken
                // migration or another schema bug must surface as a startup error, not
                // silently wipe the user's data.
                if (!isCorruptionMessage(failure.message)) {
                    bestEffort { db.close() }
                    throw failure
                }
                Timber.e(failure, "DatabaseFactory: %s unreadable, recreating empty", target.name)
            }

            else -> {
                bestEffort { db.close() }
                // The schema identity hash changed at the same version: retrying
                // cannot help, so mark it non-retryable instead of parking the user
                // on a dead Retry.
                val message = failure.message.orEmpty()
                if (failure is IllegalStateException &&
                    message.startsWith(IDENTITY_MISMATCH_PREFIX)
                ) {
                    throw DatabaseSchemaMismatchException(message, failure)
                }
                throw failure
            }
        }
        bestEffort { db.close() }
        // Room's AUTOMATIC journal mode falls back to a rollback journal on low-RAM
        // devices: a hot *-journal left behind would be replayed into the freshly
        // created file and resurrect the corruption, so every sidecar goes with the db.
        // The files are MOVED into a quarantine folder, not unlinked: a corrupt database
        // is evidence (and the user's only remaining copy of their data), so recovery
        // must leave it on disk for diagnosis instead of making it vanish.
        val quarantine = quarantineDatabase(context, target)
        if (quarantine.moved.isNotEmpty()) {
            Timber.e(
                "DatabaseFactory: corrupt %s moved to %s; recreating empty",
                target.name,
                quarantine.dir?.path,
            )
        }
        if (quarantine.failed.isNotEmpty()) {
            // Best effort continues: the rebuild below either succeeds (the stuck file
            // was stale) or fails and surfaces below — the app cannot repair an
            // unwritable database directory.
            Timber.w(
                "DatabaseFactory: could not quarantine %s",
                quarantine.failed.joinToString(),
            )
        }
        val rebuilt = try {
            build(context, target).also { it.useWriterConnection { } }
        } catch (e: Exception) {
            throw DatabaseRecoveryException(recoveryFailureMessage(quarantine), e)
        }
        return rebuilt
    }

    /**
     * Moves [target] and every SQLite sidecar into
     * `filesDir/databases-quarantine/<timestamp>/` so the original survives. Used both
     * for a corrupt file that is about to be recreated and for a user-initiated reset
     * (the app never deletes a database it could instead preserve). Best effort per
     * file: a file that cannot be moved stays where it was, and the caller's rebuild
     * then surfaces the failure. Returns what actually moved.
     */
    internal fun quarantineDatabase(context: Context, target: File): QuarantineOutcome {
        val files = (listOf(target) + SIDECAR_SUFFIXES.map { File(target.path + it) })
            .filter { it.exists() }
        if (files.isEmpty()) return QuarantineOutcome(dir = null, moved = emptyList(), failed = emptyList())
        val root = File(context.filesDir, QUARANTINE_DIR)
        val dir = freshQuarantineDir(root)
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) {
            Timber.e("DatabaseFactory: could not create quarantine dir %s", dir.path)
            return QuarantineOutcome(
                dir = null,
                moved = emptyList(),
                failed = files.map { it.name },
            )
        }
        val moved = mutableListOf<String>()
        val failed = mutableListOf<String>()
        for (source in files) {
            if (moveIntoQuarantine(source, dir)) moved += source.name else failed += source.name
        }
        return QuarantineOutcome(dir, moved, failed)
    }

    /** A timestamped folder that does not collide if two recoveries land in one second. */
    private fun freshQuarantineDir(root: File): File {
        val stamp = timestamp()
        var dir = File(root, stamp)
        var attempt = 1
        while (dir.exists()) {
            dir = File(root, "$stamp-$attempt")
            attempt++
        }
        return dir
    }

    private fun timestamp(): String =
        SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())

    /**
     * Copies the database and its sidecars into
     * `filesDir/databases-snapshots/v<user_version>-<timestamp>/` when [target] is
     * about to be upgraded, so a migration that damages data still leaves a readable
     * copy behind. Best effort throughout: an unreadable file (corruption owns that
     * case), a failed read or a failed copy only skips the snapshot and never blocks
     * the open. Nothing is removed from the live path, so the migration still runs on
     * the original file.
     */
    internal fun snapshotBeforeMigration(context: Context, target: File) {
        if (!target.exists()) return
        // 0 is a file Room treats as brand new; >= VERSION means no upgrade is coming.
        // A 0-byte main file with a populated -wal is a real state, so the size is not
        // part of this guard: the version read below sees the WAL.
        val version = readUserVersion(target) ?: return
        if (version <= 0 || version >= AppDatabase.VERSION) return
        val sources = (listOf(target) + SIDECAR_SUFFIXES.map { File(target.path + it) })
            .filter { it.exists() }
        // The copy lands on the same partition as the database and the migration still
        // needs room afterwards; skip rather than push a nearly-full device into
        // SQLITE_FULL during the upgrade. Every file the loop copies counts, not just
        // the main one: a WAL can be larger than the database it belongs to.
        val copyBytes = sources.sumOf { it.length() }
        val free = target.parentFile?.usableSpace ?: Long.MAX_VALUE
        if (free < copyBytes * 2) {
            Timber.w(
                "DatabaseFactory: skipping the pre-migration snapshot of %s (%d bytes free)",
                target.name,
                free,
            )
            return
        }
        val root = File(context.filesDir, SNAPSHOT_DIR)
        val dir = File(root, "v$version-${timestamp()}")
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) {
            Timber.w("DatabaseFactory: could not create snapshot dir %s", dir.path)
            return
        }
        var copied = false
        for (source in sources) {
            runCatching { source.copyTo(File(dir, source.name), overwrite = true) }
                .onSuccess { if (source == target) copied = true }
                .onFailure { Timber.w(it, "DatabaseFactory: could not snapshot %s", source.name) }
        }
        // A partial snapshot must not evict a good older one.
        if (copied) pruneSnapshots(root)
    }

    /** The file's `PRAGMA user_version`, or null when it cannot be read as SQLite. */
    private fun readUserVersion(target: File): Int? = try {
        val connection = driverProvider().open(target.path)
        try {
            connection.prepare("PRAGMA user_version").use { statement ->
                if (statement.step()) statement.getLong(0).toInt() else 0
            }
        } finally {
            connection.close()
        }
    } catch (e: Exception) {
        // Not our decision to make: open() owns corruption and every other failure.
        Timber.w(e, "DatabaseFactory: could not read the version of %s", target.name)
        null
    }

    private fun pruneSnapshots(root: File) {
        // Newest by write time, not by name: "v10-…" sorts before "v2-…" as a string.
        val dirs = root.listFiles()
            ?.filter { it.isDirectory }
            ?.sortedWith(compareBy<File> { it.lastModified() }.thenBy { it.name })
            ?: return
        dirs.dropLast(MAX_SNAPSHOTS).forEach { dir ->
            runCatching { dir.deleteRecursively() }
                .onFailure { Timber.w(it, "DatabaseFactory: could not prune snapshot %s", dir.path) }
        }
    }

    /** Runs [block], discarding any failure deliberately — the attempt is the point.
     *  An explicit helper (not a bare `runCatching`) so the discarded result is the
     *  point rather than a compile warning. */
    private inline fun bestEffort(block: () -> Unit) {
        try {
            block()
        } catch (_: Throwable) {
            // Intentionally ignored: see the KDoc.
        }
    }

    private fun moveIntoQuarantine(source: File, dir: File): Boolean {
        // SQLite may remove a sidecar (typically -shm) as the closed database releases
        // it; a file that is already gone needs no quarantine and is not a failure.
        if (!source.exists()) return true
        val destination = File(dir, source.name)
        if (source.renameTo(destination)) return true
        // Rename can fail across volumes (or on a provider-backed path); copy then drop
        // the original so the rebuild does not see a stale corrupt file.
        return try {
            source.copyTo(destination, overwrite = true)
            if (!source.delete()) {
                // The quarantine copy stays for diagnosis, but the original still
                // sits on the live path — report NOT moved so the recovery message
                // matches reality instead of claiming a clean move.
                Timber.w(
                    "DatabaseFactory: quarantined a copy of %s but could not remove the original",
                    source.name,
                )
                false
            } else {
                true
            }
        } catch (e: Exception) {
            if (!source.exists()) return true
            Timber.w(e, "DatabaseFactory: could not quarantine %s", source.name)
            false
        }
    }

    /** The startup-gate message for a failed rebuild: names the preserved files. */
    internal fun recoveryFailureMessage(outcome: QuarantineOutcome): String =
        if (outcome.moved.isEmpty()) {
            "database could not be recreated after corruption" +
                if (outcome.failed.isEmpty()) {
                    "; no corrupt file was present to quarantine"
                } else {
                    "; the corrupt file could not be quarantined (${outcome.failed.joinToString()})"
                }
        } else {
            "database could not be recreated after corruption; the unreadable original is " +
                "preserved at ${outcome.dir?.path} (${outcome.moved.joinToString()})"
        }

    /** SQLite's corruption signatures, and nothing else. Room's missing-migration
     *  failure is an IllegalStateException (rethrown above); a SQL error from a bad
     *  query is a SQLiteException whose message must not be treated as corruption. */
    internal fun isCorruptionMessage(message: String?): Boolean {
        val text = message?.lowercase() ?: return false
        return text.contains("malformed") ||
            text.contains("not a database") ||
            text.contains("file is encrypted") ||
            text.contains("database corrupt")
    }
}
