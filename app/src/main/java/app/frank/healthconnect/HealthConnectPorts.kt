package app.frank.healthconnect

import app.frank.nutrition.MetricKind
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class DayActivity(
    val steps: Long? = null,
    val sleepMinutes: Long? = null,
    val activeMinutes: Long? = null,
    val activeCalories: Double? = null,
    val restingHeartRate: Long? = null,
    val strengthMinutes: Long? = null,
    val totalCalories: Double? = null,
    val vo2Max: Double? = null,
    val hrvRmssd: Double? = null,
    val basalCalories: Double? = null,
    val distanceKm: Double? = null,
    val floorsClimbed: Double? = null,
    val hrAvg: Long? = null,
    val hrMax: Long? = null,
    val hrMin: Long? = null,
)

/** One Health Connect body sample: [metric] is one of [HealthConnectTypes.samples]'
 *  keys, [value] is in the metric's canonical unit (grams / permille / mm). */
data class BodySample(
    val metric: MetricKind,
    val value: Double,
    val timeIso: String,
    val recordId: String,
)

/** Authoritative per-day read: [failedDays] and [failedMetrics] mark the
 *  days/metrics whose underlying calls failed — their nulls mean "read
 *  failed", not "no data", so absence pruning must skip them. */
data class DayActivityRead(
    val days: Map<String, DayActivity>,
    val failedDays: Set<String> = emptySet(),
    val failedMetrics: Set<MetricKind> = emptySet(),
)

/** Changes tokens per consumed-together group: day aggregates, point samples,
 *  external hydration. A null entry = the group has no token yet and
 *  bootstraps (fresh token, no change data) on the next consumption pass. */
data class ChangeTokens(
    val day: String? = null,
    val samples: String? = null,
    val hydration: String? = null,
)

/** One consumption pass over the three change-token groups. The engine
 *  persists a group's token from [tokens] only after that group's
 *  application fully succeeded — anything less replays idempotently from the
 *  old token next pass. */
data class SyncChanges(
    /** Origin-filtered point samples upserted since the last pass. */
    val samples: List<BodySample> = emptyList(),

    /** Typeless deleted record ids (SAMPLES group): one id removes the whole
     *  imported reading (a blood-pressure pair goes with both numbers). */
    val sampleDeletions: Set<String> = emptySet(),

    /** Local days whose day aggregates must be re-read (DAY-group upserts,
     *  clamped to the sync window by the engine). */
    val dayDays: Set<LocalDate> = emptySet(),

    /** Local days whose external hydration must be re-read. */
    val hydrationDays: Set<LocalDate> = emptySet(),

    /** The group's token expired or its getChanges call failed: re-read the
     *  whole window authoritatively. A DAY-group deletion also lands here —
     *  DeletionChange carries no type or time, so no day can be derived. */
    val dayResync: Boolean = false,
    val hydrationResync: Boolean = false,
    val samplesResync: Boolean = false,

    /** Latest token per group; null = none was obtainable (retry next pass). */
    val tokens: ChangeTokens = ChangeTokens(),
)

interface HealthConnectSource {
    /** Authoritative per-day activity for [metrics]: the values plus a
     *  failure map — days and metrics whose underlying calls failed are
     *  marked in the result, because their nulls mean "read failed", not
     *  "no data", and must never be absence-pruned. */
    suspend fun readDayActivity(
        days: List<LocalDate>,
        zone: ZoneId,
        metrics: Set<MetricKind>
    ): DayActivityRead

    /** Point samples since [since] for [metrics]. Null = at least one
     *  requested record-type read failed: keep prior imports, prune nothing,
     *  and do not advance the SAMPLES token. */
    suspend fun readBodySamples(since: Instant, metrics: Set<MetricKind>): List<BodySample>?

    /** Latest height in centimeters, or null when none exists. */
    suspend fun readLatestHeightCm(): Double?

    /** One consumption pass over the three change-token groups. [previous]
     *  with a null group token bootstraps that group: the response carries a
     *  fresh token and no change data for it. A group whose token expired or
     *  whose getChanges call failed sets its resync flag and carries a fresh
     *  token when one was obtainable. Null return = the whole consumption
     *  failed: keep every old token, re-read authoritatively, persist
     *  nothing. Rethrows [kotlinx.coroutines.CancellationException] and
     *  quota/service [IllegalStateException]s instead of swallowing them. */
    suspend fun consumeChanges(
        previous: ChangeTokens?,
        zone: ZoneId,
        granted: Set<String>,
    ): SyncChanges?

    /** External hydration in millilitres per local day (Frank's own exports to
     *  Health Connect are excluded — importing them back would double-count).
     *  Null means the read failed: callers must keep the previously imported
     *  entries instead of treating the failure as "sources disappeared". */
    suspend fun readHydrationMl(days: List<LocalDate>, zone: ZoneId): Map<String, Long>? = emptyMap()

    /** Period start dates (YYYY-MM-DD, ascending) since [since]. Null means the
     *  read failed — previously imported starts must be kept. */
    suspend fun readPeriodStarts(since: Instant, zone: ZoneId): List<String>? = emptyList()

