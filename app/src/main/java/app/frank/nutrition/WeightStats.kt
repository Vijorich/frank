package app.frank.nutrition

import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

object WeightStats {

    const val MIN_SLOPE_G_PER_DAY = 1.0

    fun periodDelta(
        points: List<DailyValue>,
        strength: TrendSmoothStrength,
        todayEpochDay: Long,
        days: Int,
    ): Double? {
        if (points.isEmpty()) return null
        val endDay = minOf(todayEpochDay, points.maxOf { it.day })
        if (endDay - days < points.minOf { it.day }) return null
        val now = TrendSmoothing.pointAt(points, strength, endDay.toDouble()) ?: return null
        val then =
            TrendSmoothing.pointAt(points, strength, (endDay - days).toDouble()) ?: return null
        val delta = now.value - then.value
        return delta.takeIf { it.isFinite() }
    }

    /** The trend at [todayEpochDay] projected [daysAhead] days along its own slope:
     *  a forecast describes where the user is heading from today, not from the last
     *  day they happened to weigh in. */
    fun forecastGrams(
        points: List<DailyValue>,
        strength: TrendSmoothStrength,
        todayEpochDay: Long,
        daysAhead: Double
    ): Double? {
        val point = TrendSmoothing.pointAt(points, strength, todayEpochDay.toDouble()) ?: return null
        return (point.value + point.slopePerDay * daysAhead).takeIf { it.isFinite() }
    }

    /** Mean of the daily values from [todayEpochDay] back [days] - 1 days — the
     *  trailing window behind the trend narrative's moving-average lines. */
    fun trailingAverageGrams(
        points: List<DailyValue>,
        todayEpochDay: Long,
        days: Int,
    ): Double? {
        val firstDay = todayEpochDay - (days - 1)
        val values = points.filter { it.day in firstDay..todayEpochDay }.map { it.value }
        return if (values.isEmpty()) null else mean(values)
    }

    fun minPoint(points: List<DailyValue>): DailyValue? = points.minByOrNull { it.value }

    fun maxPoint(points: List<DailyValue>): DailyValue? = points.maxByOrNull { it.value }

    fun medianValue(values: List<Double>): Double? {
        val clean = values.filter { it.isFinite() }.sorted()
        if (clean.isEmpty()) return null
        val mid = clean.size / 2
        return if (clean.size % 2 == 1) clean[mid] else (clean[mid - 1] + clean[mid]) / 2.0
    }

    fun daysToTarget(
        currentGrams: Double,
        targetGrams: Double,
        slopeGramsPerDay: Double?
    ): Double? {
        val slope = slopeGramsPerDay?.takeIf {
            it.isFinite() && abs(it) >= MIN_SLOPE_G_PER_DAY && currentGrams.isFinite() && targetGrams.isFinite()
        } ?: return null
        val gap = targetGrams - currentGrams
        if (abs(gap) < abs(slope)) return 0.0
        if (gap * slope < 0.0) return null
        return (gap / slope).takeIf { it.isFinite() && it >= 0.0 }
    }

    fun weeklyPaceKg(slopeGramsPerDay: Double?): Double? =
        slopeGramsPerDay?.takeIf { it.isFinite() }?.let { it * 7.0 / GRAMS_PER_KG }

    fun bmi(weightGrams: Double, heightCm: Double?): Double? {
        val h =
            heightCm?.takeIf { it > 0.0 && it.isFinite() && weightGrams.isFinite() && weightGrams > 0.0 }
                ?: return null
        val meters = h / 100.0
        return (weightGrams / GRAMS_PER_KG / (meters * meters)).takeIf { it.isFinite() }
    }

    enum class BmiCategory { UNDER, NORMAL, OVER, OBESE }

    fun bmiCategory(bmi: Double): BmiCategory? = when {
        !bmi.isFinite() -> null
        bmi < 18.5 -> BmiCategory.UNDER
        bmi < 25.0 -> BmiCategory.NORMAL
        bmi < 30.0 -> BmiCategory.OVER
        else -> BmiCategory.OBESE
    }

