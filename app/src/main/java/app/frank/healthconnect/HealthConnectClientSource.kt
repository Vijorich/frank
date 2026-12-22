package app.frank.healthconnect

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.aggregate.AggregateMetric
import androidx.health.connect.client.aggregate.AggregationResult
import androidx.health.connect.client.changes.Change
import androidx.health.connect.client.changes.DeletionChange
import androidx.health.connect.client.changes.UpsertionChange
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BloodGlucoseRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.BodyTemperatureRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.FloorsClimbedRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.MenstruationFlowRecord
import androidx.health.connect.client.records.MenstruationPeriodRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ChangesTokenRequest
import androidx.health.connect.client.time.TimeRangeFilter
import app.frank.nutrition.MetricKind
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt
import kotlin.reflect.KClass

/** Health Connect sleep stage types, read from the SDK's own
 *  [SleepSessionRecord.STAGE_TYPE_*] constants so a platform change cannot
 *  silently misclassify stages. SLEEPING covers devices that aggregate all
 *  asleep stages; LIGHT/DEEP/REM are the granular model; AWAKE_IN_BED is awake
 *  time inside the session envelope; UNKNOWN is not counted as sleep. */
private val ASLEEP_STAGES = setOf(
    SleepSessionRecord.STAGE_TYPE_SLEEPING,
    SleepSessionRecord.STAGE_TYPE_LIGHT,
    SleepSessionRecord.STAGE_TYPE_DEEP,
    SleepSessionRecord.STAGE_TYPE_REM,
)
private val NON_SLEEP_STAGES = setOf(
    SleepSessionRecord.STAGE_TYPE_AWAKE,
    SleepSessionRecord.STAGE_TYPE_OUT_OF_BED,
    SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED,
    SleepSessionRecord.STAGE_TYPE_UNKNOWN,
)

/** Exercise types counted as strength work for the strength-minutes metric.
 *  Everything else an app records as an exercise session stays "active". */
private val STRENGTH_EXERCISE_TYPES = setOf(
    ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING,
    ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING,
    ExerciseSessionRecord.EXERCISE_TYPE_CALISTHENICS,
)

/** SAMPLES change-token group: the point-sample types whose HC-side change
 *  stream maps directly into Frank's record-keyed entries. Systolic and
 *  diastolic pressure share one record — the deletion removes both of
 *  Frank's entries at once. */
private val BODY_RECORD_TYPES: Set<KClass<out Record>> = setOf(
    WeightRecord::class,
    BodyFatRecord::class,
    BloodGlucoseRecord::class,
    BloodPressureRecord::class,
    OxygenSaturationRecord::class,
    RespiratoryRateRecord::class,
    BodyTemperatureRecord::class,
)

/** DAY change-token group: every record type the per-day aggregates read,
 *  consumed together — the aggregate buckets have no record identity, so an
 *  upsert translates to the local days it touches and a deletion (which
 *  carries no type or time) degrades the group to a full window re-read. */
private val DAY_RECORD_TYPES: Set<KClass<out Record>> = setOf(
    StepsRecord::class,
    ExerciseSessionRecord::class,
    ActiveCaloriesBurnedRecord::class,
    TotalCaloriesBurnedRecord::class,
    BasalMetabolicRateRecord::class,
    DistanceRecord::class,
    FloorsClimbedRecord::class,
    HeartRateRecord::class,
    SleepSessionRecord::class,
    RestingHeartRateRecord::class,
    Vo2MaxRecord::class,
    HeartRateVariabilityRmssdRecord::class,
)

/** HYDRATION change-token group: external water, reconciled as per-day sums. */
private val HYDRATION_RECORD_TYPES: Set<KClass<out Record>> = setOf(HydrationRecord::class)

/** The subset of [types] whose read permission is granted — the change-token
 *  scope, so a revoked permission never poisons the whole request. */
private fun grantedTypes(
    types: Set<KClass<out Record>>,
    granted: Set<String>,
): Set<KClass<out Record>> =
    types.filterTo(mutableSetOf()) { HealthPermission.getReadPermission(it) in granted }

/** Concurrent day-aggregate calls: high enough that a 365-day deep import
 *  stays quick, low enough to stay far from Health Connect's rate limits. */
private const val AGGREGATE_CONCURRENCY = 10

/** One row of the day-metric table: the Frank metric, the Health Connect
 *  aggregate it reads, how that aggregate lands in [DayActivity] and how the
 *  day's value reads back out. The aggregate request, the response read and the
 *  importer's [value] all come from this ONE row, so a metric cannot be
 *  requested without a way to read it back. A null [aggregateMetric] means a
 *  record read ([dayRecordBindings]) fills the metric instead. */
