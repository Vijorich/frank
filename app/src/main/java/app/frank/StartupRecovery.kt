package app.frank

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Process
import android.os.SystemClock
import app.frank.backup.BackupRestorer
import app.frank.connections.KeyVault
import app.frank.db.DatabaseFactory
import app.frank.progressphotos.ProgressPhotoStore
import timber.log.Timber
import java.io.File

/**
 * The startup gate's last resort: reset the local data and come back in a new process.
 *
 * A failed startup must always leave the user a way out. Restoring a backup cannot be
 * that way: `restoreFullBackup` waits on every store, and the stores wait on the
 * database that just refused to open. So the gate offers exactly what can work without
 * a database: keep the unreadable file (moved, never deleted), clear the preferences
 * that hold the app's settings, and restart the process so the singleton graph
 * (database, stores, DataStore handles) is built again from scratch.
 *
 * The photo roots and the database snapshots are left in place: they belong to the
 * abandoned data, and keeping them keeps the reset diagnosable.
 */
internal object StartupRecovery {

    /** Preferences DataStore directory under `filesDir` (`SettingsDataStore` files). */
    internal const val DATASTORE_DIR = "datastore"

    /** Restart hook. Tests replace it: production kills this process, which a unit
     *  test must never do to the test JVM. */
    internal var restartProcess: (Context) -> Unit = ::relaunchAfterKill

    /**
     * Moves `frank.db` (plus `-wal`/`-shm`/`-journal`) into
     * `files/databases-quarantine/<timestamp>/`, deletes every DataStore file and both
     * photo corpora. The next process then sees a fresh install: default settings, an
     * empty database, no photos and the onboarding wizard open again.
     *
     * The database is preserved because a later build may be able to read it; the
     * photo folders are not, because nothing can repair an unreachable attachment and
     * leaving the user's pictures behind after a "reset" would be the worse outcome.
     * Best effort per path: something that cannot be removed stays, and the caller
     * restarts anyway.
     */
    internal fun wipeLocalData(context: Context) {
        val app = context.applicationContext
        runCatching {
            val outcome = DatabaseFactory.quarantineDatabase(
                app,
                app.getDatabasePath(DatabaseFactory.DB_NAME),
            )
            if (outcome.failed.isNotEmpty()) {
                Timber.w("reset: could not quarantine %s", outcome.failed.joinToString())
            }
        }.onFailure { Timber.w(it, "reset: database quarantine failed") }
        val storeDir = File(app.filesDir, DATASTORE_DIR)
        storeDir.listFiles()?.forEach { file ->
            if (!file.delete()) Timber.w("reset: could not delete %s", file.name)
        }
        // The encrypted vault keeps the provider API keys and the auto-backup password
        // in plain SharedPreferences. Their rows leave with the database and no screen
        // can reach an orphaned entry, so a reset drops them too (AppResetter does the
        // same for the connections it can enumerate).
        runCatching { KeyVault(app).clearAll() }
            .onFailure { Timber.w(it, "reset: could not clear the key vault") }
        listOf(
            BackupRestorer.chatPhotosRoot(app.filesDir),
            File(app.filesDir, ProgressPhotoStore.DIRECTORY_NAME),
        ).forEach { dir ->
            runCatching { dir.deleteRecursively() }
                .onFailure { Timber.w(it, "reset: could not delete %s", dir.path) }
        }
    }

    /** Runs the reset hook: production kills the process after arming a relaunch. */
    internal fun restart(context: Context) {
        runCatching { restartProcess(context) }
            .onFailure { Timber.e(it, "reset: process restart failed") }
    }

    /**
     * Arms a one-shot relaunch of [MainActivity] and kills the process. The alarm
     * fires in the new process, so the app comes back without the user hunting for
     * the launcher icon; a self-kill without an exception leaves no crash dialog.
     */
    private fun relaunchAfterKill(context: Context) {
        val app = context.applicationContext
        val launch = Intent(app, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        val pending = PendingIntent.getActivity(
            app,
            0,
            launch,
            PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        // Inexact scheduling is enough (a few hundred ms) and needs no
        // SCHEDULE_EXACT_ALARM permission.
        app.getSystemService(AlarmManager::class.java)?.set(
            AlarmManager.ELAPSED_REALTIME,
            SystemClock.elapsedRealtime() + RESTART_DELAY_MS,
            pending,
        )
        // The only trace a self-kill leaves: without it, "the app closed by itself"
        // has no record anywhere.
        Timber.w("reset: restarting the process")
        Process.killProcess(Process.myPid())
    }

    private const val RESTART_DELAY_MS = 300L
}
