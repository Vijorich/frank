package app.frank.nutrition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class NutritionEngineTest {

    private val utc = ZoneOffset.UTC

    private fun meal(
        id: String,
        description: String,
        type: String,
        calories: Double? = null,
        proteinG: Double? = null,
        fiberG: Double? = null,
        sugarG: Double? = null,
        loggedAtIso: String = "2026-01-05T08:00:00Z",
    ) = Meal(
        id = id,
        description = description,
        mealType = type,
        calories = calories,
        proteinG = proteinG,
        fiberG = fiberG,
        sugarG = sugarG,
        loggedAtIso = loggedAtIso,
    )

    @Test
    fun `buckets include empty days`() {
        val meals = listOf(meal("1", "Oats", "breakfast", 400.0, 20.0, 8.0, 10.0))
        val buckets = buildDailyBuckets(meals, emptyList(), "2026-01-01", "2026-01-03", utc)
        assertEquals(3, buckets.size)
        assertEquals("2026-01-01", buckets[0].date)
        assertTrue(buckets[0].meals.isEmpty())
        assertEquals("2026-01-03", buckets[2].date)
    }

    @Test
    fun `meal on day is bucketed by its date`() {
        val meals =
            listOf(meal("1", "Oats", "breakfast", 400.0, loggedAtIso = "2026-01-02T08:00:00Z"))
        val buckets = buildDailyBuckets(meals, emptyList(), "2026-01-01", "2026-01-03", utc)
        assertEquals(400.0, buckets[1].calories, 0.0)
        assertEquals(0.0, buckets[0].calories, 0.0)
        assertEquals(setOf("breakfast"), buckets[1].mealTypes)
    }

    @Test
    fun `day carries is null aware`() {
        val withFiber = listOf(meal("1", "A", "lunch", fiberG = 5.0))
        val without = listOf(meal("2", "B", "lunch", fiberG = null))
        assertTrue(dayCarries(withFiber, FIBER))
        assertEquals(false, dayCarries(without, FIBER))
    }

    @Test
    fun `covered daily average skips missing days`() {
        val day1 = listOf(meal("1", "A", "lunch", fiberG = 10.0))
        val day2 = listOf(meal("2", "B", "lunch", fiberG = null))
        val day3 = listOf(meal("3", "C", "lunch", fiberG = 20.0))
        val (avg, days) = coveredDailyAverage(listOf(day1, day2, day3), FIBER)
        assertEquals(15.0, avg ?: 0.0, 0.01)
        assertEquals(2, days)
    }

    @Test
    fun `trends reports streaks and averages`() {
        val meals = listOf(
            meal(
                "m1",
                "Food 1",
                "lunch",
                2000.0,
                100.0,
                25.0,
                40.0,
                loggedAtIso = "2026-01-01T12:00:00Z"
            ),
            meal(
                "m2",
                "Food 2",
                "lunch",
                2000.0,
                100.0,
                25.0,
                40.0,
                loggedAtIso = "2026-01-02T12:00:00Z"
            ),
            meal(
                "m3",
                "Food 3",
                "lunch",
                2000.0,
                100.0,
                25.0,
                40.0,
                loggedAtIso = "2026-01-03T12:00:00Z"
            ),
        )
        val buckets = buildDailyBuckets(meals, emptyList(), "2026-01-01", "2026-01-03", utc)
        val goals = NutritionGoals(dailyCalories = 2000.0, dailyProteinG = 100.0)
        val text = computeTrends(buckets, goals)
        assertTrue(text.contains("Trends · 2026-01-01 to 2026-01-03 (3 days)"))
        assertTrue(text.contains("Days with any log: 3/3 (100%)"))
        assertTrue(text.contains("Current logging streak: 3 days"))
        assertTrue(text.contains("Longest logging streak: 3 days"))
        assertTrue(text.contains("Days within ±10% of target: 3/3"))
    }

    @Test
    fun `trends empty range`() {
        assertEquals("No data in range.", computeTrends(emptyList(), null))
    }

    @Test
    fun `weight trend latest change and moving average`() {
        val entries = listOf(
            WeightEntry("1", 80_000.0, "2026-01-01T08:00:00Z"),
            WeightEntry("2", 79_000.0, "2026-01-08T08:00:00Z"),
        )
        val text = computeWeightTrend(entries, "2026-01-01", "2026-01-08", utc, 75_000.0, "kg")
        assertTrue(text.contains("Latest: 79 kg (on 2026-01-08)"))
        assertTrue(text.contains("Change over range: -1 kg (from 80 kg on 2026-01-01)"))
        assertTrue(text.contains("7-day: 79 kg"))
        assertTrue(text.contains("4 kg to lose to reach target of 75 kg"))
    }

    @Test
    fun `weight trend no entries`() {
        assertEquals(
            "No weight logged between 2026-01-01 and 2026-01-08.",
            computeWeightTrend(emptyList(), "2026-01-01", "2026-01-08", utc, null, "kg"),
        )
    }

    @Test
    fun `patternsReportPresenceRates`() {
        val meals = listOf(
            meal("1", "Breakfast", "breakfast", 400.0, loggedAtIso = "2026-01-01T08:00:00Z"),
            meal("2", "Lunch", "lunch", 700.0, loggedAtIso = "2026-01-01T13:00:00Z"),
            meal("3", "Early dinner", "dinner", 750.0, loggedAtIso = "2026-01-01T19:00:00Z"),
            meal("4", "Breakfast2", "breakfast", 450.0, loggedAtIso = "2026-01-02T08:00:00Z"),
            meal("5", "Late dinner", "dinner", 800.0, loggedAtIso = "2026-01-02T21:00:00Z"),
        )
        val buckets = buildDailyBuckets(meals, emptyList(), "2026-01-01", "2026-01-02", utc)
        val text = computeMealPatterns(buckets, utc)
        assertTrue(text.contains("breakfast: 2/2 days (100%)"))
        assertTrue(text.contains("Late-dinner effect (dinner ≥ 20:00 local)"))
    }

    @Test
    fun `digest mentions tracked body metrics`() {
        val meals =
            listOf(meal("1", "A", "lunch", 2000.0, 100.0, loggedAtIso = "2026-01-01T12:00:00Z"))
        val buckets = buildDailyBuckets(meals, emptyList(), "2026-01-01", "2026-01-07", utc)
        val measurements =
            listOf(MeasurementEntry("m1", MetricKind.WAIST, 830.0, "2026-01-02T12:00:00Z", "k"))
        val text =
            computeWeeklyDigest(buckets, NutritionGoals(), measurements = measurements, zone = utc)
        assertTrue(text.contains("Body metrics:"))
        assertTrue(text.contains("  Waist: 83 cm (logged 2026-01-02)"))
    }

    @Test
    fun `digest without body data stays without the section`() {
        val meals =
            listOf(meal("1", "A", "lunch", 2000.0, 100.0, loggedAtIso = "2026-01-01T12:00:00Z"))
        val buckets = buildDailyBuckets(meals, emptyList(), "2026-01-01", "2026-01-07", utc)
        assertTrue(!computeWeeklyDigest(buckets, NutritionGoals()).contains("Body metrics:"))
    }

    @Test
    fun `patterns mention tracked body metrics`() {
        val meals =
            listOf(meal("1", "Breakfast", "breakfast", 400.0, loggedAtIso = "2026-01-01T08:00:00Z"))
        val buckets = buildDailyBuckets(meals, emptyList(), "2026-01-01", "2026-01-02", utc)
        val measurements =
            listOf(MeasurementEntry("m1", MetricKind.BODY_FAT, 185.0, "2026-01-02T12:00:00Z", "k"))
        val text = computeMealPatterns(buckets, utc, measurements = measurements)
        assertTrue(text.contains("Body metrics:"))
        assertTrue(text.contains("  Body fat: 18.5 % (logged 2026-01-02)"))
    }

    @Test
    fun `weight trend mentions tracked body metrics`() {
        val entries = listOf(WeightEntry("1", 80_000.0, "2026-01-01T08:00:00Z"))
        val measurements =
            listOf(MeasurementEntry("m1", MetricKind.WAIST, 830.0, "2026-01-02T12:00:00Z", "k"))
        val text = computeWeightTrend(
            entries, "2026-01-01", "2026-01-08", utc, null, "kg",
            measurements = measurements,
        )
        assertTrue(text.contains("Body metrics:"))
        assertTrue(text.contains("  Waist: 83 cm (logged 2026-01-02)"))
    }

    @Test
    fun `bodyMetricLines follow catalog order and skip weight`() {
        val entries = listOf(
            MeasurementEntry("w", MetricKind.WEIGHT, 75_000.0, "2026-01-02T10:00:00Z", ""),
            MeasurementEntry("h", MetricKind.HIP, 980.0, "2026-01-03T10:00:00Z", ""),
            MeasurementEntry("wa", MetricKind.WAIST, 830.0, "2026-01-01T10:00:00Z", ""),
            MeasurementEntry("wb", MetricKind.WAIST, 835.0, "2026-01-02T10:00:00Z", ""),
        )
        val lines = bodyMetricLines(entries, NarrativeTexts.English, utc, DisplayUnits("cm", "kg"))
        assertEquals(
            listOf("  Waist: 83.5 cm (logged 2026-01-02)", "  Hip: 98 cm (logged 2026-01-03)"),
            lines,
        )
    }

    @Test
    fun `weekly digest averages and best day`() {
        val meals = listOf(
            meal(
                "1",
                "A",
                "lunch",
                2000.0,
                100.0,
                fiberG = 25.0,
                sugarG = 40.0,
                loggedAtIso = "2026-01-01T12:00:00Z"
            ),
            meal(
                "2",
                "B",
                "lunch",
                2600.0,
                110.0,
                fiberG = 30.0,
                sugarG = 50.0,
                loggedAtIso = "2026-01-02T12:00:00Z"
            ),
        )
        val buckets = buildDailyBuckets(meals, emptyList(), "2026-01-01", "2026-01-07", utc)
        val goals = NutritionGoals(dailyCalories = 2200.0, dailyProteinG = 100.0)
        val text = computeWeeklyDigest(buckets, goals)
        assertTrue(text.contains("Logged 2/7 days, 2 meals total."))
        assertTrue(text.contains("Daily averages (per calendar day; 2 of 7 days logged):"))
        assertTrue(text.contains("Best day: 2026-01-01 (2000 kcal, 100g P)"))
        assertTrue(text.contains("Roughest day: 2026-01-02 (2600 kcal, 110g P)"))
    }

    @Test
    fun `weekly digest suppresses fiber without data`() {
        val meals = listOf(meal("1", "A", "lunch", 2000.0, loggedAtIso = "2026-01-01T12:00:00Z"))
        val buckets = buildDailyBuckets(meals, emptyList(), "2026-01-01", "2026-01-07", utc)
        val text = computeWeeklyDigest(buckets, NutritionGoals())
        assertTrue(!text.contains("Fiber:"))
    }

    @Test
    fun `weekly digest formats dates through the formatter`() {
        val meals =
            listOf(meal("1", "A", "lunch", 2000.0, 100.0, loggedAtIso = "2026-01-01T12:00:00Z"))
        val buckets = buildDailyBuckets(meals, emptyList(), "2026-01-01", "2026-01-07", utc)
        val text = computeWeeklyDigest(
            buckets,
            NutritionGoals(dailyCalories = 2200.0),
            formatDate = { "D:$it" },
        )
        assertTrue(text.contains("Weekly digest · D:2026-01-01 to D:2026-01-07"))
        assertTrue(text.contains("Best day: D:2026-01-01 (2000 kcal, 100g P)"))
    }

    @Test
    fun `trends day of week section follows week start`() {
        val meals =
            listOf(meal("m1", "Food", "lunch", 2000.0, loggedAtIso = "2026-01-01T12:00:00Z"))
        val buckets = buildDailyBuckets(meals, emptyList(), "2026-01-01", "2026-01-01", utc)

        val fromThursday = computeTrends(buckets, null, weekStart = java.time.DayOfWeek.THURSDAY)
        val thursdaySection = fromThursday.substringAfter("Day-of-week calorie averages:")
        assertTrue(thursdaySection.lines().first { it.isNotBlank() }.contains("2000 kcal avg"))

        val fromSunday = computeTrends(buckets, null)
        val sundaySection = fromSunday.substringAfter("Day-of-week calorie averages:")
        assertTrue(sundaySection.lines().first { it.isNotBlank() }.endsWith(": no data"))
    }
}