internal class DayAggregate(
    val metric: MetricKind,
    val aggregateMetric: AggregateMetric<*>? = null,
    /** The aggregate's value as the metric's canonical number. */
    val extract: (AggregationResult) -> Double? = { null },
    /** The day with this metric's value set (null = absent). */
    val withValue: (DayActivity, Double?) -> DayActivity = { day, _ -> day },
    /** The day's stored value for this metric — what the importer reads. */
    val value: (DayActivity) -> Double?,
)

/** One literal per aggregate row: the requested aggregate and the response read
 *  are the same object, so they cannot drift apart. */
private fun <T : Any> dayAggregate(
    metric: MetricKind,
    aggregateMetric: AggregateMetric<T>,
    extract: (T) -> Double?,
    value: (DayActivity) -> Double?,
    withValue: (DayActivity, Double?) -> DayActivity,
): DayAggregate = DayAggregate(
    metric = metric,
    aggregateMetric = aggregateMetric,
    extract = { result -> result[aggregateMetric]?.let(extract) },
    withValue = withValue,
    value = value,
)

/** Every day metric in one table: ten come from a per-day aggregate, five from
 *  a record read ([dayRecordBindings]). */
internal val dayAggregates: List<DayAggregate> = listOf(
    dayAggregate(
        MetricKind.STEPS,
        StepsRecord.COUNT_TOTAL,
        extract = { it.takeIf { v -> v > 0 }?.toDouble() },
        value = { it.steps?.toDouble() },
        withValue = { day, v -> day.copy(steps = v?.toLong()) },
    ),
    dayAggregate(
        MetricKind.ACTIVE_MINUTES,
        ExerciseSessionRecord.EXERCISE_DURATION_TOTAL,
        extract = { it.toMinutes().takeIf { v -> v > 0 }?.toDouble() },
        value = { it.activeMinutes?.toDouble() },
        withValue = { day, v -> day.copy(activeMinutes = v?.toLong()) },
    ),
    dayAggregate(
        MetricKind.ACTIVE_CALORIES,
        ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL,
        extract = { it.inKilocalories.takeIf { v -> v > 0.0 }?.roundToInt()?.toDouble() },
        value = { it.activeCalories },
        withValue = { day, v -> day.copy(activeCalories = v) },
    ),
    dayAggregate(
        MetricKind.TOTAL_CALORIES,
        TotalCaloriesBurnedRecord.ENERGY_TOTAL,
        extract = { it.inKilocalories.takeIf { v -> v > 0.0 }?.roundToInt()?.toDouble() },
        value = { it.totalCalories },
        withValue = { day, v -> day.copy(totalCalories = v) },
    ),
    dayAggregate(
        MetricKind.BASAL_METABOLIC_RATE,
        BasalMetabolicRateRecord.BASAL_CALORIES_TOTAL,
        extract = { it.inKilocalories.takeIf { v -> v > 0.0 }?.roundToInt()?.toDouble() },
        value = { it.basalCalories },
        withValue = { day, v -> day.copy(basalCalories = v) },
    ),
    dayAggregate(
        MetricKind.DISTANCE,
        DistanceRecord.DISTANCE_TOTAL,
        extract = {
            it.inKilometers.takeIf { km -> km > 0.0 }
                ?.let { km -> (km * 10).roundToInt() / 10.0 }
        },
        value = { it.distanceKm },
        withValue = { day, v -> day.copy(distanceKm = v) },
    ),
    dayAggregate(
        MetricKind.FLOORS_CLIMBED,
        FloorsClimbedRecord.FLOORS_CLIMBED_TOTAL,
        extract = { it.takeIf { v -> v > 0.0 } },
        value = { it.floorsClimbed },
        withValue = { day, v -> day.copy(floorsClimbed = v) },
    ),
    dayAggregate(
        MetricKind.HEART_RATE_AVG,
        HeartRateRecord.BPM_AVG,
        extract = { it.takeIf { v -> v > 0 }?.toDouble() },
        value = { it.hrAvg?.toDouble() },
        withValue = { day, v -> day.copy(hrAvg = v?.toLong()) },
    ),
    dayAggregate(
        MetricKind.HEART_RATE_MAX,
        HeartRateRecord.BPM_MAX,
        extract = { it.takeIf { v -> v > 0 }?.toDouble() },
        value = { it.hrMax?.toDouble() },
        withValue = { day, v -> day.copy(hrMax = v?.toLong()) },
    ),
    dayAggregate(
        MetricKind.HEART_RATE_MIN,
        HeartRateRecord.BPM_MIN,
        extract = { it.takeIf { v -> v > 0 }?.toDouble() },
        value = { it.hrMin?.toDouble() },
        withValue = { day, v -> day.copy(hrMin = v?.toLong()) },
    ),
    // Record-read metrics: [dayRecordBindings] fills the value, so the
    // aggregate side stays at its defaults.
    DayAggregate(MetricKind.SLEEP_MINUTES, value = { it.sleepMinutes?.toDouble() }),
    DayAggregate(MetricKind.RESTING_HR, value = { it.restingHeartRate?.toDouble() }),
    DayAggregate(MetricKind.STRENGTH_MINUTES, value = { it.strengthMinutes?.toDouble() }),
    DayAggregate(MetricKind.VO2_MAX, value = { it.vo2Max }),
    DayAggregate(MetricKind.HRV_RMSSD, value = { it.hrvRmssd }),
)

