package app.frank.nutrition

import java.time.LocalDate
import java.time.ZoneId

/** One canonical-unit value attributed to a calendar day (YYYY-MM-DD). */
data class DailyPoint(val date: String, val value: Double)

enum class TdeeMethod { FORMULA, ADAPTIVE, WEARABLE, BLEND }

/** The measured half of [TdeeBreakdown]: what the adaptive estimate and the
 *  wearable total tell us, each with the days of data behind it. */
data class ExpenditureInput(
    val adaptiveKcal: Double? = null,
    val adaptiveDays: Int = 0,
    val adaptiveWeeklyChangeKg: Double? = null,
    val wearableKcal: Double? = null,
    val wearableDays: Int = 0,
)

data class TdeeBreakdown(
    val formulaKcal: Double?,
    val adaptiveKcal: Double?,
    val adaptiveDays: Int,
    val adaptiveWeeklyChangeKg: Double?,
    val wearableKcal: Double?,
    val wearableDays: Int,
    val blendedKcal: Double,
    val method: TdeeMethod,
)

/** Data-driven energy-expenditure estimation.

 *  The formula TDEE (BMR × self-reported PAL) is the least reliable number in
 *  the whole goal chain: the activity factor is a guess. Two measurements can
 *  replace the guess:
 *   - ADAPTIVE (MacroFactor-style): energy balance says expenditure =
 *     average intake − weight-change rate × 7700 kcal/kg (Wishnofsky's
 *     constant, the same one [WeightPace] uses). Needs ~4 weeks of intake and
 *     weight data to mean anything, hence the minimum-data gates.
 *   - WEARABLE: Health Connect's measured total calories for the day.
 *
 *  The blend keeps the formula as a weak prior (weight 1.0) and lets the
 *  measured sources outvote it as their day counts grow: adaptive reaches full
 *  weight at 28 logged days, wearable at 14. */
object EnergyExpenditure {

    private const val WINDOW_DAYS = 28
    private const val MIN_WEIGHT_POINTS = 8
    private const val MIN_WEIGHT_SPAN_DAYS = 21L
    private const val MIN_INTAKE_DAYS = 12
    private const val MIN_PLAUSIBLE_KCAL = 1000.0
    private const val MAX_PLAUSIBLE_KCAL = 7000.0

    private const val FORMULA_WEIGHT = 1.0
    private const val ADAPTIVE_FULL_WEIGHT = 2.0
    private const val ADAPTIVE_FULL_DAYS = 28.0
    private const val WEARABLE_FULL_WEIGHT = 1.5
    private const val WEARABLE_FULL_DAYS = 14.0

    data class AdaptiveEstimate(
        val kcal: Double,
        val intakeDays: Int,
        val weightDays: Int,
        val weeklyWeightChangeKg: Double,
        /** Last day included in the window — the anchor the 28-day period is
         *  measured back from, exposed so prompt text can date the period. */
        val endDate: String,
    )

    /** Implied expenditure from intake + weight slope over the trailing
     *  [windowDays]. Null when either series is too sparse to trust: the slope
     *  of three weigh-ins says more about water than about energy. */
    fun estimateAdaptive(
        weightGramsByDay: List<DailyPoint>,
        intakeKcalByDay: List<DailyPoint>,
        windowDays: Int = WINDOW_DAYS,
    ): AdaptiveEstimate? {
        val end = maxOf(
            weightGramsByDay.maxOfOrNull { it.date } ?: "",
            intakeKcalByDay.maxOfOrNull { it.date } ?: "",
        )
        if (end.isEmpty()) return null
        val start = shiftLocalDate(end, -(windowDays - 1L))
        val weights = weightGramsByDay.filter { it.date in start..end }
        val intakes = intakeKcalByDay.filter { it.date in start..end }
        if (weights.size < MIN_WEIGHT_POINTS) return null
        val spanDays = LocalDate.parse(weights.maxOf { it.date }).toEpochDay() -
            LocalDate.parse(weights.minOf { it.date }).toEpochDay()
        if (spanDays < MIN_WEIGHT_SPAN_DAYS) return null
        if (intakes.size < MIN_INTAKE_DAYS) return null

        val slopeGPerDay = leastSquaresSlope(
            weights.map { LocalDate.parse(it.date).toEpochDay().toDouble() to it.value }
        ) ?: return null
        val avgIntake = intakes.map { it.value }.average()
        if (avgIntake <= 0.0) return null
        // Energy balance: stores change = intake − expenditure, so expenditure =
        // intake − (kg/day × 7700 kcal/kg). A negative slope (losing) raises it.
        val implied = avgIntake - slopeGPerDay / GRAMS_PER_KG * WeightPace.KCAL_PER_KG_PER_WEEK
        if (implied !in MIN_PLAUSIBLE_KCAL..MAX_PLAUSIBLE_KCAL) return null
        return AdaptiveEstimate(
            kcal = implied,
            intakeDays = intakes.size,
            weightDays = weights.size,
            weeklyWeightChangeKg = slopeGPerDay * 7.0 / GRAMS_PER_KG,
            endDate = end,
        )
    }

