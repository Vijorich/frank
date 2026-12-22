package app.frank.nutritionui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.BackoffPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import app.frank.backup.AutoBackupFailure
import app.frank.backup.AutoBackupWorker
import app.frank.backup.BackupAutoSettings
import app.frank.backup.BackupPrefs
import app.frank.backup.BackupSecrets
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.time.Instant

class AutoBackupViewModel(
    private val prefs: BackupPrefs,
    private val secrets: BackupSecrets,
) : ViewModel() {

    val settings: StateFlow<BackupAutoSettings> = prefs.settings
    val writeFailed: StateFlow<Boolean> = prefs.lastWriteFailed

    fun retryPersist() = prefs.retryPersist()

    /** Mirrors the Keystore vault. Seeded on IO by AppStartup; probed again here off
     *  main so constructing the ViewModel never reads SharedPreferences or generates
     *  a Keystore key on the main thread (a startup path that failed before its seed,
     *  or a screen restored over a process death, still resolves). */
    val passwordSet: StateFlow<Boolean> = secrets.passwordSet

    init {
        viewModelScope.launch { secrets.refreshPasswordSet() }
    }

    fun setMode(mode: BackupAutoSettings.Mode) {
        prefs.setMode(mode)
        prefs.schedule(prefs.settings.value)
    }

    fun setWeekly(weekly: Boolean) {
        prefs.setWeekly(weekly)
        prefs.schedule(prefs.settings.value)
    }

    fun setMaxCopies(copies: Int) = prefs.setMaxCopies(copies)

    fun onFolderPicked(context: Context, uri: android.net.Uri?) {
        if (uri == null) return
        // Persistable grants survive restarts: without them the worker cannot write
        // into the tree once this process is gone.
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        prefs.setTreeUri(uri.toString())
    }

    fun setPassword(value: String) {
        secrets.setPassword(value)
        prefs.clearFailure()
    }

    /** Enqueues the same worker the schedule uses, as a one-off: one code path for
     *  the export/retention logic, and the manual run updates lastSuccess too. */
    fun runNow(context: Context): Boolean = runCatching {
        val request = OneTimeWorkRequestBuilder<AutoBackupWorker>()
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                30_000L,
                java.util.concurrent.TimeUnit.MILLISECONDS,
            )
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            "auto-backup-now",
            ExistingWorkPolicy.KEEP,
            request,
        )
        true
    }.getOrElse {
        prefs.setLastFailure(AutoBackupFailure.WRITE_FAILED, Instant.now().toString())
        false
    }
}
