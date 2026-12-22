package app.frank.healthconnect

import app.frank.nutrition.MetricKind

/** How far back the import reads on every pass: the coach's trend engine
 *  needs 28 days, so 30 covers it with headroom. */
const val HEALTH_CONNECT_SYNC_DAYS = 30

/** One-time deep backfill on the first sync after a grant: the whole readable
 *  history. Maintenance passes then stay [HEALTH_CONNECT_SYNC_DAYS] wide. */
const val HEALTH_CONNECT_BACKFILL_DAYS = 365

/** What the first read-capable pass after a grant may read, and whether it may
 *  latch the one-time backfill as done. A pass clamps to
 *  [HEALTH_CONNECT_SYNC_DAYS] without the opt-in history permission and must not
 *  latch: Health Connect rejects reads older than 30 days without it, and the
 *  permission can still be granted later in Health Connect's own settings, at
 *  which point the next pass earns the full read. */
internal class BackfillPlan(val days: Int, val latchBackfill: Boolean)

internal fun backfillPlan(historyImported: Boolean, historyGranted: Boolean): BackfillPlan =
    when {
        historyImported -> BackfillPlan(HEALTH_CONNECT_SYNC_DAYS, latchBackfill = false)
        historyGranted -> BackfillPlan(HEALTH_CONNECT_BACKFILL_DAYS, latchBackfill = true)
        else -> BackfillPlan(HEALTH_CONNECT_SYNC_DAYS, latchBackfill = false)
    }

/** How far back the export pushes meals/water/weight into Health Connect. Keeps the
 *  client-record ledger bounded; older history stays Frank-local. */
const val HEALTH_CONNECT_EXPORT_DAYS = 365L

/** How far back cycle period starts are kept for the phase estimate. */
const val CYCLE_LOOKBACK_DAYS = 365L

/** How far back menstrual-flow entries are kept for the cycle context. */
const val CYCLE_FLOW_LOOKBACK_DAYS = 30L

/** Sanity cap on imported external water per day (about 50 litres). */
const val MAX_HYDRATION_ML_PER_DAY = 50_000L

/** Every Frank record exported to Health Connect carries one of these client
 *  record-id prefixes, so upserts are idempotent and deletions target only
 *  Frank-owned records. */
const val EXPORT_WEIGHT_PREFIX = "frank:w:"
const val EXPORT_WATER_PREFIX = "frank:water:"
const val EXPORT_MEAL_PREFIX = "frank:meal:"
const val EXPORT_BODY_FAT_PREFIX = "frank:bodyfat:"

/** The metric kinds Health Connect provides, each with the read permission its
 *  record type needs. The strings must match the manifest permissions;
 *  HealthConnectManifestTest cross-checks them against the SDK. */
object HealthConnectTypes {
    /** Per-day aggregate metrics (steps, sleep, exercise…). Strength minutes
     *  share the exercise permission with active minutes: both come from the
     *  same record type, read two different ways. The all-day heart-rate
     *  aggregates (avg/max/min) share the heart-rate read with nothing else. */
    val day: Map<MetricKind, String> = mapOf(
        MetricKind.STEPS to "android.permission.health.READ_STEPS",
        MetricKind.SLEEP_MINUTES to "android.permission.health.READ_SLEEP",
        MetricKind.ACTIVE_MINUTES to "android.permission.health.READ_EXERCISE",
        MetricKind.ACTIVE_CALORIES to "android.permission.health.READ_ACTIVE_CALORIES_BURNED",
        MetricKind.RESTING_HR to "android.permission.health.READ_RESTING_HEART_RATE",
        MetricKind.STRENGTH_MINUTES to "android.permission.health.READ_EXERCISE",
        MetricKind.TOTAL_CALORIES to "android.permission.health.READ_TOTAL_CALORIES_BURNED",
        MetricKind.VO2_MAX to "android.permission.health.READ_VO2_MAX",
        MetricKind.HRV_RMSSD to "android.permission.health.READ_HEART_RATE_VARIABILITY",
        MetricKind.BASAL_METABOLIC_RATE to "android.permission.health.READ_BASAL_METABOLIC_RATE",
        MetricKind.DISTANCE to "android.permission.health.READ_DISTANCE",
        MetricKind.FLOORS_CLIMBED to "android.permission.health.READ_FLOORS_CLIMBED",
        MetricKind.HEART_RATE_AVG to "android.permission.health.READ_HEART_RATE",
        MetricKind.HEART_RATE_MAX to "android.permission.health.READ_HEART_RATE",
        MetricKind.HEART_RATE_MIN to "android.permission.health.READ_HEART_RATE",
    )

    /** Point-in-time body samples keyed by the Health Connect record id. The
     *  waist has no record type in connect-client 1.1.0, so it stays
     *  manual-entry only. Systolic and diastolic pressure share one record —
     *  they import as two samples with the same record id. */
    val samples: Map<MetricKind, String> = mapOf(
        MetricKind.WEIGHT to "android.permission.health.READ_WEIGHT",
        MetricKind.BODY_FAT to "android.permission.health.READ_BODY_FAT",
        MetricKind.BLOOD_GLUCOSE to "android.permission.health.READ_BLOOD_GLUCOSE",
        MetricKind.SYSTOLIC_BP to "android.permission.health.READ_BLOOD_PRESSURE",
        MetricKind.DIASTOLIC_BP to "android.permission.health.READ_BLOOD_PRESSURE",
        MetricKind.OXYGEN_SATURATION to "android.permission.health.READ_OXYGEN_SATURATION",
        MetricKind.RESPIRATORY_RATE to "android.permission.health.READ_RESPIRATORY_RATE",
        MetricKind.BODY_TEMPERATURE to "android.permission.health.READ_BODY_TEMPERATURE",
    )

    const val HEIGHT = "android.permission.health.READ_HEIGHT"

    /** Water drunk in other apps: imported into Frank's water log. */
    const val HYDRATION_READ = "android.permission.health.READ_HYDRATION"

    /** Opt-in history depth: without it Health Connect rejects reads of other
     *  apps' data recorded more than 30 days before the grant. Deliberately
     *  NOT part of [read] — the standard permission sheets never ask for it;
     *  the automatic first-grant backfill honours it when the user granted it
     *  from Health Connect's own settings. One platform permission covers the
     *  whole read scope. */
    const val HISTORY_READ = "android.permission.health.READ_HEALTH_DATA_HISTORY"

    /** Period starts AND flow intensity for the opt-in cycle-phase context.
     *  Deliberately NOT part of [read]: the standard permission sheets never
     *  ask for it — only the cycle toggle's own request does, so the feature
     *  stays opt-in. One platform permission covers both record types. */
    const val MENSTRUATION_READ = "android.permission.health.READ_MENSTRUATION"

    /** Read permissions the standard request sheets ask for. */
    val read: Set<String> = (day.values + samples.values + HEIGHT +
        HYDRATION_READ).toSet()

    /** Every read permission the app can ever ask for, including the opt-in
     *  cycle record; the "everything granted" default of [HealthConnectSync.sync]. */
    val allRead: Set<String> = read + MENSTRUATION_READ

    val write: Set<String> = setOf(
        "android.permission.health.WRITE_WEIGHT",
        "android.permission.health.WRITE_HYDRATION",
        "android.permission.health.WRITE_NUTRITION",
        "android.permission.health.WRITE_BODY_FAT",
    )
}
