package app.frank.healthconnect

import app.frank.nutrition.MetricKind
import kotlinx.coroutines.CompletableDeferred
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Shared doubles for the Health Connect tests. Each one is the union of the
 * copies that used to live in the individual test classes; a test only opts
 * into extra behaviour by setting the relevant property.
 */

/** Recording preference port: every copy resolved the same way, except that the
 *  screen test discarded ledger writes — recording them here is strictly more
 *  information and no assertion depended on the discard. */
internal class FakePrefs : HealthConnectPrefsPort {
    override var autoSync: Boolean = true
    override var exportEnabled: Boolean = false
    override var lastSyncIso: String? = null
    override var lastSyncZone: String? = null
    override var lastEnabledMetrics: Set<String>? = null
    override var changeTokens: ChangeTokens? = null
    override var historyImported: Boolean = false
    override var lastExportVerifyIso: String? = null
    var ledger: Map<String, String> = emptyMap()

    override suspend fun readExportLedger(): Map<String, String> = ledger

    override suspend fun writeExportLedger(ledger: Map<String, String>) {
        this.ledger = ledger
    }
}

/**
 * Controller double. The default [syncResult] is the view-model suite's
 * `(imported = 2, updated = 1, removed = 1, exported = 3)`; the screen test that
 * pins the rendered summary sets its own `(imported = 2, updated = 0)`.
 * [syncError] and [gate] are only observed when a test sets them.
 */
internal class FakeController(
    var availabilityValue: HealthConnectAvailability = HealthConnectAvailability.AVAILABLE,
    var grantedValue: Set<String> = HealthConnectTypes.read,
    var syncError: Exception? = null,
    var syncResult: HealthConnectSync.SyncResult =
        HealthConnectSync.SyncResult(imported = 2, updated = 1, removed = 1, exported = 3),
) : HealthConnectController {
    override val prefs: HealthConnectPrefsPort = FakePrefs()
    override val cycle: CycleTrackingPort = FakeCycle()
    var storeOpens = 0
    var syncCalls = 0

    /** When set, syncNow suspends here so tests can observe the in-flight state. */
    var gate: CompletableDeferred<Unit>? = null

    override fun availability(): HealthConnectAvailability = availabilityValue

    override suspend fun grantedPermissions(): Set<String> = grantedValue

    override suspend fun syncNow(): HealthConnectSync.SyncResult {
        syncCalls++
        gate?.await()
        syncError?.let { throw it }
        return syncResult
    }

    override fun openInStore() {
        storeOpens++
    }
}

/** Opt-in cycle context store: disabling the toggle clears the stored data. */
internal class FakeCycle : CycleTrackingPort {
    var enabledValue = false
    override var enabled: Boolean
        get() = enabledValue
        set(value) {
            enabledValue = value
            if (!value) {
                periodStartsIso = emptyList()
                flowLogIso = emptyList()
            }
        }

    override var periodStartsIso: List<String> = emptyList()
    override var flowLogIso: List<String> = emptyList()
}

/**
 * Source double. The union of the day/sample copies (`activity`, `samples`,
 * `heightCm`, failure and resync flags, change tokens, the requested-metrics
 * recordings) and the vitals copy (`hydration`, `periodStarts`, the requested
 * hydration days). Defaults keep the interface's "no data" answers, so a test
 * that only sets one group behaves as before.
 */
internal class FakeSource(
    var activity: Map<String, DayActivity> = emptyMap(),
    var samples: List<BodySample> = emptyList(),
    var heightCm: Double? = null,
    var failedDays: Set<String> = emptySet(),
    var failedMetrics: Set<MetricKind> = emptySet(),
    var deletedRecordIds: Set<String> = emptySet(),
    var nextToken: String? = "token-1",
    var dayResync: Boolean = false,
    var samplesResync: Boolean = false,
    var consumeFails: Boolean = false,
    var hydration: Map<String, Long>? = emptyMap(),
    var periodStarts: List<String>? = emptyList(),
) : HealthConnectSource {
    val requestedDayLists = mutableListOf<List<LocalDate>>()
    var periodReadCalls = 0
    val requestedDayMetrics = mutableSetOf<MetricKind>()
    val requestedSampleMetrics = mutableSetOf<MetricKind>()
    val requestedHydrationDays = mutableListOf<List<LocalDate>>()

    override suspend fun readDayActivity(
        days: List<LocalDate>,
        zone: ZoneId,
        metrics: Set<MetricKind>,
    ): DayActivityRead {
        requestedDayLists += days
        requestedDayMetrics += metrics
        return DayActivityRead(activity, failedDays, failedMetrics)
    }

    override suspend fun readBodySamples(
        since: Instant,
        metrics: Set<MetricKind>,
    ): List<BodySample>? {
        requestedSampleMetrics += metrics
        return samples
    }

    override suspend fun readLatestHeightCm(): Double? = heightCm

    override suspend fun consumeChanges(
        previous: ChangeTokens?,
        zone: ZoneId,
        granted: Set<String>,
    ): SyncChanges? {
        if (consumeFails) return null
        val token = nextToken
        return if (previous == null) {
            // Bootstrap: fresh tokens, no change data.
            SyncChanges(tokens = ChangeTokens(token, token, token))
        } else {
            SyncChanges(
                samples = samples,
                sampleDeletions = deletedRecordIds,
                dayResync = dayResync,
                samplesResync = samplesResync,
                tokens = ChangeTokens(token, token, token),
            )
        }
    }

    override suspend fun readHydrationMl(days: List<LocalDate>, zone: ZoneId): Map<String, Long>? {
        requestedHydrationDays += days
        return hydration
    }

    override suspend fun readPeriodStarts(since: Instant, zone: ZoneId): List<String>? {
        periodReadCalls++
        return periodStarts
    }
}
