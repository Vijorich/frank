package app.frank.backup

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.documentfile.provider.DocumentFile
import app.frank.MainActivity
import app.frank.StringsResolver
import timber.log.Timber
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Enqueues or cancels the daily/weekly [AutoBackupWorker]; called by
 *  [BackupPrefs.schedule] and after every mode change. */
object AutoBackupScheduler {

    private const val WORK_NAME = "auto-backup"

    fun enqueue(context: Context, weekly: Boolean) {
        val request = PeriodicWorkRequestBuilder<AutoBackupWorker>(
            if (weekly) 7L else 1L,
            TimeUnit.DAYS,
        ).build()
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
    }
}

/**
 * One periodic pass. AUTO mode: write a fresh encrypted archive into the user-picked
 * SAF tree and prune beyond maxCopies. REMIND mode: no writing — post a notification
 * when the last successful backup is older than a week. Never invents a password:
 * missing setup or a failed write is recorded and surfaced in settings and a
 * notification, never reported as a successful backup.
 */
class AutoBackupWorker(
    context: Context,
    params: WorkerParameters,
    private val prefs: BackupPrefs,
    private val secrets: BackupSecrets,
    private val sources: () -> FullBackupSources,
    private val exportDir: java.io.File,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val settings = prefs.settings.value
        return when (settings.mode) {
            BackupAutoSettings.Mode.OFF -> Result.success()

            BackupAutoSettings.Mode.REMIND -> {
                if (shouldRemindBackup(
                        settings.mode,
                        settings.lastSuccessIso,
                        System.currentTimeMillis()
                    )
                ) {
                    notifyReminder(applicationContext)
                }
                Result.success()
            }

            BackupAutoSettings.Mode.AUTO -> try {
                export(settings)
                Result.success()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: AutoBackupException) {
                Timber.w(e, "auto backup failed: %s", e.failure)
                failureResult(e.failure, retry = e.retry)
            } catch (e: Exception) {
                Timber.w(e, "auto backup failed")
                failureResult(AutoBackupFailure.WRITE_FAILED, retry = true)
            }
        }
    }

    private fun failureResult(failure: AutoBackupFailure, retry: Boolean): Result {
        prefs.setLastFailure(failure, Instant.now().toString())
        notifyFailure()
        // Permanent setup failures must not make a periodic request terminal; the
        // persisted error and notification tell the user why the backup did not run.
        return if (retry) Result.retry() else Result.success()
    }

    private suspend fun export(settings: BackupAutoSettings) {
        val password = secrets.passwordOrNull()
        autoBackupSetupFailure(settings.treeUri, password)?.let { failure ->
            throw AutoBackupException(failure, retry = false)
        }
        val tree = DocumentFile.fromTreeUri(
            applicationContext,
            android.net.Uri.parse(settings.treeUri),
        )
        if (tree == null || !tree.canWrite()) {
            throw AutoBackupException(AutoBackupFailure.FOLDER_UNAVAILABLE, retry = false)
        }

        // The codec's atomic temp+rename story lives behind the File API; build the
        // archive in the cache dir, then copy the finished bytes into the SAF tree.
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
        val staged = java.io.File(exportDir, BackupAutoSettings.ARCHIVE_PREFIX + stamp + BackupAutoSettings.ARCHIVE_SUFFIX)
        exportDir.mkdirs()
        val readme = localizedFullBackupReadme(
            StringsResolver { resId, args -> applicationContext.getString(resId, *args) }
        )
        val stats = writeFullExportZip(
            sources(),
            staged,
            requireNotNull(password).toCharArray(),
            readme = readme,
        )
        if (stats.truncated) {
            Timber.w(
                "auto backup: %d photos over the cap were left out of %s",
                stats.droppedPhotos,
                staged.name
            )
        }
        // Drop the SAF staging documents a process death may have left behind (only
        // this worker's own `<archive>.fbk.partial` / `.incomplete` names), then publish
        // the finished archive: copy into a `.partial` document, verify the bytes that
        // actually landed in the provider, and only then rename it to the dated name.
        sweepStaleStagingDocuments(tree)
        try {
            publishStagedArchive(staged, staged.name) { displayName ->
                tree.createFile(ARCHIVE_MIME_TYPE, displayName)?.let { doc ->
                    DocumentFileSafTarget(doc, applicationContext.contentResolver)
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // publishStagedArchive already removed the partial document and the staged
            // file (or renamed the partial so it cannot look valid); never report this
            // as a successful backup.
            Timber.w(e, "auto backup: SAF publish of %s failed", staged.name)
            throw AutoBackupException(AutoBackupFailure.WRITE_FAILED, retry = true)
        }

        // Retention: newest maxCopies survive by the timestamp in their names. Unknown
        // names are never touched by this sweep.
        val stale = pickBackupsToDelete(
            tree.listFiles().mapNotNull { it.name },
            settings.maxCopies,
        )
        tree.listFiles().filter { it.name in stale }.forEach { doc ->
            val docName = doc.name
            runCatching { doc.delete() }
                .onFailure { Timber.w(it, "auto backup: could not delete %s", docName) }
        }

        prefs.setLastSuccess(Instant.now().toString())
    }

    /** Deletes in-progress documents a previous process death left in the user's folder.
     *  Only the auto-backup's own `<archive>.fbk.partial` / `.incomplete` names are
     *  touched, so a foreign file in a shared tree is never removed. */
    private fun sweepStaleStagingDocuments(tree: DocumentFile) {
        tree.listFiles()
            .filter { doc -> doc.name?.let(BackupAutoSettings::isStagingDocumentName) == true }
            .forEach { doc ->
                val name = doc.name
                runCatching { doc.delete() }
                    .onFailure { Timber.w(it, "auto backup: could not delete stale staging %s", name) }
            }
    }

    private fun notifyFailure() {
        val manager =
            applicationContext.getSystemService(android.app.NotificationManager::class.java)
                ?: return
        if (!notificationsAllowed(applicationContext, manager)) return
        ensureChannel(manager)
        val intent = PendingIntent.getActivity(
            applicationContext,
            0,
            Intent(applicationContext, MainActivity::class.java).apply {
                data = android.net.Uri.parse("frank://app/backup")
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = android.app.Notification.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(app.frank.R.drawable.ic_stat_frank)
            .setContentTitle(applicationContext.getString(app.frank.R.string.auto_backup_failed_title))
            .setContentText(applicationContext.getString(app.frank.R.string.auto_backup_failed_text))
            .setContentIntent(intent)
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(FAILURE_NOTIFICATION_ID, notification) }
            .onFailure { Timber.w(it, "auto backup: failure notification failed") }
    }

    private fun notifyReminder(context: Context) {
        val manager =
            context.getSystemService(android.app.NotificationManager::class.java) ?: return
        if (!notificationsAllowed(context, manager)) return
        ensureChannel(manager)
        val intent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).apply {
                data = android.net.Uri.parse("frank://app/backup")
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = android.app.Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(app.frank.R.drawable.ic_stat_frank)
            .setContentTitle(context.getString(app.frank.R.string.auto_backup_remind_title))
            .setContentText(context.getString(app.frank.R.string.auto_backup_remind_text))
            .setContentIntent(intent)
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(NOTIFICATION_ID, notification) }
            .onFailure { Timber.w(it, "auto backup: reminder notification failed") }
    }

    /** Both the app-level toggle and, on API 33+, the runtime POST_NOTIFICATIONS grant
     *  must allow posting — mirrors [app.frank.notify.NotificationActionReceiver]. */
    private fun notificationsAllowed(
        context: Context,
        manager: android.app.NotificationManager,
    ): Boolean {
        if (!manager.areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return true
    }

    private fun ensureChannel(manager: android.app.NotificationManager) {
        manager.createNotificationChannel(
            android.app.NotificationChannel(
                CHANNEL_ID,
                applicationContext.getString(app.frank.R.string.auto_backup_channel),
                android.app.NotificationManager.IMPORTANCE_DEFAULT,
            )
        )
    }

    private companion object {
        const val CHANNEL_ID = "auto_backup"
        const val NOTIFICATION_ID = 4201
        const val FAILURE_NOTIFICATION_ID = 4202

        /** Generic binary type: the archive is an encrypted container, not a document. */
        const val ARCHIVE_MIME_TYPE = "application/octet-stream"
    }
}

internal fun autoBackupSetupFailure(treeUri: String, password: String?): AutoBackupFailure? =
    when {
        treeUri.isBlank() -> AutoBackupFailure.FOLDER_MISSING
        password.isNullOrBlank() -> AutoBackupFailure.PASSWORD_MISSING
        else -> null
    }

private class AutoBackupException(
    val failure: AutoBackupFailure,
    val retry: Boolean,
) : IllegalStateException(failure.name)

/** Best-effort cleanup after a failed SAF copy: the document `createFile()` made
 *  holds partial content and must not linger in the user's folder looking like a
 *  valid backup. A delete the provider refuses is retried as a rename to
 *  [incompleteName] (never an `.fbk` name), and both failures are logged rather than
 *  swallowed. Extracted for the failure-path test (DocumentFile is SAF-bound). */
internal fun cleanupFailedSafCopy(
    deleteDocument: () -> Boolean,
    staged: java.io.File,
    renameDocument: (String) -> Boolean = { false },
    incompleteName: String = "",
) {
    val deleted = runCatching { deleteDocument() }
        .onFailure { Timber.w(it, "auto backup: partial SAF document delete failed") }
        .getOrDefault(false)
    if (!deleted) {
        val renamed = incompleteName.isNotEmpty() &&
            runCatching { renameDocument(incompleteName) }.getOrDefault(false)
        if (renamed) {
            Timber.w("auto backup: partial SAF document renamed to %s", incompleteName)
        } else {
            Timber.e("auto backup: partial SAF document could not be deleted or renamed")
        }
    }
    staged.delete()
}

/** The SAF operations stage-verify-publish needs. Production wraps a [DocumentFile];
 *  tests supply an in-memory one, because DocumentFile needs the SAF runtime. */
internal interface ArchiveSafTarget {
    fun openOutput(): java.io.OutputStream?
    fun openInput(): java.io.InputStream?
    fun delete(): Boolean
    fun renameTo(displayName: String): Boolean
}

private class DocumentFileSafTarget(
    private val doc: DocumentFile,
    private val resolver: android.content.ContentResolver,
) : ArchiveSafTarget {
    override fun openOutput(): java.io.OutputStream? = resolver.openOutputStream(doc.uri)
    override fun openInput(): java.io.InputStream? = resolver.openInputStream(doc.uri)
    override fun delete(): Boolean = doc.delete()
    override fun renameTo(displayName: String): Boolean = doc.renameTo(displayName)
}

/**
 * Stage-verify-publish of the finished [staged] archive into the SAF tree.
 *
 * 1. Copy into a `<finalName>.partial` document (a name no reader treats as a backup).
 * 2. Read the copy back from SAF and require its byte count to match [staged]: a
 *    truncated write must be caught here, not by whoever later restores it.
 * 3. Rename it to [finalName]. Only a fully verified archive ever gets the `.fbk` name.
 *
 * On failure the partial document is deleted (renamed to `.incomplete` when the
 * provider refuses) and the local staging file is always deleted. Throws an
 * [java.io.IOException] describing the failed step; the worker maps it to a retryable
 * WRITE_FAILED failure.
 */
internal fun publishStagedArchive(
    staged: java.io.File,
    finalName: String,
    createStaging: (displayName: String) -> ArchiveSafTarget?,
) {
    val stagingName = finalName + BackupAutoSettings.ARCHIVE_STAGING_SUFFIX
    var target: ArchiveSafTarget? = null
    try {
        val created = createStaging(stagingName)
            ?: throw java.io.IOException("could not create SAF document $stagingName")
        target = created
        staged.inputStream().use { input ->
            val output = created.openOutput()
                ?: throw java.io.IOException("could not open $stagingName for writing")
            output.use { input.copyTo(it) }
        }
        // Verify what the provider actually stores: a short write is the failure this
        // guards against, and the local length is not evidence of the remote copy.
        val readBack = created.openInput()?.use { it.countBytes() }
            ?: throw java.io.IOException("could not read back $stagingName")
        if (readBack != staged.length() || readBack == 0L) {
            throw java.io.IOException(
                "incomplete SAF copy of $stagingName: $readBack of ${staged.length()} bytes"
            )
        }
        if (!created.renameTo(finalName)) {
            throw java.io.IOException("could not publish $stagingName as $finalName")
        }
    } catch (e: Exception) {
        val partial = target
        if (partial == null) {
            staged.delete()
        } else {
            cleanupFailedSafCopy(
                deleteDocument = partial::delete,
                staged = staged,
                renameDocument = partial::renameTo,
                incompleteName = finalName + BackupAutoSettings.ARCHIVE_INCOMPLETE_SUFFIX,
            )
        }
        throw e
    }
    staged.delete()
}

private fun java.io.InputStream.countBytes(): Long {
    val buffer = ByteArray(8 * 1024)
    var total = 0L
    while (true) {
        val read = read(buffer)
        if (read < 0) return total
        total += read
    }
}

/** WorkManager builds workers through a no-arg path it cannot see for
 *  constructor-injected types; this factory is registered on the app Configuration
 *  (App implements Configuration.Provider). */class AutoBackupWorkerFactory(
    private val prefs: () -> BackupPrefs,
    private val secrets: () -> BackupSecrets,
    private val sources: () -> FullBackupSources,
    private val exportDir: () -> java.io.File,
) : WorkerFactory() {

    override fun createWorker(
        appContext: Context,
        workerClassName: String,
        workerParameters: WorkerParameters,
    ): androidx.work.ListenableWorker? = when (workerClassName) {
        AutoBackupWorker::class.java.name ->
            AutoBackupWorker(
                appContext,
                workerParameters,
                prefs(),
                secrets(),
                sources,
                exportDir(),
            )

        else -> null
    }
}
