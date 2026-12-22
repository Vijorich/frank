package app.frank.nutrition

import androidx.annotation.StringRes
import app.frank.R


enum class MetricKind {
    WEIGHT,
    WAIST,
    HIP,
    BODY_FAT,
    BODY_WATER,
    MUSCLE_MASS,
    BONE_MASS,
    VISCERAL_LEVEL,
    WRIST,
    NECK,
    CHEST,
    ARM,
    THIGH,
    STEPS,
    SLEEP_MINUTES,
    ACTIVE_MINUTES,
    ACTIVE_CALORIES,
    RESTING_HR,
    STRENGTH_MINUTES,
    TOTAL_CALORIES,
    VO2_MAX,
    HRV_RMSSD,
    BLOOD_GLUCOSE,
    SYSTOLIC_BP,
    DIASTOLIC_BP,
    OXYGEN_SATURATION,
    RESPIRATORY_RATE,
    BODY_TEMPERATURE,
    BASAL_METABOLIC_RATE,
    DISTANCE,
    FLOORS_CLIMBED,
    HEART_RATE_AVG,
    HEART_RATE_MAX,
    HEART_RATE_MIN,
}

enum class MetricChartKind {
    TREND_LINE,
    DAILY_COLUMNS,
    NIGHT_DOTS,
}

/** Where a metric's values come from. The kind lists derived below ask this one
 *  question, so a new kind is classified once instead of being restated in the
 *  activity list, the trackable list, the tool enums and the journal filter. */
enum class MetricOrigin {
    /** Logged by hand: body weight and the body measurements. */
    MANUAL,

    /** Per-day Health Connect activity imports (totals, rate readings, daily burn). */
    HC_ACTIVITY,

    /** Health Connect vital-sign imports: they join the journal and the body
     *  listing, but they are not part of the daily activity summary. */
    HC_VITAL,
}

enum class CanonicalUnit {
    GRAMS,

    MILLIMETERS,

    PERMILLE,

    COUNT,

    MINUTES,

    KCAL,

    BPM,

    /** Heart-rate variability RMSSD in milliseconds. */
    MILLISECONDS,

    /** Maximal oxygen uptake in ml/kg/min. */
    VO2,

    /** Point percentage values (blood oxygen saturation). */
    PERCENT,

    /** Blood glucose in millimoles per litre. */
    MMOL_PER_L,

    /** Blood pressure in millimetres of mercury. */
    MMHG,

    /** Respiratory rate in breaths per minute. */
    BRPM,

    /** Distance covered in kilometres. */
    KILOMETERS,

    /** Body temperature in degrees Celsius. */
    CELSIUS,
}

data class MetricSpec(
    val kind: MetricKind,
    val origin: MetricOrigin,
    val unit: CanonicalUnit,
    val step: Double,
    val minValue: Double,
    val maxValue: Double,
    @StringRes val labelRes: Int,
    val englishName: String,
    @StringRes val infoWhatRes: Int,
    @StringRes val infoHighRes: Int,
    @StringRes val infoLowRes: Int,
    @StringRes val infoSourceRes: Int,
    @StringRes val infoNormRes: Int? = null,
    val chartKind: MetricChartKind = MetricChartKind.TREND_LINE,
    val healthyBand: ClosedFloatingPointRange<Double>? = null,
) {
    fun isValidValue(value: Double): Boolean =
        value.isFinite() && value >= minValue && value <= maxValue &&
            (unit != CanonicalUnit.COUNT || value % 1.0 == 0.0)
}