/** [dayAggregates] by metric: the importer maps a day's stored value back. */
internal val dayAggregatesByMetric: Map<MetricKind, DayAggregate> =
    dayAggregates.associateBy { it.metric }

/** One row of the day-record binding table: the metric a record family feeds,
 *  the record type to read and how its records fold into a day. The read
 *  window, the failure handling and the day bucketing are the table's; only the
 *  fold is per metric. */
private class DayRecordBinding(
    val metric: MetricKind,
    val recordType: KClass<out Record>,
    val failureMessage: String,
    /** Lookback before the first requested day. Sleep is the one that needs it:
     *  a session belongs to its wake day, so a session that began the evening
     *  before still lands inside the window. */
    val sinceOffset: Duration = Duration.ZERO,
    /** The local day a record feeds. */
    val dayOf: (Record, ZoneId) -> LocalDate,
    /** The day's running value with this day's records folded in; null when
     *  nothing folds (out-of-window day, or every record carried no value). */
    val fold: (DayActivity?, List<Record>) -> DayActivity?,
)

/** Types a [DayRecordBinding] row: its read only ever produces [T] and its own
 *  fold is the only consumer, so the erased table can cast back to it. */
@Suppress("UNCHECKED_CAST")
private fun <T : Record> dayBinding(
    metric: MetricKind,
    recordType: KClass<T>,
    failureMessage: String,
    sinceOffset: Duration = Duration.ZERO,
    dayOf: (T, ZoneId) -> LocalDate,
    fold: (DayActivity?, List<T>) -> DayActivity?,
): DayRecordBinding = DayRecordBinding(
    metric = metric,
    recordType = recordType,
    failureMessage = failureMessage,
    sinceOffset = sinceOffset,
    dayOf = { record, zone -> dayOf(record as T, zone) },
    fold = { current, records -> fold(current, records as List<T>) },
)

/** The day metrics that come from records rather than an aggregate. A day
 *  outside the requested window stays absent unless the metric creates it
 *  (sleep, which counts a session on the day the user woke up). */
private val dayRecordBindings: List<DayRecordBinding> = listOf(
    dayBinding<SleepSessionRecord>(
        MetricKind.SLEEP_MINUTES,
        SleepSessionRecord::class,
        "Health Connect sleep read failed",
        sinceOffset = Duration.ofDays(1),
        // Sessions belong to the day their wake-up falls in.
        dayOf = { record, zone -> record.endTime.atZone(zone).toLocalDate() },
    ) { current, records ->
        // Overlapping sessions (e.g. two origins writing the same night) count
        // their asleep union once instead of summing into a >24h pile; the
        // helper caps a rogue multi-day session at one day.
        val minutes = mergedSleepMinutes(records)
        if (minutes <= 0) {
            null
        } else {
            (current ?: DayActivity()).let { day ->
                day.copy(
                    sleepMinutes = ((day.sleepMinutes ?: 0L) + minutes).coerceAtMost(1_440L),
                )
            }
        }
    },
    dayBinding<RestingHeartRateRecord>(
        MetricKind.RESTING_HR,
        RestingHeartRateRecord::class,
        "Health Connect resting heart rate read failed",
        dayOf = { record, zone -> record.time.atZone(zone).toLocalDate() },
    ) { current, records ->
        // The day's lowest reading wins.
        val bpm = records.map { it.beatsPerMinute }.filter { it > 0 }.minOrNull()
        if (current == null || bpm == null) {
            null
        } else {
            current.copy(restingHeartRate = minOf(current.restingHeartRate ?: bpm, bpm))
        }
    },
    dayBinding<ExerciseSessionRecord>(
        MetricKind.STRENGTH_MINUTES,
        ExerciseSessionRecord::class,
        "Health Connect exercise session read failed",
        dayOf = { record, zone -> record.startTime.atZone(zone).toLocalDate() },
    ) { current, records ->
        // Grouped per day: overlapping sessions count their union once instead
        // of each session's minutes.
        val minutes = mergedStrengthMinutes(
            records.filter { it.exerciseType in STRENGTH_EXERCISE_TYPES }
                .map { it.startTime to it.endTime },
        )
        if (current == null || minutes <= 0) {
            null
        } else {
            current.copy(strengthMinutes = (current.strengthMinutes ?: 0L) + minutes)
        }
    },
    dayBinding<Vo2MaxRecord>(
        MetricKind.VO2_MAX,
        Vo2MaxRecord::class,
        "Health Connect VO2 max read failed",
        dayOf = { record, zone -> record.time.atZone(zone).toLocalDate() },
    ) { current, records ->
        val value = records.map { it.vo2MillilitersPerMinuteKilogram }
            .filter { it > 0.0 }
            .maxOrNull()
        if (current == null || value == null) {
            null
        } else {
            current.copy(vo2Max = maxOf(current.vo2Max ?: value, value))
        }
    },
    dayBinding<HeartRateVariabilityRmssdRecord>(
        MetricKind.HRV_RMSSD,
        HeartRateVariabilityRmssdRecord::class,
        "Health Connect HRV read failed",
        dayOf = { record, zone -> record.time.atZone(zone).toLocalDate() },
    ) { current, records ->
        // Typically one morning sample a day; the latest wins.
        val value = records.sortedBy { it.time }
            .lastOrNull { it.heartRateVariabilityMillis > 0.0 }
            ?.heartRateVariabilityMillis
        if (current == null || value == null) {
            null
        } else {
            current.copy(hrvRmssd = value)
        }
    },
)

