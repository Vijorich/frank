package app.frank.nutrition

import java.time.LocalDate
import kotlin.math.roundToLong

/** Recovery and sleep signals from Health Connect imports.

 *  - Resting HR baseline: the 30-day median of daily minimums. The deviation
 *    of the latest days from that personal baseline (not a population norm) is
 *    the interesting part — a +5..7 bpm sustained rise flags stress, illness,
 *    overtraining or alcohol, exactly the days where a hard deficit is the
 *    wrong advice. [rhrSustainedDeviation] compares a recent median against
 *    the baseline so a single-day spike does not pass while a rise sustained
 *    for weeks (absorbed into the baseline) does not either;
 *    [rhrDeviation] stays the per-day version for the activity summary tool.
 *  - Sleep debt: hours below the 7 h/night adult minimum (AASM/ Sleep Research
 *    Society consensus) accumulated over the last 7 nights. Short sleep raises
 *    ghrelin and lowers leptin, so the day after a short night the user is
 *    measurably hungrier — context the coach should have before commenting on
 *    intake. */
object WellnessSignals {

    // Same 7 h floor as the zone band in BodyIndexes — one figure, one source.
    const val SLEEP_TARGET_MINUTES = BodyIndexes.SLEEP_NORMAL_LOW_MINUTES
    const val DEBT_NIGHTS = 7
    const val RHR_BASELINE_DAYS = 30
    const val RHR_DEVIATION_THRESHOLD = 5.0
    const val RHR_RECENT_DAYS = 3
    private const val RHR_MIN_BASELINE_DAYS = 7
    private const val RHR_RECENT_MAX_SPAN_DAYS = 5L
    const val SHORT_SLEEP_MINUTES = 360.0
    const val ADEQUATE_SLEEP_MINUTES = BodyIndexes.SLEEP_NORMAL_LOW_MINUTES

    data class SleepStats(
        val nights: Int,
        val avgMinutes: Double,
        /** Nights in the window that did not reach the 7 h minimum. */
        val shortNights: Int,
        /** Minutes below target accumulated over the counted nights (>= 0). */
        val debtMinutes: Long,
    )

    fun sleepStats(sleepMinutesByDay: List<DailyPoint>): SleepStats? {
        val nights = sleepMinutesByDay.takeLast(DEBT_NIGHTS)
        if (nights.isEmpty()) return null
        val avg = nights.map { it.value }.average()
        if (avg <= 0.0) return null
        val debt = nights.sumOf { (SLEEP_TARGET_MINUTES - it.value).coerceAtLeast(0.0) }
        return SleepStats(
            nights = nights.size,
            avgMinutes = avg,
            shortNights = nights.count { it.value < SLEEP_TARGET_MINUTES },
            debtMinutes = debt.roundToLong(),
        )
    }

    /** Median of daily resting-HR values over the trailing [lookbackDays]. */
    fun rhrBaseline(restingHrByDay: List<DailyPoint>, lookbackDays: Int = RHR_BASELINE_DAYS): Double? =
        WeightStats.medianValue(restingHrByDay.takeLast(lookbackDays).map { it.value })

    /** Signed deviation of the latest daily value from [baseline]. */
    fun rhrDeviation(latestBpm: Double?, baseline: Double?): Double? {
        if (latestBpm == null || baseline == null) return null
        return (latestBpm - baseline).takeIf { it.isFinite() }
    }

    data class SustainedRhr(
        val recentMedianBpm: Double,
        val baselineMedianBpm: Double,
        val baselineDays: Int,
    )

    /** Median of the last [RHR_RECENT_DAYS] daily values against the median of
     *  the preceding days inside the 30-day window. The recent days must sit
     *  inside a short calendar span, so one stale point cannot masquerade as a
     *  sustained rise; a rise old enough to dominate the baseline goes silent
     *  instead of flagging forever. */
    fun rhrSustainedDeviation(restingHrByDay: List<DailyPoint>): SustainedRhr? {
        val window = restingHrByDay.takeLast(RHR_BASELINE_DAYS)
        if (window.size < RHR_RECENT_DAYS + RHR_MIN_BASELINE_DAYS) return null
        val recent = window.takeLast(RHR_RECENT_DAYS)
        val recentSpan = LocalDate.parse(recent.maxOf { it.date }).toEpochDay() -
            LocalDate.parse(recent.minOf { it.date }).toEpochDay()
        if (recentSpan > RHR_RECENT_MAX_SPAN_DAYS) return null
        val baseline = window.dropLast(RHR_RECENT_DAYS)
        val baselineMedian = WeightStats.medianValue(baseline.map { it.value }) ?: return null
        val recentMedian = WeightStats.medianValue(recent.map { it.value }) ?: return null
        return SustainedRhr(
            recentMedianBpm = recentMedian,
            baselineMedianBpm = baselineMedian,
            baselineDays = baseline.size,
        )
    }

    data class SleepIntakeSplit(
        val shortSleepDays: Int,
        val shortSleepAvgKcal: Double,
        val adequateSleepDays: Int,
        val adequateSleepAvgKcal: Double,
    )

    /** Average calorie intake on short-sleep (<6 h) vs adequate-sleep (>=7 h)
     *  nights — an interpretable alternative to a Pearson r for the appetite
     *  effect. Requires at least 3 days on each side. */
    fun sleepIntakeSplit(
        sleepMinutesByDay: List<DailyPoint>,
        intakeKcalByDay: List<DailyPoint>,
    ): SleepIntakeSplit? {
        val sleepByDate = sleepMinutesByDay.associate { it.date to it.value }
        var shortSum = 0.0
        var shortN = 0
        var okSum = 0.0
        var okN = 0
        for (point in intakeKcalByDay) {
            // The night BEFORE the intake day is what drives that day's appetite;
            // fall back to the same day when the previous night is unknown.
            val night = sleepByDate[shiftLocalDate(point.date, -1L)]
                ?: sleepByDate[point.date]
                ?: continue
            if (night < SHORT_SLEEP_MINUTES) {
                shortSum += point.value
                shortN++
            } else if (night >= ADEQUATE_SLEEP_MINUTES) {
                okSum += point.value
                okN++
            }
        }
        if (shortN < 3 || okN < 3) return null
        return SleepIntakeSplit(
            shortSleepDays = shortN,
            shortSleepAvgKcal = shortSum / shortN,
            adequateSleepDays = okN,
            adequateSleepAvgKcal = okSum / okN,
        )
    }
}