object MeasurementCatalog {
    val all: List<MetricSpec> = listOf(
        MetricSpec(
            MetricKind.WEIGHT,
            MetricOrigin.MANUAL,
            CanonicalUnit.GRAMS,
            100.0,
            MIN_PLAUSIBLE_WEIGHT_G,
            MAX_PLAUSIBLE_WEIGHT_G,
            R.string.weight_title,
            "Weight",
            R.string.metric_info_what_weight,
            R.string.metric_info_high_weight,
            R.string.metric_info_low_weight,
            R.string.info_source_who,
            R.string.metric_info_norm_weight
        ),
        MetricSpec(
            MetricKind.WAIST,
            MetricOrigin.MANUAL,
            CanonicalUnit.MILLIMETERS,
            5.0,
            400.0,
            2_500.0,
            R.string.metric_waist,
            "Waist",
            R.string.metric_info_what_waist,
            R.string.metric_info_high_waist,
            R.string.metric_info_low_waist,
            R.string.info_source_nice,
            R.string.metric_info_norm_waist
        ),
        MetricSpec(
            MetricKind.HIP,
            MetricOrigin.MANUAL,
            CanonicalUnit.MILLIMETERS,
            5.0,
            500.0,
            3_000.0,
            R.string.metric_hip,
            "Hip",
            R.string.metric_info_what_hip,
            R.string.metric_info_high_hip,
            R.string.metric_info_low_hip,
            R.string.info_source_who,
            R.string.metric_info_norm_hip
        ),
        MetricSpec(
            MetricKind.BODY_FAT,
            MetricOrigin.MANUAL,
            CanonicalUnit.PERMILLE,
            1.0,
            20.0,
            700.0,
            R.string.metric_body_fat,
            "Body fat",
            R.string.metric_info_what_body_fat,
            R.string.metric_info_high_body_fat,
            R.string.metric_info_low_body_fat,
            R.string.info_source_ace,
            R.string.metric_info_norm_body_fat
        ),
        MetricSpec(
            MetricKind.BODY_WATER,
            MetricOrigin.MANUAL,
            CanonicalUnit.PERMILLE,
            1.0,
            200.0,
            800.0,
            R.string.metric_body_water,
            "Body water",
            R.string.metric_info_what_body_water,
            R.string.metric_info_high_body_water,
            R.string.metric_info_low_body_water,
            R.string.info_source_mayo
        ),
        MetricSpec(
            MetricKind.MUSCLE_MASS,
            MetricOrigin.MANUAL,
            CanonicalUnit.GRAMS,
            100.0,
            10_000.0,
            100_000.0,
            R.string.metric_muscle_mass,
            "Muscle mass",
            R.string.metric_info_what_muscle_mass,
            R.string.metric_info_high_muscle_mass,
            R.string.metric_info_low_muscle_mass,
            R.string.info_source_nih_niams
        ),
        MetricSpec(
            MetricKind.BONE_MASS,
            MetricOrigin.MANUAL,
            CanonicalUnit.GRAMS,
            100.0,
            1_000.0,
            10_000.0,
            R.string.metric_bone_mass,
            "Bone mass",
            R.string.metric_info_what_bone_mass,
            R.string.metric_info_high_bone_mass,
            R.string.metric_info_low_bone_mass,
            R.string.info_source_nih_niams
        ),
        MetricSpec(
            MetricKind.VISCERAL_LEVEL,
            MetricOrigin.MANUAL,
            CanonicalUnit.COUNT,
            1.0,
            1.0,
            59.0,
            R.string.metric_visceral_level,
            "Visceral level",
            R.string.metric_info_what_visceral_level,
            R.string.metric_info_high_visceral_level,
            R.string.metric_info_low_visceral_level,
            R.string.info_source_mayo
        ),
        MetricSpec(
            MetricKind.WRIST,
            MetricOrigin.MANUAL,
            CanonicalUnit.MILLIMETERS,
            5.0,
            100.0,
            300.0,
            R.string.metric_wrist,
            "Wrist",
            R.string.metric_info_what_wrist,
            R.string.metric_info_high_wrist,
            R.string.metric_info_low_wrist,
            R.string.info_source_nih
        ),
        MetricSpec(
            MetricKind.NECK,
            MetricOrigin.MANUAL,
            CanonicalUnit.MILLIMETERS,
            5.0,
            200.0,
            700.0,
            R.string.metric_neck,
            "Neck",
            R.string.metric_info_what_neck,
            R.string.metric_info_high_neck,
            R.string.metric_info_low_neck,
            R.string.info_source_nih_nhlbi
        ),
        MetricSpec(
            MetricKind.CHEST,
            MetricOrigin.MANUAL,
            CanonicalUnit.MILLIMETERS,
            5.0,
            500.0,
            2_000.0,
            R.string.metric_chest,
            "Chest",
            R.string.metric_info_what_chest,
            R.string.metric_info_high_chest,
            R.string.metric_info_low_chest,
            R.string.info_source_cdc
        ),
        MetricSpec(
            MetricKind.ARM,
            MetricOrigin.MANUAL,
            CanonicalUnit.MILLIMETERS,
            5.0,
            150.0,
            700.0,
            R.string.metric_arm,
            "Arm",
            R.string.metric_info_what_arm,
            R.string.metric_info_high_arm,
            R.string.metric_info_low_arm,
            R.string.info_source_who
        ),
        MetricSpec(
            MetricKind.THIGH,
            MetricOrigin.MANUAL,
            CanonicalUnit.MILLIMETERS,
            5.0,
            300.0,
            1_200.0,
            R.string.metric_thigh,
            "Thigh",
            R.string.metric_info_what_thigh,
            R.string.metric_info_high_thigh,
            R.string.metric_info_low_thigh,
            R.string.info_source_cdc
        ),
        MetricSpec(
            MetricKind.STEPS,
            MetricOrigin.HC_ACTIVITY,
            CanonicalUnit.COUNT,
            100.0,
            0.0,
            150_000.0,
            R.string.metric_steps,
            "Steps",
            R.string.metric_info_what_steps,
            R.string.metric_info_high_steps,
            R.string.metric_info_low_steps,
            R.string.info_source_health_connect,
            chartKind = MetricChartKind.DAILY_COLUMNS,
        ),
        MetricSpec(
            MetricKind.SLEEP_MINUTES,
            MetricOrigin.HC_ACTIVITY,
            CanonicalUnit.MINUTES,
            5.0,
            0.0,
            1_440.0,
            R.string.metric_sleep,
            "Sleep",
            R.string.metric_info_what_sleep,
            R.string.metric_info_high_sleep,
            R.string.metric_info_low_sleep,
            R.string.info_source_health_connect,
            chartKind = MetricChartKind.NIGHT_DOTS,
            healthyBand = 420.0..540.0,
        ),
        MetricSpec(
            MetricKind.ACTIVE_MINUTES,
            MetricOrigin.HC_ACTIVITY,
            CanonicalUnit.MINUTES,
            5.0,
            0.0,
            1_440.0,
            R.string.metric_active_minutes,
            "Active minutes",
            R.string.metric_info_what_active_minutes,
            R.string.metric_info_high_active_minutes,
            R.string.metric_info_low_active_minutes,
            R.string.info_source_health_connect,
            chartKind = MetricChartKind.DAILY_COLUMNS,
        ),
        MetricSpec(
            MetricKind.ACTIVE_CALORIES,
            MetricOrigin.HC_ACTIVITY,
            CanonicalUnit.KCAL,
            10.0,
            0.0,
            10_000.0,
            R.string.metric_active_calories,
            "Active calories",
            R.string.metric_info_what_active_calories,
            R.string.metric_info_high_active_calories,
            R.string.metric_info_low_active_calories,
            R.string.info_source_health_connect,
            chartKind = MetricChartKind.DAILY_COLUMNS,
        ),
        MetricSpec(
            MetricKind.RESTING_HR,
            MetricOrigin.HC_ACTIVITY,
            CanonicalUnit.BPM,
            1.0,
            25.0,
            150.0,
            R.string.metric_resting_hr,
            "Resting heart rate",
            R.string.metric_info_what_resting_hr,
            R.string.metric_info_high_resting_hr,
            R.string.metric_info_low_resting_hr,
            R.string.info_source_health_connect
        ),
        MetricSpec(
            MetricKind.STRENGTH_MINUTES,
            MetricOrigin.HC_ACTIVITY,
            CanonicalUnit.MINUTES,
            5.0,
            0.0,
            1_440.0,
            R.string.metric_strength_minutes,
            "Strength minutes",
            R.string.metric_info_what_strength_minutes,
            R.string.metric_info_high_strength_minutes,
            R.string.metric_info_low_strength_minutes,
            R.string.info_source_health_connect,
            chartKind = MetricChartKind.DAILY_COLUMNS,
        ),
        MetricSpec(
            MetricKind.TOTAL_CALORIES,
            MetricOrigin.HC_ACTIVITY,
            CanonicalUnit.KCAL,
            10.0,
            0.0,
            15_000.0,
            R.string.metric_total_calories,
            "Total calories burned",
            R.string.metric_info_what_total_calories,
            R.string.metric_info_high_total_calories,
            R.string.metric_info_low_total_calories,
            R.string.info_source_health_connect,
            chartKind = MetricChartKind.DAILY_COLUMNS,
        ),
        MetricSpec(
            MetricKind.VO2_MAX,
            MetricOrigin.HC_ACTIVITY,
            CanonicalUnit.VO2,
            0.5,
            10.0,
            95.0,
            R.string.metric_vo2_max,
            "VO2 max",
            R.string.metric_info_what_vo2_max,
            R.string.metric_info_high_vo2_max,
            R.string.metric_info_low_vo2_max,
            R.string.info_source_health_connect
        ),
        MetricSpec(
            MetricKind.HRV_RMSSD,
            MetricOrigin.HC_ACTIVITY,
            CanonicalUnit.MILLISECONDS,
            1.0,
            5.0,
            500.0,
            R.string.metric_hrv_rmssd,
            "HRV (RMSSD)",
            R.string.metric_info_what_hrv_rmssd,
            R.string.metric_info_high_hrv_rmssd,
            R.string.metric_info_low_hrv_rmssd,
            R.string.info_source_health_connect
        ),
        MetricSpec(
            MetricKind.BLOOD_GLUCOSE,
            MetricOrigin.HC_VITAL,
            CanonicalUnit.MMOL_PER_L,
            0.1,
            1.0,
            35.0,
            R.string.metric_blood_glucose,
            "Blood glucose",
            R.string.metric_info_what_blood_glucose,
            R.string.metric_info_high_blood_glucose,
            R.string.metric_info_low_blood_glucose,
            R.string.info_source_health_connect,
            chartKind = MetricChartKind.TREND_LINE,
        ),
        MetricSpec(
            MetricKind.SYSTOLIC_BP,
            MetricOrigin.HC_VITAL,
            CanonicalUnit.MMHG,
            1.0,
            60.0,
            300.0,
            R.string.metric_systolic_bp,
            "Systolic BP",
            R.string.metric_info_what_systolic_bp,
            R.string.metric_info_high_systolic_bp,
            R.string.metric_info_low_systolic_bp,
            R.string.info_source_health_connect
        ),
        MetricSpec(
            MetricKind.DIASTOLIC_BP,
            MetricOrigin.HC_VITAL,
            CanonicalUnit.MMHG,
            1.0,
            30.0,
            200.0,
            R.string.metric_diastolic_bp,
            "Diastolic BP",
            R.string.metric_info_what_diastolic_bp,
            R.string.metric_info_high_diastolic_bp,
            R.string.metric_info_low_diastolic_bp,
            R.string.info_source_health_connect
        ),
        MetricSpec(
            MetricKind.OXYGEN_SATURATION,
            MetricOrigin.HC_VITAL,
            CanonicalUnit.PERCENT,
            1.0,
            50.0,
            100.0,
            R.string.metric_oxygen_saturation,
            "Blood oxygen",
            R.string.metric_info_what_oxygen_saturation,
            R.string.metric_info_high_oxygen_saturation,
            R.string.metric_info_low_oxygen_saturation,
            R.string.info_source_health_connect
        ),
        MetricSpec(
            MetricKind.RESPIRATORY_RATE,
            MetricOrigin.HC_VITAL,
            CanonicalUnit.BRPM,
            1.0,
            4.0,
            60.0,
            R.string.metric_respiratory_rate,
            "Respiratory rate",
            R.string.metric_info_what_respiratory_rate,
            R.string.metric_info_high_respiratory_rate,
            R.string.metric_info_low_respiratory_rate,
            R.string.info_source_health_connect
        ),
        MetricSpec(
            MetricKind.BODY_TEMPERATURE,
            MetricOrigin.HC_VITAL,
            CanonicalUnit.CELSIUS,
            0.1,
            30.0,
            43.0,
            R.string.metric_body_temperature,
            "Body temperature",
            R.string.metric_info_what_body_temperature,
            R.string.metric_info_high_body_temperature,
            R.string.metric_info_low_body_temperature,
            R.string.info_source_health_connect
        ),
        MetricSpec(
            MetricKind.BASAL_METABOLIC_RATE,
            MetricOrigin.HC_ACTIVITY,
            CanonicalUnit.KCAL,
            10.0,
            800.0,
            6_000.0,
            R.string.metric_basal_metabolic_rate,
            "Basal metabolic rate",
            R.string.metric_info_what_basal_metabolic_rate,
            R.string.metric_info_high_basal_metabolic_rate,
            R.string.metric_info_low_basal_metabolic_rate,
            R.string.info_source_health_connect,
            chartKind = MetricChartKind.DAILY_COLUMNS,
        ),
        MetricSpec(
            MetricKind.DISTANCE,
            MetricOrigin.HC_ACTIVITY,
            CanonicalUnit.KILOMETERS,
            0.1,
            0.0,
            300.0,
            R.string.metric_distance,
            "Distance",
            R.string.metric_info_what_distance,
            R.string.metric_info_high_distance,
            R.string.metric_info_low_distance,
            R.string.info_source_health_connect,
            chartKind = MetricChartKind.DAILY_COLUMNS,
        ),
        MetricSpec(
            MetricKind.FLOORS_CLIMBED,
            MetricOrigin.HC_ACTIVITY,
            CanonicalUnit.COUNT,
            1.0,
            0.0,
            500.0,
            R.string.metric_floors_climbed,
            "Floors climbed",
            R.string.metric_info_what_floors_climbed,
            R.string.metric_info_high_floors_climbed,
            R.string.metric_info_low_floors_climbed,
            R.string.info_source_health_connect,
            chartKind = MetricChartKind.DAILY_COLUMNS,
        ),
        MetricSpec(
            MetricKind.HEART_RATE_AVG,
            MetricOrigin.HC_ACTIVITY,
            CanonicalUnit.BPM,
            1.0,
            25.0,
            250.0,
            R.string.metric_heart_rate_avg,
            "Heart rate (avg)",
            R.string.metric_info_what_heart_rate_avg,
            R.string.metric_info_high_heart_rate_avg,
            R.string.metric_info_low_heart_rate_avg,
            R.string.info_source_health_connect,
            chartKind = MetricChartKind.DAILY_COLUMNS,
        ),
        MetricSpec(
            MetricKind.HEART_RATE_MAX,
            MetricOrigin.HC_ACTIVITY,
            CanonicalUnit.BPM,
            1.0,
            25.0,
            250.0,
            R.string.metric_heart_rate_max,
            "Heart rate (max)",
            R.string.metric_info_what_heart_rate_max,
            R.string.metric_info_high_heart_rate_max,
            R.string.metric_info_low_heart_rate_max,
            R.string.info_source_health_connect,
            chartKind = MetricChartKind.DAILY_COLUMNS,
        ),
        MetricSpec(
            MetricKind.HEART_RATE_MIN,
            MetricOrigin.HC_ACTIVITY,
            CanonicalUnit.BPM,
            1.0,
            25.0,
            250.0,
            R.string.metric_heart_rate_min,
            "Heart rate (min)",
            R.string.metric_info_what_heart_rate_min,
            R.string.metric_info_high_heart_rate_min,
            R.string.metric_info_low_heart_rate_min,
            R.string.info_source_health_connect,
            chartKind = MetricChartKind.DAILY_COLUMNS,
        ),
    )