/** [readAllRecords] for a table row's erased record type; null = the read
 *  failed, which fails that metric. */
@Suppress("UNCHECKED_CAST")
private suspend fun DayRecordBinding.readRecords(
    client: HealthConnectClient,
    since: Instant,
): List<Record>? = readAllRecords(
    client,
    // The row's own record type is the only thing this read can return.
    recordType as KClass<Record>,
    TimeRangeFilter.after(since),
    failureMessage,
)

/** Total asleep minutes across [records] with overlapping asleep intervals
 *  merged: the same night recorded by two origins, or the same session
 *  repeated in the read, must not count twice. Capped at one day. */
internal fun mergedSleepMinutes(records: List<SleepSessionRecord>): Long =
    mergedIntervalMinutes(records.flatMap { asleepIntervals(it) }).coerceIn(0L, 1_440L)

/** The asleep intervals of one session: its asleep stage intervals when the
 *  device reports a granular stage model, otherwise the session envelope minus
 *  awake/out-of-bed/unknown stages (UNKNOWN never counts as sleep). */
private fun asleepIntervals(record: SleepSessionRecord): List<Pair<Instant, Instant>> {
    val asleep = record.stages
        .filter { it.stage in ASLEEP_STAGES }
        .map { it.startTime to it.endTime }
        .filter { (start, end) -> end > start }
    if (asleep.isNotEmpty()) return asleep
    val nonSleep = record.stages
        .filter { it.stage in NON_SLEEP_STAGES }
        .map { it.startTime to it.endTime }
        .filter { (start, end) -> end > start }
    return subtractIntervals(listOf(record.startTime to record.endTime), nonSleep)
}

/** Merged, positive-length intervals in ascending order: overlapping and
 *  contained intervals fold into their union. */
private fun mergedIntervals(
    intervals: List<Pair<Instant, Instant>>,
): List<Pair<Instant, Instant>> {
    val sorted = intervals.filter { (start, end) -> end > start }.sortedBy { it.first }
    val merged = mutableListOf<Pair<Instant, Instant>>()
    for ((start, end) in sorted) {
        val last = merged.lastOrNull()
        if (last == null || start > last.second) {
            merged += start to end
        } else if (end > last.second) {
            merged[merged.lastIndex] = last.first to end
        }
    }
    return merged
}

/** Whole minutes covered by the union of [intervals]. */
private fun mergedIntervalMinutes(intervals: List<Pair<Instant, Instant>>): Long =
    mergedIntervals(intervals).sumOf { (start, end) -> Duration.between(start, end).toMinutes() }

/** [base] minus [cut], both as interval sets. */
private fun subtractIntervals(
    base: List<Pair<Instant, Instant>>,
    cut: List<Pair<Instant, Instant>>,
): List<Pair<Instant, Instant>> {
    var remaining = mergedIntervals(base)
    for ((cutStart, cutEnd) in mergedIntervals(cut)) {
        val next = mutableListOf<Pair<Instant, Instant>>()
        for ((start, end) in remaining) {
            if (cutEnd <= start || cutStart >= end) {
                next += start to end
            } else {
                if (cutStart > start) next += start to cutStart
                if (cutEnd < end) next += cutEnd to end
            }
        }
        remaining = next
    }
    return remaining
}

