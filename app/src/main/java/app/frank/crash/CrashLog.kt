package app.frank.crash

import android.content.Context
import android.os.Build
import android.util.Log
import app.frank.BuildConfig
import app.frank.atomicMove
import app.frank.uniqueTmpSuffix
import app.frank.writeSynced
import java.io.File
import java.time.Instant
import java.util.concurrent.atomic.AtomicLong

/**
 * Local crash record writer. Frank has no crash reporter and no telemetry: this keeps
 * the last few fatal reports on the device so the user can share one from
 * Settings > About.
 *
 * [install] wraps the platform's default uncaught-exception handler and always
 * delegates to it, so the system crash flow is unchanged. Nothing here touches Timber:
 * release builds plant no tree, and the record must not depend on logging.
 */
object CrashLog {

    private const val DIR_NAME = "crash-logs"
    private const val MAX_FILES = 5
    private const val NON_FATAL_SOURCE = "appScope"

    private val writeLock = Any()

    /** Distinguishes two records written in the same millisecond (a non-fatal caught
     *  just before the fatal handler runs). Monotonic within the process; the
     *  timestamp keeps names unique across process restarts. */
    private val sequence = AtomicLong()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var installed = false

    /** Installs the handler once per process. Safe to call again: the second call keeps
     *  the first handler instead of chaining another wrapper. */
    fun install(context: Context) {
        val app = context.applicationContext
        appContext = app
        if (installed) return
        installed = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            bestEffort { write(app, throwable, thread.name, "uncaught") }
            previous?.uncaughtException(thread, throwable)
        }
    }

    /** Records a caught background failure (the app-scope coroutine handler) as a
     *  non-fatal entry. No-op before [install]. */
    fun recordNonFatal(throwable: Throwable) {
        val app = appContext ?: return
        bestEffort { write(app, throwable, Thread.currentThread().name, NON_FATAL_SOURCE) }
    }

    /** Newest record, or null when nothing was recorded since the directory was last
     *  pruned or the app was installed. */
    fun latest(context: Context): File? {
        val dir = dir(context) ?: return null
        return dir.listFiles { file -> isRecord(file) }
            ?.maxWithOrNull(compareBy<File> { it.lastModified() }.thenBy { it.name })
    }

    private fun write(
        context: Context,
        throwable: Throwable,
        threadName: String,
        source: String,
    ): File {
        val dir = File(context.filesDir, DIR_NAME).apply { mkdirs() }
        val record = buildString {
            appendLine("time: ${Instant.now()}")
            appendLine("version: ${BuildConfig.VERSION_NAME}")
            appendLine("versionCode: ${BuildConfig.VERSION_CODE}")
            appendLine("build: ${BuildConfig.BUILD_TYPE}")
            appendLine("sdk: ${Build.VERSION.SDK_INT}")
            appendLine("device: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("thread: $threadName")
            appendLine("source: $source")
            appendLine()
            append(Log.getStackTraceString(throwable))
        }
        synchronized(writeLock) {
            val file = File(
                dir,
                "crash-${System.currentTimeMillis()}-${sequence.getAndIncrement().toString(36)}.txt",
            )
            // Temp-then-rename: a fatal write racing the process's death must not leave
            // a half-written record that `latest()`/share would hand out.
            val tmp = File(dir, file.name + uniqueTmpSuffix())
            try {
                tmp.writeSynced(record)
                atomicMove(tmp, file)
            } catch (e: Throwable) {
                // The move failed mid-flight: drop the staged tmp rather than leak
                // it — prune()/latest() ignore non-.txt files, so nothing else will.
                bestEffort { tmp.delete() }
                throw e
            }
            prune(dir)
            return file
        }
    }

    /** Crash records only: the unique temp files `write` stages end in `.tmp` and must
     *  never count as a report. */
    private fun isRecord(file: File): Boolean =
        file.isFile && file.name.startsWith("crash-") && file.name.endsWith(".txt")

    /** Keeps the [MAX_FILES] most recent records; runs under [writeLock] so two
     *  concurrent writers cannot interleave their listings. */
    private fun prune(dir: File) {
        val files = dir.listFiles { file -> isRecord(file) } ?: return
        files.sortedWith(compareByDescending<File> { it.lastModified() }.thenByDescending { it.name })
            .drop(MAX_FILES)
            .forEach { bestEffort { it.delete() } }
    }

    private fun dir(context: Context): File? =
        File(context.filesDir, DIR_NAME).takeIf { it.isDirectory }

    /** Test-only: forgets the installed handler and the cached context so a case can
     *  install its own previous handler. The platform handler is not restored here. */
    internal fun resetForTest() {
        appContext = null
        installed = false
    }
}

/** Fire-and-forget best effort for the crash paths: the failure is deliberately
 *  swallowed because the caller is already handling a fatal record or cleaning up
 *  after one, and a secondary failure must not mask the original. Spelled as an
 *  explicit helper (not a bare `runCatching`) so the discarded result is the point
 *  rather than a compile warning. */
private inline fun bestEffort(block: () -> Unit) {
    try {
        block()
    } catch (_: Throwable) {
        // Intentionally ignored: see the KDoc.
    }
}