    fun currentStreakDays(loggedDays: Collection<Long>, todayEpochDay: Long): Int {
        val days = loggedDays.toSet()
        var cursor = if (todayEpochDay in days) todayEpochDay else todayEpochDay - 1
        var count = 0
        while (cursor in days) {
            count++
            cursor--
        }
        return count
    }

    fun bestStreakDays(loggedDays: Collection<Long>): Int {
        var best = 0
        var current = 0
        var previous: Long? = null
        for (day in loggedDays.toSortedSet()) {
            current = if (previous != null && day == previous + 1) current + 1 else 1
            if (current > best) best = current
            previous = day
        }
        return best
    }

    val STREAK_MILESTONES = listOf(7, 30, 100, 365)

    fun milestoneReached(before: Int, after: Int): Int? =
        STREAK_MILESTONES.firstOrNull { milestone -> after >= milestone && before < milestone }

    fun weeksFromDays(days: Double): Int = if (days < 1.0) 0 else ceil(days / 7.0).roundToInt()

    data class Summary(
        val latestGrams: Double?,
        val latestDay: Long?,
        val deltaWeekGrams: Double?,
        val deltaMonthGrams: Double?,
        val deltaYearGrams: Double?,
        val min: DailyValue?,
        val max: DailyValue?,
        val medianGrams: Double?,
        val forecastTodayGrams: Double?,
        val forecastWeekGrams: Double?,
        val forecastMonthGrams: Double?,
        val avg14Grams: Double?,
        val avg30Grams: Double?,
        val remainingToTargetGrams: Double?,
        val paceGramsWeek: Double?,
        val weeksToTarget: Int?,
        val kcalPerDay: Int?,
        val bmi: Double?,
        val bmiCategory: BmiCategory?,
        val currentStreak: Int,
        val bestStreak: Int,
    )

    fun summary(
        points: List<DailyValue>,
        strength: TrendSmoothStrength,
        todayEpochDay: Long,
        latest: WeightEntry?,
        targetGrams: Double?,
        heightCm: Double?,
        zone: ZoneId,
    ): Summary {
        val trendToday = TrendSmoothing.pointAt(points, strength, todayEpochDay.toDouble())
        val slope = TrendSmoothing.slopeAtLast(points, strength)
        val paceKgWeek = weeklyPaceKg(slope)
        val daysToTarget = targetGrams?.let {
            daysToTarget(trendToday?.value ?: latest?.weightG ?: Double.NaN, it, slope)
        }
        val bmiValue = latest?.let { bmi(it.weightG, heightCm) }
        val loggedDays = points.map { it.day }
        return Summary(
            latestGrams = latest?.weightG,
            latestDay = latest?.let {
                dayKeyOrNull(it.loggedAtIso, zone)?.let(LocalDate::parse)?.toEpochDay()
            },
            deltaWeekGrams = periodDelta(points, strength, todayEpochDay, 7),
            deltaMonthGrams = periodDelta(points, strength, todayEpochDay, 30),
            deltaYearGrams = periodDelta(points, strength, todayEpochDay, 365),
            min = minPoint(points),
            max = maxPoint(points),
            medianGrams = medianValue(points.map { it.value }),
            forecastTodayGrams = trendToday?.value,
            forecastWeekGrams = forecastGrams(points, strength, todayEpochDay, 7.0),
            forecastMonthGrams = forecastGrams(points, strength, todayEpochDay, 30.0),
            avg14Grams = trailingAverageGrams(points, todayEpochDay, 14),
            avg30Grams = trailingAverageGrams(points, todayEpochDay, 30),
            remainingToTargetGrams = targetGrams?.let { target ->
                trendToday?.value?.let { abs(target - it).takeIf(Double::isFinite) }
            },
            paceGramsWeek = slope?.let { it * 7.0 },
            weeksToTarget = daysToTarget?.let { weeksFromDays(it) },
            kcalPerDay = paceKgWeek?.let { WeightPace.calorieDeltaPerDay(it).roundToInt() },
            bmi = bmiValue,
            bmiCategory = bmiValue?.let { bmiCategory(it) },
            currentStreak = currentStreakDays(loggedDays, todayEpochDay),
            bestStreak = bestStreakDays(loggedDays),
        )
    }
}