/** One entry of the body-sample binding table: the Frank metrics a record
 *  family feeds, its log label, and the read that maps it to [BodySample]s. */
private data class SampleBinding(
    val metrics: Set<MetricKind>,
    val label: String,
    val read: suspend (HealthConnectClient, Instant) -> List<BodySample>?,
)

class HealthConnectClientSource(private val context: Context) : HealthConnectSource {

    private fun client(): HealthConnectClient? = clientOf(context)

    override suspend fun readDayActivity(
        days: List<LocalDate>,
        zone: ZoneId,
        metrics: Set<MetricKind>,
    ): DayActivityRead {
        val client = client()
            // Unavailable client: every requested day/metric is "failed", so
            // the engine keeps prior imports and prunes nothing.
            ?: return DayActivityRead(
                emptyMap(),
                days.map { it.toString() }.toSet(),
                metrics,
            )
        if (metrics.isEmpty() || days.isEmpty()) return DayActivityRead(emptyMap())
        // Only the aggregates of the requested metrics, in table order; the
        // same rows read the response back.
        val requestedAggregates = dayAggregates.filter {
            it.aggregateMetric != null && it.metric in metrics
        }
        val aggregateMetrics = requestedAggregates.mapNotNull { it.aggregateMetric }.toSet()
        val failedDays = ConcurrentHashMap.newKeySet<String>()
        val failedMetrics = ConcurrentHashMap.newKeySet<MetricKind>()
        // One aggregate round-trip per day is the API shape; issuing them with
        // bounded concurrency keeps a 30-day sync (or a 365-day deep import)
        // from serializing hundreds of binder calls without ever flooding
        // Health Connect with a parallel-call burst.
        val semaphore = Semaphore(AGGREGATE_CONCURRENCY)
        val byDay = coroutineScope {
            days.map { day ->
                async {
                    semaphore.withPermit {
                        val start = day.atStartOfDay(zone).toInstant()
                        val end = day.plusDays(1).atStartOfDay(zone).toInstant()
                        var activity = DayActivity()
                        if (aggregateMetrics.isNotEmpty()) {
                            // Quota/service failures abort the whole pass —
                            // never swallow what must trigger a backoff; the
                            // helper only converts an ordinary failure to null.
                            val aggregate = hcRead("Health Connect day aggregate failed for $day") {
                                client.aggregate(
                                    AggregateRequest(
                                        metrics = aggregateMetrics,
                                        timeRangeFilter = TimeRangeFilter.between(start, end),
                                    ),
                                )
                            }
                            if (aggregate == null) {
                                failedDays += day.toString()
                            } else {
                                for (entry in requestedAggregates) {
                                    activity = entry.withValue(activity, entry.extract(aggregate))
                                }
                            }
                        }
                        day.toString() to activity
                    }
                }
            }.awaitAll().toMap()
        }

        val merged = byDay.toMutableMap()

        // One loop per record-read metric: the bucket, the window offset and the
        // failure bookkeeping come from the table, only the fold is per metric.
        for (binding in dayRecordBindings) {
            if (binding.metric !in metrics) continue
            val since = days.first().atStartOfDay(zone).toInstant() - binding.sinceOffset
            val records = binding.readRecords(client, since)
            if (records == null) {
                failedMetrics += binding.metric
                continue
            }
            // Grouped per day before folding: strength minutes are the union of
            // a day's sessions, not a sum over them.
            for ((day, dayRecords) in records.groupBy { binding.dayOf(it, zone) }) {
                val key = day.toString()
                binding.fold(merged[key], dayRecords)?.let { merged[key] = it }
            }
        }

        return DayActivityRead(merged, failedDays.toSet(), failedMetrics.toSet())
    }

    override suspend fun readHydrationMl(days: List<LocalDate>, zone: ZoneId): Map<String, Long>? {
        // Null (not empty) on failure: the importer keeps previously imported
        // entries instead of reading "read failed" as "sources disappeared".
        val client = client() ?: return null
        if (days.isEmpty()) return emptyMap()
        val start = days.first().atStartOfDay(zone).toInstant()
        val end = days.last().plusDays(1).atStartOfDay(zone).toInstant()
        val records = readAllRecords(
            client,
            HydrationRecord::class,
            TimeRangeFilter.between(start, end),
            "Health Connect hydration read failed",
        ) ?: return null
        // Frank's own exports must not come back: they would double-count the
        // water the user already logged here.
        val sums = mutableMapOf<String, Long>()
        for (record in records) {
            if (record.metadata.dataOrigin.packageName == context.packageName) continue
            val ml = record.volume.inMilliliters.toLong()
            if (ml <= 0) continue
            val day = record.startTime.atZone(zone).toLocalDate().toString()
            sums[day] = (sums[day] ?: 0L) + ml
        }
        return sums
    }