    /** Weighted blend of the formula prior and whatever measured sources carry
     *  enough days to matter. The formula alone survives when nothing measured
     *  exists yet (fresh installs). */
    fun blend(formulaKcal: Double?, measured: ExpenditureInput): TdeeBreakdown? {
        if (formulaKcal == null && measured.adaptiveKcal == null && measured.wearableKcal == null) {
            return null
        }
        var weightSum = 0.0
        var valueSum = 0.0
        if (formulaKcal != null) {
            weightSum += FORMULA_WEIGHT
            valueSum += FORMULA_WEIGHT * formulaKcal
        }
        val adaptive = measured.adaptiveKcal?.takeIf { it.isFinite() && it > 0.0 }
        if (adaptive != null) {
            val w = ADAPTIVE_FULL_WEIGHT *
                (measured.adaptiveDays / ADAPTIVE_FULL_DAYS).coerceIn(0.0, 1.0)
            weightSum += w
            valueSum += w * adaptive
        }
        // Same plausibility bar as the adaptive estimate: a glitched/duplicated
        // wearable average must not walk the blend (and the goal math on top of
        // it) outside human range.
        val wearable = measured.wearableKcal
            ?.takeIf { it.isFinite() && it in MIN_PLAUSIBLE_KCAL..MAX_PLAUSIBLE_KCAL }
        if (wearable != null) {
            val w = WEARABLE_FULL_WEIGHT *
                (measured.wearableDays / WEARABLE_FULL_DAYS).coerceIn(0.0, 1.0)
            weightSum += w
            valueSum += w * wearable
        }
        if (weightSum <= 0.0) return null
        val method = when {
            adaptive != null && wearable != null -> TdeeMethod.BLEND
            adaptive != null -> TdeeMethod.ADAPTIVE
            wearable != null -> TdeeMethod.WEARABLE
            else -> TdeeMethod.FORMULA
        }
        return TdeeBreakdown(
            formulaKcal = formulaKcal,
            adaptiveKcal = adaptive,
            adaptiveDays = measured.adaptiveDays,
            adaptiveWeeklyChangeKg = measured.adaptiveWeeklyChangeKg,
            wearableKcal = wearable,
            wearableDays = measured.wearableDays,
            blendedKcal = valueSum / weightSum,
            method = method,
        )
    }

    /** Ordinary least-squares slope; null for a single point or zero variance. */
    private fun leastSquaresSlope(points: List<Pair<Double, Double>>): Double? {
        if (points.size < 2) return null
        val mx = points.map { it.first }.average()
        val my = points.map { it.second }.average()
        var cov = 0.0
        var varX = 0.0
        for ((x, y) in points) {
            cov += (x - mx) * (y - my)
            varX += (x - mx) * (x - mx)
        }
        if (varX == 0.0 || !cov.isFinite()) return null
        return (cov / varX).takeIf { it.isFinite() }
    }

    /** Per-day average of a measurement/weight series keyed by local date. */
    fun <T> dailyPoints(
        entries: List<T>,
        zone: ZoneId,
        dateOf: (T) -> String,
        valueOf: (T) -> Double,
    ): List<DailyPoint> = dailyAveragesOf(entries, dateOf, valueOf, zone)
        .map { (date, value) -> DailyPoint(date, value) }

    /** Daily calorie totals from meals over `start..end` (only logged days are
     *  returned — the compliance gates in [estimateAdaptive] count them). */
    fun dailyCaloriePoints(
        meals: List<Meal>,
        zone: ZoneId,
        start: String,
        end: String,
    ): List<DailyPoint> = buildDailyBuckets(meals, emptyList(), start, end, zone)
        .filter { it.meals.isNotEmpty() && it.calories > 0.0 }
        .map { DailyPoint(it.date, it.calories) }

    /** Everything the goal math needs from the stores: the adaptive estimate
     *  (28-day window) and the wearable total-calorie average (14-day window). */
    fun inputFrom(
        meals: List<Meal>,
        weight: List<WeightEntry>,
        measurements: List<MeasurementEntry>,
        zone: ZoneId,
        today: String,
    ): ExpenditureInput {
        val weightPoints = dailyPoints(
            weight.filter { dayKeyOrNull(it.loggedAtIso, zone)?.let { d -> d <= today } == true },
            zone,
            { it.loggedAtIso },
            { it.weightG },
        )
        val intake = dailyCaloriePoints(meals, zone, shiftLocalDate(today, -27), today)
        val adaptive = estimateAdaptive(weightPoints, intake)
        val wearable = dailyPoints(
            measurements.filter { it.metric == MetricKind.TOTAL_CALORIES },
            zone,
            { it.loggedAtIso },
            { it.value },
        ).filter { it.date >= shiftLocalDate(today, -13) && it.date <= today }
        return ExpenditureInput(
            adaptiveKcal = adaptive?.kcal,
            adaptiveDays = adaptive?.intakeDays ?: 0,
            adaptiveWeeklyChangeKg = adaptive?.weeklyWeightChangeKg,
            wearableKcal = wearable.map { it.value }.takeIf { it.isNotEmpty() }?.average(),
            wearableDays = wearable.size,
        )
    }
}