    /** Recent menstrual-flow entries ("YYYY-MM-DD|light|medium|heavy", ascending)
     *  since [since]. Null means the read failed — the stored log must be kept. */
    suspend fun readMenstrualFlow(since: Instant, zone: ZoneId): List<String>? = emptyList()
}

/** Opt-in menstrual-cycle context. [enabled] gates both the Health Connect read
 *  and the prompt surface; disabling clears [periodStartsIso] and
 *  [flowLogIso]. Flow entries carry the date plus an intensity level. */
interface CycleTrackingPort {
    var enabled: Boolean
    var periodStartsIso: List<String>

    /** "YYYY-MM-DD|light|medium|heavy" entries, ascending. */
    var flowLogIso: List<String>
}

data class ExportWeight(
    val clientRecordId: String,
    val grams: Double,
    val timeIso: String,

    /** Strictly increasing per push: Health Connect upserts on
     *  [clientRecordId] only when this is HIGHER than the stored version. */
    val clientRecordVersion: Long,
)

data class ExportWater(
    val clientRecordId: String,
    val ml: Int,
    val timeIso: String,
    val clientRecordVersion: Long,
)

data class ExportBodyFat(
    val clientRecordId: String,
    val permille: Double,
    val timeIso: String,
    val clientRecordVersion: Long,
)

data class ExportMeal(
    val clientRecordId: String,
    val name: String,
    val mealType: String,
    val kcal: Double?,
    val proteinG: Double?,
    val carbsG: Double?,
    val fatG: Double?,
    val fiberG: Double?,
    val sugarG: Double?,
    val caffeineMg: Double?,
    val sodiumMg: Double?,
    val timeIso: String,
    val clientRecordVersion: Long,
)

/** The client record ids of every own-origin record currently stored in
 *  Health Connect, per export family; used by the export's periodic
 *  verification to re-publish records deleted on the Health Connect side. */
data class OwnExportIds(
    val weights: Set<String> = emptySet(),
    val water: Set<String> = emptySet(),
    val bodyFat: Set<String> = emptySet(),
    val meals: Set<String> = emptySet(),
)

interface HealthConnectSink {
    /** All-or-nothing-per-CHUNK: false means a transient failure — earlier
     *  chunks may already be written. Retries heal without duplicates
     *  because every retry carries a strictly higher clientRecordVersion,
     *  which Health Connect upserts in place. Quota/service
     *  [IllegalStateException]s and revoked-permission
     *  [SecurityException]s are RETHROWN — the caller backs off or reports
     *  the revocation instead of treating the export as quietly idle. */
    suspend fun upsertWeight(records: List<ExportWeight>): Boolean
    suspend fun upsertWater(records: List<ExportWater>): Boolean
    suspend fun upsertMeals(records: List<ExportMeal>): Boolean

    /** Body-fat measurements in permille. */
    suspend fun upsertBodyFat(records: List<ExportBodyFat>): Boolean

    /** Deletes previously-exported Frank records by client record id. */
    suspend fun delete(clientRecordIds: List<String>): Boolean

    /** Own-origin records currently in Health Connect, or null when the read
     *  failed (the verification retries on a later run). */
    suspend fun ownExportedIds(): OwnExportIds?
}

interface HealthConnectPrefsPort {
    var autoSync: Boolean
    var exportEnabled: Boolean

    /** Watermark of the last FULLY completed pass; partial passes leave it
     *  alone so the next trigger replays instead of cooling down on failure. */
    var lastSyncIso: String?

    /** Diary zone of the last completed pass: a change forces one full
     *  reconciliation pass before the fast path resumes. */
    var lastSyncZone: String?

    /** Scope signature of the last completed pass: enabled metric names
     *  (lowercase) plus a water-tracking marker. ANY change forces a full
     *  pass so newly enabled metrics backfill and a re-enabled water
     *  surface recovers its skipped window. */
    var lastEnabledMetrics: Set<String>?

    /** Grouped changes tokens (DAY / SAMPLES / HYDRATION); a missing group
     *  bootstraps — fresh token, no change data — on the next pass. */
    var changeTokens: ChangeTokens?

    /** True once the deep import completed honestly (the whole readable
     *  window for the granted depth); rolling passes then stay at the 30-day
     *  window. The legacy pre-rework flag recorded partial backfills as
     *  complete and is deliberately ignored. */
    var historyImported: Boolean

    /** Wall clock of the last successful own-record verification read; the
     *  weekly export reconciliation uses it. */
    var lastExportVerifyIso: String?

    /** Failure/retry seam with a benign default for sync fakes. */
    val lastWriteFailed: kotlinx.coroutines.flow.StateFlow<Boolean>
        get() = kotlinx.coroutines.flow.MutableStateFlow(false)

    fun retryPersist() {}

    /** clientRecordId → "stamp|version" of every record the export has
     *  written. Stamps may themselves contain '|' (meal field lists), so the
     *  version is the suffix after the LAST '|'; an entry whose suffix is not
     *  a number reads as version 0 (written before versions existed). */
    suspend fun readExportLedger(): Map<String, String>

    /** MUST acknowledge the persisted write before returning: the export
     *  transaction serializes on it, and a fire-and-forget write would let
     *  the next run derive record versions from stale state. */
    suspend fun writeExportLedger(ledger: Map<String, String>)
}