    override suspend fun readPeriodStarts(since: Instant, zone: ZoneId): List<String>? {
        val client = client() ?: return null
        val records = readAllRecords(
            client,
            MenstruationPeriodRecord::class,
            TimeRangeFilter.after(since),
            "Health Connect period read failed",
        ) ?: return null
        return records.map { it.startTime.atZone(zone).toLocalDate().toString() }
            .distinct().sorted()
    }

    /** Flow intensity names as stored in the cycle log. The platform ints are
     *  the MenstruationFlowRecord contract values. */
    private fun flowName(flow: Int): String? = when (flow) {
        MenstruationFlowRecord.FLOW_LIGHT -> "light"
        MenstruationFlowRecord.FLOW_MEDIUM -> "medium"
        MenstruationFlowRecord.FLOW_HEAVY -> "heavy"
        else -> null
    }

    override suspend fun readMenstrualFlow(since: Instant, zone: ZoneId): List<String>? {
        val client = client() ?: return null
        val records = readAllRecords(
            client,
            MenstruationFlowRecord::class,
            TimeRangeFilter.after(since),
            "Health Connect menstrual flow read failed",
        ) ?: return null
        return records.mapNotNull { record ->
            flowName(record.flow)?.let { level ->
                record.time.atZone(zone).toLocalDate().toString() + "|" + level
            }
        }.distinct().sorted()
    }

    override suspend fun readBodySamples(
        since: Instant,
        metrics: Set<MetricKind>
    ): List<BodySample>? {
        // Null (not empty) on failure: the importer keeps previously imported
        // entries and prunes nothing, instead of reading "read failed" as
        // "sources disappeared". ANY failed record-type read fails the whole
        // call — a partial universe must never look authoritative.
        val client = client() ?: return null
        if (metrics.isEmpty()) return emptyList()
        val samples = mutableListOf<BodySample>()
        for (binding in sampleBindings) {
            if (binding.metrics.none { it in metrics }) continue
            val read = binding.read(client, since) ?: return null
            // Only the requested metrics, so a blood-pressure pair imports
            // just the side the user enabled.
            samples += read.filter { it.metric in metrics }
        }
        return samples
    }

    /** One entry per body-sample record family; [SampleBinding.read] maps
     *  through [samplesFrom], the one record -> [BodySample] mapper. */
    private val sampleBindings = listOf(
        sampleBinding(setOf(MetricKind.WEIGHT), "weight", WeightRecord::class),
        sampleBinding(setOf(MetricKind.BODY_FAT), "body fat", BodyFatRecord::class),
        sampleBinding(setOf(MetricKind.BLOOD_GLUCOSE), "blood glucose", BloodGlucoseRecord::class),
        sampleBinding(
            setOf(MetricKind.SYSTOLIC_BP, MetricKind.DIASTOLIC_BP),
            "blood pressure",
            BloodPressureRecord::class,
        ),
        sampleBinding(
            setOf(MetricKind.OXYGEN_SATURATION),
            "blood oxygen",
            OxygenSaturationRecord::class,
        ),
        sampleBinding(
            setOf(MetricKind.RESPIRATORY_RATE),
            "respiratory rate",
            RespiratoryRateRecord::class,
        ),
        sampleBinding(
            setOf(MetricKind.BODY_TEMPERATURE),
            "body temperature",
            BodyTemperatureRecord::class,
        ),
    )

    private fun <T : Record> sampleBinding(
        metrics: Set<MetricKind>,
        label: String,
        recordType: KClass<T>,
    ) = SampleBinding(metrics, label) { client, since ->
        readMetricSamples(client, recordType, since, label) { samplesFrom(it) }
    }

    /** Reads one record type since [since] and maps it to [BodySample]s with
     *  the origin guard applied; null = the read failed, which fails the
     *  whole [readBodySamples] call. */
    private suspend fun <T : Record> readMetricSamples(
        client: HealthConnectClient,
        recordType: KClass<T>,
        since: Instant,
        name: String,
        transform: (T) -> List<BodySample>,
    ): List<BodySample>? {
        val records = readAllRecords(
            client,
            recordType,
            TimeRangeFilter.after(since),
            "Health Connect $name read failed",
        ) ?: return null
        // Frank's own exports must not come back: they would feed the
        // importer its own records as if a wearable had written them.
        return records.flatMap { record ->
            if (record.metadata.dataOrigin.packageName == context.packageName) {
                emptyList()
            } else {
                transform(record)
            }
        }
    }