    private val byKind: Map<MetricKind, MetricSpec> = all.associateBy { it.kind }

    fun spec(kind: MetricKind): MetricSpec = byKind.getValue(kind)

    /** Per-day Health Connect activity imports — read-only for the coach and the
     *  manual editors. Resting heart rate, VO2 max and HRV are interval-scale,
     *  not daily totals. */
    val activityKinds: List<MetricKind> = all
        .filter { it.origin == MetricOrigin.HC_ACTIVITY }
        .map { it.kind }

    /** Every kind the app tracks, in spec-table order: the manual body metrics,
     *  the HC activity imports and the HC vitals. Weight is the one exception —
     *  it has its own projection. */
    val trackableKinds: List<MetricKind> = all
        .filter { it.kind != MetricKind.WEIGHT }
        .map { it.kind }
}

/** First-entry body-metric estimate from body proportions (waist ≈ 0.45×height,
 *  hip ≈ 0.53×, etc.) — a far better ruler starting point than the metric range's
 *  midpoint, which is what the dialog falls back to without history. Returns null
 *  for non-circumference metrics or when the profile has no height. */
fun estimateCanonical(kind: MetricKind, heightCm: Float?): Double? {
    if (heightCm == null || heightCm <= 0f) return null
    val fraction = when (kind) {
        MetricKind.WAIST -> 0.45
        MetricKind.HIP -> 0.53
        MetricKind.CHEST -> 0.50
        MetricKind.NECK -> 0.22
        MetricKind.ARM -> 0.18
        MetricKind.THIGH -> 0.31
        else -> return null
    }
    val spec = MeasurementCatalog.spec(kind)
    val cm = heightCm.toDouble() * fraction
    val canonical = MeasurementFormat.fromDisplay(spec, cm, DisplayUnits("cm", "kg"))
    // fromDisplay can surface NaN (malformed spec/parse) and already clamps to
    // the spec range; the only remaining job here is to drop the non-finite.
    return canonical.takeIf { it.isFinite() }
}

/** The catalog spec's origin for a kind, for the filters that classify kinds
 *  without reading the rest of the spec. */
val MetricKind.origin: MetricOrigin get() = MeasurementCatalog.spec(this).origin

fun NutritionSettings.enabledMetricKinds(): Set<MetricKind> {
    val enabled = enabledMetrics.orEmpty()
        .mapNotNull { key -> runCatching { MetricKind.valueOf(key) }.getOrNull() }
        .toSet()
    return enabled + MetricKind.WEIGHT
}
