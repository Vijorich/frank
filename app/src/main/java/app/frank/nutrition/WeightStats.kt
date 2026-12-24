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
        val firstDay = points.minOf { it.day }
        val endDay = minOf(todayEpochDay, points.maxOf { it.day })
        // The window must start strictly inside the recorded span: when it reaches
        // the first record, the delta just restates the whole-history change.
        if (endDay - days <= firstDay) return null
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
        /** Distinct days with a weigh-in; statistics need comparisons between days. */
        val loggedDays: Int,
        /** Slope of the trend at today (g/day), or null with fewer than two days. */
        val trendSlopeGramsPerDay: Double?,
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
        // One value per logged day, matching the trend's own daily deduplication:
        // every statistic below compares days, not raw taps.
        val days = points.groupBy { it.day }
            .toSortedMap()
            .map { (day, values) -> DailyValue(day, mean(values.map { it.value })) }
        val trendToday = TrendSmoothing.pointAt(points, strength, todayEpochDay.toDouble())
        val trendSlopeToday = trendToday?.slopePerDay
            ?.takeIf { days.size >= 2 && it.isFinite() }
        // Forecasts project today's trend: a bridged series has no direction past
        // its last record (the smooth curve returns slope 0 there), so a flat slope
        // suppresses them instead of printing the current weight under a future label.
        val forecastSlope = trendSlopeToday?.takeIf { abs(it) >= MIN_SLOPE_G_PER_DAY }
        // Pace, calorie equivalent and target ETA describe the last recorded trend:
        // a stale log keeps its real last-segment slope rather than losing it to
        // the flat outside-range bridge.
        val paceSlope = if (days.size >= 2) {
            TrendSmoothing.slopeAtLast(points, strength)
                ?.takeIf { it.isFinite() && abs(it) >= MIN_SLOPE_G_PER_DAY }
        } else {
            null
        }
        val spanDays = if (days.size >= 2) days.last().day - days.first().day else 0L
        val paceKgWeek = weeklyPaceKg(paceSlope)
        val currentGrams = latest?.weightG ?: trendToday?.value
        val daysToTarget = targetGrams?.let {
            daysToTarget(currentGrams ?: Double.NaN, it, paceSlope)
        }
        val bmiValue = latest?.let { bmi(it.weightG, heightCm) }
        val loggedDays = days.map { it.day }
        val window14Start = todayEpochDay - 13
        val window30Start = todayEpochDay - 29
        val days14 = days.filter { it.day in window14Start..todayEpochDay }
        val days30 = days.filter { it.day in window30Start..todayEpochDay }
        // An average is a comparison over several logged days, and the 14-day one
        // only adds something once it reaches past the summary's 7-day window.
        val avg14 = days14.takeIf {
            it.size >= 2 && it.any { p -> p.day < todayEpochDay - 6 }
        }?.let { window -> mean(window.map { it.value }) }
        // Without a record older than the 14-day window the 30-day average is the
        // same number under a second label: show it only when its window differs.
        val avg30 = days30.takeIf { it.size >= 2 && it.any { p -> p.day < window14Start } }
            ?.let { window -> mean(window.map { it.value }) }
        val lowPoint = if (days.size >= 2) minPoint(days) else null
        val highPoint = if (days.size >= 2) maxPoint(days) else null
        // A flat range repeats the hero value twice; show Min and Max only when
        // they actually bracket a range.
        val hasRange = lowPoint != null && highPoint != null && lowPoint.value != highPoint.value
        // A forecast needs a real span and a directional slope; anything else just
        // prints the current weight under a future label.
        val forecastWeek = if (spanDays >= 7L && forecastSlope != null) {
            forecastGrams(points, strength, todayEpochDay, 7.0)
        } else {
            null
        }
        val forecastMonth = if (spanDays >= 21L && forecastSlope != null) {
            forecastGrams(points, strength, todayEpochDay, 30.0)
        } else {
            null
        }
        return Summary(
            latestGrams = latest?.weightG,
            latestDay = latest?.let {
                dayKeyOrNull(it.loggedAtIso, zone)?.let(LocalDate::parse)?.toEpochDay()
            },
            deltaWeekGrams = periodDelta(points, strength, todayEpochDay, 7),
            deltaMonthGrams = periodDelta(points, strength, todayEpochDay, 30),
            deltaYearGrams = periodDelta(points, strength, todayEpochDay, 365),
            min = lowPoint.takeIf { hasRange },
            max = highPoint.takeIf { hasRange },
            // Two days' median is just their mean, which the trailing averages
            // already state when both fall in a window; the middle needs a third.
            medianGrams = days.takeIf { it.size >= 3 }
                ?.let { medianValue(it.map { p -> p.value }) },
            forecastWeekGrams = forecastWeek,
            forecastMonthGrams = forecastMonth,
            avg14Grams = avg14,
            avg30Grams = avg30,
            remainingToTargetGrams = targetGrams?.let { target ->
                latest?.weightG?.let { abs(target - it).takeIf(Double::isFinite) }
            },
            paceGramsWeek = paceSlope?.let { it * 7.0 },
            weeksToTarget = daysToTarget?.let { weeksFromDays(it) },
            kcalPerDay = paceKgWeek?.let { WeightPace.calorieDeltaPerDay(it).roundToInt() },
            bmi = bmiValue,
            bmiCategory = bmiValue?.let { bmiCategory(it) },
            currentStreak = currentStreakDays(loggedDays, todayEpochDay),
            bestStreak = bestStreakDays(loggedDays),
            loggedDays = days.size,
            trendSlopeGramsPerDay = trendSlopeToday,
        )
    }
}