    override suspend fun readLatestHeightCm(): Double? {
        val client = client() ?: return null
        val records = readAllRecords(
            client,
            HeightRecord::class,
            TimeRangeFilter.after(Instant.EPOCH),
            "Health Connect height read failed",
        ) ?: return null
        return records.maxByOrNull { it.time }?.height?.inMeters?.times(100.0)
    }

    override suspend fun consumeChanges(
        previous: ChangeTokens?,
        zone: ZoneId,
        granted: Set<String>,
    ): SyncChanges? {
        val client = client() ?: return null
        val sampleTypes = grantedTypes(BODY_RECORD_TYPES, granted)
        val dayTypes = grantedTypes(DAY_RECORD_TYPES, granted)
        val hydrationTypes = grantedTypes(HYDRATION_RECORD_TYPES, granted)

        val samples = mutableListOf<BodySample>()
        val sampleDeletions = mutableSetOf<String>()
        val dayDays = mutableSetOf<LocalDate>()
        val hydrationDays = mutableSetOf<LocalDate>()
        var dayResync = false
        var hydrationResync = false
        var samplesResync = false

        // SAMPLES group: upserts import by record id, deletions carry the id.
        val samplesToken: String?
        if (sampleTypes.isEmpty()) {
            samplesToken = null
        } else {
            val token = previous?.samples
            val page = if (token == null) null else readChanges(client, token)
            if (token == null || page == null) {
                // Bootstrap (no token yet) or a failed/expired one: this group
                // must re-read its window authoritatively before resuming.
                samplesToken = freshToken(client, sampleTypes)
                samplesResync = true
            } else {
                samplesToken = page.first
                for (change in page.second) {
                    when (change) {
                        is DeletionChange -> sampleDeletions += change.recordId
                        is UpsertionChange -> {
                            val record = change.record
                            // Frank's own exports must not come back.
                            if (record.metadata.dataOrigin.packageName == context.packageName) {
                                continue
                            }
                            samples += samplesFrom(record)
                        }
                    }
                }
            }
        }

        // DAY group: upserts translate to the local days they touch; a
        // deletion carries no type or time, so no day can be derived from it —
        // the group falls back to a full window re-read.
        val dayToken: String?
        if (dayTypes.isEmpty()) {
            dayToken = null
        } else {
            val token = previous?.day
            val page = if (token == null) null else readChanges(client, token)
            if (token == null || page == null) {
                dayToken = freshToken(client, dayTypes)
                dayResync = true
            } else {
                dayToken = page.first
                for (change in page.second) {
                    when (change) {
                        is DeletionChange -> dayResync = true
                        is UpsertionChange -> dayDays += affectedDaysOf(change.record, zone)
                    }
                }
            }
        }

        // HYDRATION group: per-day sums, same shape as DAY.
        val hydrationToken: String?
        if (hydrationTypes.isEmpty()) {
            hydrationToken = null
        } else {
            val token = previous?.hydration
            val page = if (token == null) null else readChanges(client, token)
            if (token == null || page == null) {
                hydrationToken = freshToken(client, hydrationTypes)
                hydrationResync = true
            } else {
                hydrationToken = page.first
                for (change in page.second) {
                    when (change) {
                        is DeletionChange -> hydrationResync = true
                        is UpsertionChange -> hydrationDays += affectedDaysOf(change.record, zone)
                    }
                }
            }
        }

        return SyncChanges(
            samples = samples,
            sampleDeletions = sampleDeletions,
            dayDays = dayDays,
            hydrationDays = hydrationDays,
            dayResync = dayResync,
            hydrationResync = hydrationResync,
            samplesResync = samplesResync,
            tokens = ChangeTokens(dayToken, samplesToken, hydrationToken),
        )
    }

    /** Paginated getChanges over one group token: the changes plus the next
     *  token, or null when the token expired or the read failed — the caller
     *  re-reads its window and rebuilds. Rethrows CancellationException and
     *  quota/service IllegalStateExceptions instead of swallowing them. */
    private suspend fun readChanges(
        client: HealthConnectClient,
        token: String,
    ): Pair<String, List<Change>>? {
        val changes = mutableListOf<Change>()
        var current = token
        while (true) {
            val response = hcRead("Health Connect change read failed") {
                client.getChanges(current)
            } ?: return null
            if (response.changesTokenExpired) return null
            changes += response.changes
            if (!response.hasMore) return response.nextChangesToken to changes
            current = response.nextChangesToken
        }
    }

    /** A fresh changes token for one group's granted types; null (logged)
     *  when the request failed, rethrown when it signals quota/service
     *  trouble. */
    private suspend fun freshToken(
        client: HealthConnectClient,
        types: Set<KClass<out Record>>,
    ): String? = hcRead("Health Connect change token request failed") {
        client.getChangesToken(ChangesTokenRequest(recordTypes = types))
    }

