package app.frank.nutrition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class WeightStatsTest {

    private val zone: ZoneId = ZoneId.of("Europe/Kiev")

    private fun entry(dayFrom20260101: Long, grams: Double): WeightEntry =
        WeightEntry(
            id = "w$dayFrom20260101-$grams",
            weightG = grams,
            loggedAtIso = LocalDate.of(2026, 1, 1).plusDays(dayFrom20260101)
                .atTime(12, 0).atZone(zone).toInstant().toString(),
        )

    @Test
    fun `period delta compares the smoothed trend across the window`() {
        val points = listOf(DailyValue(10, 80_000.0), DailyValue(20, 78_000.0))
        val delta = WeightStats.periodDelta(points, TrendSmoothStrength.NONE, 20, 7)!!
        assertEquals(-1_400.0, delta, 1e-6)
    }

    @Test
    fun `period delta is null when the window starts before the data`() {
        val points = listOf(DailyValue(10, 80_000.0), DailyValue(20, 78_000.0))
        assertNull(WeightStats.periodDelta(points, TrendSmoothStrength.NONE, 20, 30))
    }

    @Test
    fun `period delta is null without data`() {
        assertNull(WeightStats.periodDelta(emptyList(), TrendSmoothStrength.MEDIUM, 20, 7))
    }

    @Test
    fun `a stale log ends the delta window at the last measurement, not today`() {
        val points = listOf(DailyValue(0, 80_000.0), DailyValue(10, 78_000.0))
        val delta = WeightStats.periodDelta(points, TrendSmoothStrength.NONE, 20, 7)!!
        assertEquals(-1_400.0, delta, 1e-6)
    }

    @Test
    fun `forecast extends the trend at today along its slope`() {
        val points = listOf(DailyValue(0, 80_000.0), DailyValue(10, 78_000.0))
        assertEquals(
            76_600.0,
            WeightStats.forecastGrams(points, TrendSmoothStrength.NONE, 10, 7.0)!!,
            1e-6
        )
        assertEquals(
            72_000.0,
            WeightStats.forecastGrams(points, TrendSmoothStrength.NONE, 10, 30.0)!!,
            1e-6
        )
        // Anchored on today, not on the last weigh-in: on day 5 the trend is still
        // at 79 000 g, so the week forecast is 79 000 - 200 × 7.
        assertEquals(
            77_600.0,
            WeightStats.forecastGrams(points, TrendSmoothStrength.NONE, 5, 7.0)!!,
            1e-6
        )
        assertEquals(
            73_000.0,
            WeightStats.forecastGrams(points, TrendSmoothStrength.NONE, 5, 30.0)!!,
            1e-6
        )
        assertNull(WeightStats.forecastGrams(emptyList(), TrendSmoothStrength.NONE, 10, 7.0))
    }

    @Test
    fun `trailing averages smooth the window that ends today`() {
        val points = listOf(
            DailyValue(0, 80_000.0),
            DailyValue(10, 79_000.0),
            DailyValue(20, 78_000.0),
            DailyValue(21, 77_000.0),
        )
        val summary = WeightStats.summary(
            points = points,
            strength = TrendSmoothStrength.NONE,
            todayEpochDay = 21,
            latest = null,
            targetGrams = null,
            heightCm = null,
            zone = zone,
        )
        // 14 days back from day 21 is day 8: 79 000, 78 000 and 77 000 fall inside.
        assertEquals(78_000.0, summary.avg14Grams!!, 1e-6)
        // 30 days back from day 21 is day -8: every record is inside.
        assertEquals(78_500.0, summary.avg30Grams!!, 1e-6)
        assertNull(WeightStats.trailingAverageGrams(points, 100, 14))
        assertNull(WeightStats.trailingAverageGrams(emptyList(), 21, 14))
    }

    @Test
    fun `remaining to target is the gap between today's trend and the goal`() {
        val entries = listOf(entry(0, 80_000.0), entry(1, 79_000.0))
        val points = TrendSmoothing.weightDailyAverages(entries, zone)
        val today = LocalDate.of(2026, 1, 2).toEpochDay()
        fun summaryFor(target: Double?) = WeightStats.summary(
            points = points,
            strength = TrendSmoothStrength.NONE,
            todayEpochDay = today,
            latest = entries.last(),
            targetGrams = target,
            heightCm = null,
            zone = zone,
        )
        assertEquals(9_000.0, summaryFor(70_000.0).remainingToTargetGrams!!, 1e-6)
        assertEquals(0.0, summaryFor(79_000.0).remainingToTargetGrams!!, 1e-6)
        assertNull(summaryFor(null).remainingToTargetGrams)
    }

    @Test
    fun `min and max carry their day`() {
        val points = TrendSmoothing.weightDailyAverages(
            listOf(entry(0, 81_000.0), entry(1, 79_500.0), entry(2, 82_000.0)),
            zone,
        )
        assertEquals(79_500.0, WeightStats.minPoint(points)!!.value, 1e-9)
        assertEquals(LocalDate.of(2026, 1, 2).toEpochDay(), WeightStats.minPoint(points)!!.day)
        assertEquals(82_000.0, WeightStats.maxPoint(points)!!.value, 1e-9)
        assertEquals(LocalDate.of(2026, 1, 3).toEpochDay(), WeightStats.maxPoint(points)!!.day)
        assertNull(WeightStats.minPoint(emptyList()))
        assertNull(WeightStats.maxPoint(emptyList()))
    }

    @Test
    fun `median is the middle of sorted values and averages the two middles`() {
        assertEquals(2.0, WeightStats.medianValue(listOf(1.0, 3.0, 2.0))!!, 1e-9)
        assertEquals(2.5, WeightStats.medianValue(listOf(1.0, 2.0, 3.0, 4.0))!!, 1e-9)
        assertNull(WeightStats.medianValue(emptyList()))
    }

    @Test
    fun `days to target covers the gap slope and boundary cases`() {
        data class Case(val current: Double, val target: Double, val slope: Double?, val days: Double?)
        val cases = listOf(
            Case(84_000.0, 80_000.0, -50.0, 80.0),
            Case(80_000.0, 80_000.0, -50.0, 0.0),
            Case(79_960.0, 80_000.0, 50.0, 0.0),
            Case(80_049.0, 80_000.0, -50.0, 0.0),
            Case(84_000.0, 80_000.0, 0.0, null),
            Case(84_000.0, 80_000.0, -WeightStats.MIN_SLOPE_G_PER_DAY + 0.5, null),
            Case(84_000.0, 80_000.0, null, null),
            Case(84_000.0, 80_000.0, 50.0, null),
            Case(76_000.0, 80_000.0, -50.0, null),
        )
        cases.forEach { case ->
            val actual = WeightStats.daysToTarget(case.current, case.target, case.slope)
            if (case.days == null) {
                assertNull("$case", actual)
            } else {
                assertEquals("$case", case.days, actual!!, 1e-6)
            }
        }
    }

    @Test
    fun `weekly pace converts a grams-per-day slope to signed kg per week`() {
        assertEquals(-0.35, WeightStats.weeklyPaceKg(-50.0)!!, 1e-9)
        assertEquals(0.07, WeightStats.weeklyPaceKg(10.0)!!, 1e-9)
        assertNull(WeightStats.weeklyPaceKg(null))
        assertNull(WeightStats.weeklyPaceKg(Double.NaN))
    }

    @Test
    fun `calorie equivalent uses 7700 kcal per kg`() {
        assertEquals(-550.0, WeightPace.calorieDeltaPerDay(-0.5), 1e-9)
        assertEquals(110.0, WeightPace.calorieDeltaPerDay(0.1), 1e-9)
    }

    @Test
    fun `bmi divides kilograms by squared height in meters`() {
        assertEquals(26.122, WeightStats.bmi(80_000.0, 175.0)!!, 1e-3)
        assertNull(WeightStats.bmi(80_000.0, null))
        assertNull(WeightStats.bmi(80_000.0, 0.0))
        assertNull(WeightStats.bmi(80_000.0, Double.NaN))
        assertNull(WeightStats.bmi(0.0, 175.0))
    }

    @Test
    fun `bmi categories follow the WHO bands`() {
        assertSame(WeightStats.BmiCategory.UNDER, WeightStats.bmiCategory(17.9))
        assertSame(WeightStats.BmiCategory.NORMAL, WeightStats.bmiCategory(18.5))
        assertSame(WeightStats.BmiCategory.NORMAL, WeightStats.bmiCategory(24.9))
        assertSame(WeightStats.BmiCategory.OVER, WeightStats.bmiCategory(25.0))
        assertSame(WeightStats.BmiCategory.OVER, WeightStats.bmiCategory(29.9))
        assertSame(WeightStats.BmiCategory.OBESE, WeightStats.bmiCategory(30.0))
        assertNull(WeightStats.bmiCategory(Double.NaN))
    }

    @Test
    fun `current streak counts back from today`() {
        val days = setOf(5L, 6L, 7L, 8L)
        assertEquals(4, WeightStats.currentStreakDays(days, 8))
    }

    @Test
    fun `an unlogged today does not break a streak that ran through yesterday`() {
        val days = setOf(5L, 6L, 7L, 8L)
        assertEquals(4, WeightStats.currentStreakDays(days, 9))
    }

    @Test
    fun `current streak restarts after a missed day`() {
        val days = setOf(5L, 6L, 8L)
        assertEquals(1, WeightStats.currentStreakDays(days, 8))
        assertEquals(0, WeightStats.currentStreakDays(setOf(5L, 6L), 8))
    }

    @Test
    fun `streaks are zero without entries`() {
        assertEquals(0, WeightStats.currentStreakDays(emptySet(), 10))
        assertEquals(0, WeightStats.bestStreakDays(emptySet()))
    }

    @Test
    fun `best streak is the longest run of consecutive days`() {
        val days = setOf(1L, 2L, 3L, 5L, 6L, 7L, 8L, 9L, 12L)
        assertEquals(5, WeightStats.bestStreakDays(days))
        assertEquals(1, WeightStats.bestStreakDays(setOf(3L)))
    }

    @Test
    fun `weekly count is zero under a day and rounds the rest up`() {
        assertEquals(0, WeightStats.weeksFromDays(0.0))
        assertEquals(0, WeightStats.weeksFromDays(0.5))
        assertEquals(1, WeightStats.weeksFromDays(3.0))
        assertEquals(2, WeightStats.weeksFromDays(8.0))
        assertEquals(12, WeightStats.weeksFromDays(84.0))
    }

    @Test
    fun `summary reads the whole journal in one pass`() {
        val entries = listOf(entry(0, 80_000.0), entry(0, 82_000.0), entry(1, 79_000.0))
        val points = TrendSmoothing.weightDailyAverages(entries, zone)
        val summary = WeightStats.summary(
            points = points,
            strength = TrendSmoothStrength.NONE,
            todayEpochDay = LocalDate.of(2026, 1, 2).toEpochDay(),
            latest = entries.maxByOrNull { it.loggedAtIso },
            targetGrams = 70_000.0,
            heightCm = 175.0,
            zone = zone,
        )
        assertEquals(80_000.0, summary.medianGrams!!, 1e-9)
        assertEquals(79_000.0, summary.min!!.value, 1e-9)
        assertEquals(LocalDate.of(2026, 1, 2).toEpochDay(), summary.min.day)
        assertEquals(81_000.0, summary.max!!.value, 1e-9)
        assertEquals(2, summary.currentStreak)
        assertEquals(2, summary.bestStreak)
        assertEquals(25.8, kotlin.math.round(summary.bmi!! * 10) / 10, 1e-9)
        assertEquals(WeightStats.BmiCategory.OVER, summary.bmiCategory)
        assertEquals(1, summary.weeksToTarget)
        assertEquals(-14_000.0, summary.paceGramsWeek!!, 1e-6)
        assertNull(
            WeightStats.summary(
                emptyList(),
                TrendSmoothStrength.NONE,
                5,
                null,
                null,
                null,
                zone
            ).medianGrams
        )
    }

    @Test
    fun `milestone fires only when crossed`() {
        assertEquals(7, WeightStats.milestoneReached(6, 7))
        assertNull(WeightStats.milestoneReached(7, 8))
        assertEquals(30, WeightStats.milestoneReached(29, 30))
        assertEquals(100, WeightStats.milestoneReached(99, 365))
        assertNull(WeightStats.milestoneReached(0, 6))
        assertNull(WeightStats.milestoneReached(365, 365))
    }
}
