package app.frank.healthconnect

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import androidx.health.connect.client.HealthConnectClient
import kotlinx.coroutines.CancellationException
import timber.log.Timber
import java.time.Duration
import java.time.Instant

/** Auto-sync cooldown: repeated foreground bounces within this window reuse the
 *  last sync instead of re-reading Health Connect on every resume. */
private val AUTO_SYNC_MIN_INTERVAL = Duration.ofMinutes(15)

/** Auto-sync pause after a Health Connect rate-limit (quota) failure: the
 *  foreground cadence resumes soon after, and a manual sync still works —
 *  quota exhaustion surfaces as IllegalStateException and must never be
 *  swallowed as an idle no-op. */
private val QUOTA_BACKOFF = Duration.ofMinutes(5)

class AndroidHealthConnectController(
    private val context: Context,
    private val sync: HealthConnectSync,
    private val export: HealthConnectExport,
    override val prefs: HealthConnectPrefsPort,
    override val cycle: CycleTrackingPort,
    private val now: () -> Instant = Instant::now,

    /** Monotonic clock for the quota backoff — a wall-clock move must not
     *  extend or shorten it. */
    private val nanos: () -> Long = System::nanoTime,
) : HealthConnectController {

    /** Process-local quota backoff deadline (monotonic nanos); zero when no
     *  backoff is active. */
    @Volatile
    private var quotaBlockedUntilNanos = 0L

    override fun availability(): HealthConnectAvailability = when (
        HealthConnectClient.getSdkStatus(context)
    ) {
        HealthConnectClient.SDK_AVAILABLE -> HealthConnectAvailability.AVAILABLE
        HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> HealthConnectAvailability.UPDATE_REQUIRED
        else -> HealthConnectAvailability.UNAVAILABLE
    }

    /** Granted Health Connect permissions; NULL means "unknown" (Health
     *  Connect unavailable or the check failed) — deliberately distinct from
     *  an empty set, which is a real "nothing granted" the cycle opt-out
     *  logic acts on. Cancellation passes through, never reads as
     *  "unknown". */
    override suspend fun grantedPermissions(): Set<String>? {
        if (availability() != HealthConnectAvailability.AVAILABLE) return null
        val client = runCatching { HealthConnectClient.getOrCreate(context) }
            .onFailure {
                if (it is CancellationException) throw it
                Timber.w(it, "Health Connect client unavailable")
            }
            .getOrNull()
            ?: return null
        return runCatching { client.permissionController.getGrantedPermissions() }
            .onFailure {
                if (it is CancellationException) throw it
                Timber.w(it, "Health Connect permission check failed")
            }
            .getOrNull()
    }

    /** Manual and automatic entry point. The quota backoff deliberately does
     *  NOT gate this: an explicit user request must run and report honestly
     *  (a second quota failure simply extends the backoff); only the
     *  automatic path is paused after a rate-limit failure. */
    override suspend fun syncNow(): HealthConnectSync.SyncResult {
        // An unknown permission probe must never read as a successful empty
        // sync — the pass did not run.
        val granted = grantedPermissions()
            ?: return HealthConnectSync.SyncResult(complete = false)
        var result = HealthConnectSync.SyncResult()
        if (HealthConnectTypes.read.any { it in granted }) {
            // First read-capable pass after a grant: one deep import of the
            // whole readable history (the flag persists across reinstalls via
            // the HC prefs store), then every later pass stays at the rolling
            // 30-day window. Without the opt-in history permission Health
            //  Connect rejects reads of other apps' data older than 30 days,
            //  so the deep import clamps honestly instead of silently
            //  erroring per day — and a clamped pass must NOT latch the flag:
            //  the permission can still be granted later in Health Connect's
            //  own settings, and the next pass then earns the year read. The
            //  flag only flips on a full-depth pass that fully completed.
            val plan = backfillPlan(
                historyImported = prefs.historyImported,
                historyGranted = HealthConnectTypes.HISTORY_READ in granted,
            )
            result += syncGuarded(granted, plan.days, plan.latchBackfill)
        } else {
            // The cycle context carries its own permission: a menstruation-only
            // grant must still import period dates, and a revoked grant must
            // still opt the feature out, even with no standard read granted.
            runCatching { sync.refreshCycle(granted) }
                .onFailure {
                    classifyFailure("Health Connect cycle refresh failed", it)
                    result += HealthConnectSync.SyncResult(complete = false)
                }
        }
        result += exportGuarded(granted)
        return result
    }

    /** Runs one import pass with the shared failure policy: quota/service
     *  failures (IllegalStateException, of which CancellationException is a
     *  JVM sibling and must pass through untouched) trip the backoff;
     *  ordinary failures keep prior data and mark the pass incomplete.
     *  [latchBackfill] is true only for a pass that ran at full depth, so a
     *  clamped first pass leaves the one-time backfill armed. */
    private suspend fun syncGuarded(
        granted: Set<String>,
        days: Int,
        latchBackfill: Boolean,
    ): HealthConnectSync.SyncResult =
        runCatching { sync.sync(granted, days) }
            .onFailure { classifyFailure("Health Connect import failed", it) }
            .onSuccess { if (latchBackfill && it.complete) prefs.historyImported = true }
            .getOrDefault(HealthConnectSync.SyncResult(complete = false))

    private suspend fun exportGuarded(granted: Set<String>): HealthConnectSync.SyncResult {
        // Any failure — an export exception (quota, revoked permission) or an
        // exchange that could not push — leaves the pass incomplete, never an
        // empty "everything worked" result.
        var complete = true
        val outcome = runCatching { export.run(granted, prefs.exportEnabled) }
            .onFailure {
                classifyFailure("Health Connect export failed", it)
                complete = false
            }
            .getOrDefault(HealthConnectExport.ExportOutcome(0, complete = false))
        return HealthConnectSync.SyncResult(
            exported = outcome.written,
            complete = complete && outcome.complete,
        )
    }

    /** Logs a failed operation and trips the quota backoff when the failure
     *  is a quota/service [IllegalStateException]. A cancellation must never
     *  reach the backoff path. */
    private fun classifyFailure(message: String, failure: Throwable) {
        when (failure) {
            is CancellationException -> throw failure
            is IllegalStateException -> {
                quotaBlockedUntilNanos = nanos() + QUOTA_BACKOFF.toNanos()
                Timber.w(failure, "$message (quota/service); backing off")
            }
            is SecurityException -> Timber.w(failure, "$message (permission revoked)")
            else -> Timber.w(failure, message)
        }
    }

    override suspend fun removeImportedEntries(remove: suspend () -> Unit) =
        sync.removeImportedEntries(remove)

    override fun openInStore() {
        val store = Intent(
            Intent.ACTION_VIEW,
            "https://play.google.com/store/apps/details?id=com.google.android.apps.healthdata".toUri(),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(store) }
            .onFailure { Timber.w(it, "Cannot open Health Connect store listing") }
    }

    suspend fun autoSyncIfEnabled(): HealthConnectSync.SyncResult? {
        if (!prefs.autoSync) return null
        if (availability() != HealthConnectAvailability.AVAILABLE) return null
        // The quota backoff pauses the automatic cadence only — a manual
        // syncNow runs regardless and reports what actually happened.
        if (nanos() < quotaBlockedUntilNanos) return null
        val granted = grantedPermissions() ?: return null
        val readPossible = HealthConnectTypes.read.any { it in granted }
        val cyclePossible = cycle.enabled && HealthConnectTypes.MENSTRUATION_READ in granted
        val exportPossible = prefs.exportEnabled && HealthConnectTypes.write.all { it in granted }
        if (!readPossible && !cyclePossible && !exportPossible) return null
        val last = prefs.lastSyncIso?.let { runCatching { Instant.parse(it) }.getOrNull() }
        if (last != null && Duration.between(last, now()) < AUTO_SYNC_MIN_INTERVAL) return null
        // Auto-sync also runs from App.onCreate and MainActivity.onResume of
        // background-started processes (boot receiver, widget midnight tick).
        // Health Connect rejects reads and writes made outside the foreground
        // without the background health-data permissions, which the app
        // deliberately does not declare, so syncing there would only log a
        // swallowed SecurityException. The window is lookback-based: the next
        // foreground start imports the same days.
        if (!isProcessForeground()) return null
        return runCatching { syncNow() }
            .onFailure {
                // CancellationException is an IllegalStateException sibling
                // on the JVM and must pass through, not read as a sync
                // failure.
                if (it is CancellationException) throw it
                Timber.w(it, "Health Connect auto-sync failed")
            }
            .getOrNull()
    }
}

/** True while this process hosts a foreground (top) activity — the state Health
 *  Connect accepts reads in without the background-read permission.
 *  [ActivityManager.getMyMemoryState] reports the process importance without the
 *  restricted `getRunningAppProcesses` list; a process that is not in the top state
 *  (foreground service, background) reads as not foreground. */
internal fun isProcessForeground(): Boolean {
    val info = ActivityManager.RunningAppProcessInfo()
    ActivityManager.getMyMemoryState(info)
    return info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
}