    /** Local days an upserted record can influence: every day an interval
     *  record overlaps, or the record instant's day for point records. A
     *  rogue months-spanning record is capped so one change cannot flood the
     *  fast path — the engine clamps to its window anyway. */
    private fun affectedDaysOf(record: Record, zone: ZoneId): Set<LocalDate> = when (record) {
        is StepsRecord -> daysBetween(record.startTime, record.endTime, zone)
        is ExerciseSessionRecord -> daysBetween(record.startTime, record.endTime, zone)
        is ActiveCaloriesBurnedRecord -> daysBetween(record.startTime, record.endTime, zone)
        is TotalCaloriesBurnedRecord -> daysBetween(record.startTime, record.endTime, zone)
        is DistanceRecord -> daysBetween(record.startTime, record.endTime, zone)
        is FloorsClimbedRecord -> daysBetween(record.startTime, record.endTime, zone)
        is HeartRateRecord -> daysBetween(record.startTime, record.endTime, zone)
        is SleepSessionRecord -> daysBetween(record.startTime, record.endTime, zone)
        is HydrationRecord -> daysBetween(record.startTime, record.endTime, zone)
        is BasalMetabolicRateRecord -> setOf(record.time.atZone(zone).toLocalDate())
        is RestingHeartRateRecord -> setOf(record.time.atZone(zone).toLocalDate())
        is Vo2MaxRecord -> setOf(record.time.atZone(zone).toLocalDate())
        is HeartRateVariabilityRmssdRecord -> setOf(record.time.atZone(zone).toLocalDate())
        else -> emptySet()
    }

    private fun daysBetween(start: Instant, end: Instant, zone: ZoneId): Set<LocalDate> {
        if (end <= start) return setOf(start.atZone(zone).toLocalDate())
        val days = mutableSetOf<LocalDate>()
        var day = start.atZone(zone).toLocalDate()
        val last = end.atZone(zone).toLocalDate()
        while (!day.isAfter(last) && days.size < 370) {
            days += day
            day = day.plusDays(1)
        }
        return days
    }

    /** Maps upserted sample records to Frank's canonical [BodySample]s; empty
     *  for records outside the sample families (the DAY group maps those to
     *  affected days instead). */
    private fun samplesFrom(record: Record): List<BodySample> = when (record) {
        is WeightRecord -> listOf(
            BodySample(
                MetricKind.WEIGHT,
                record.weight.inKilograms * 1000.0,
                record.time.toString(),
                record.metadata.id,
            )
        )
        is BodyFatRecord -> listOf(
            // Canonical unit is permille; Health Connect reports percent.
            BodySample(
                MetricKind.BODY_FAT,
                record.percentage.value * 10.0,
                record.time.toString(),
                record.metadata.id,
            )
        )
        is BloodGlucoseRecord -> listOf(
            BodySample(
                MetricKind.BLOOD_GLUCOSE,
                record.level.inMillimolesPerLiter,
                record.time.toString(),
                record.metadata.id,
            )
        )
        is BloodPressureRecord -> buildList {
            // One record, two numbers: both share the record id, so the
            // reading stays a pair through imports and deletions.
            add(
                BodySample(
                    MetricKind.SYSTOLIC_BP,
                    record.systolic.inMillimetersOfMercury,
                    record.time.toString(),
                    record.metadata.id,
                )
            )
            add(
                BodySample(
                    MetricKind.DIASTOLIC_BP,
                    record.diastolic.inMillimetersOfMercury,
                    record.time.toString(),
                    record.metadata.id,
                )
            )
        }
        is OxygenSaturationRecord -> listOf(
            BodySample(
                MetricKind.OXYGEN_SATURATION,
                record.percentage.value,
                record.time.toString(),
                record.metadata.id,
            )
        )
        is RespiratoryRateRecord -> listOf(
            BodySample(
                MetricKind.RESPIRATORY_RATE,
                record.rate,
                record.time.toString(),
                record.metadata.id,
            )
        )
        is BodyTemperatureRecord -> listOf(
            BodySample(
                MetricKind.BODY_TEMPERATURE,
                record.temperature.inCelsius,
                record.time.toString(),
                record.metadata.id,
            )
        )
        else -> emptyList()
    }
}

/** Total minutes covered by strength sessions with overlaps and containment
 *  merged: a watch writing both a generic and a strength-typed session for the
 *  same workout must not count the minutes twice (a doubled sum past the
 *  catalog's 1440-min cap would drop the whole day instead). */
internal fun mergedStrengthMinutes(sessions: List<Pair<Instant, Instant>>): Long =
    mergedIntervalMinutes(sessions).coerceIn(0L, Duration.ofDays(1).toMinutes())
