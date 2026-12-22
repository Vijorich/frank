package app.frank.nutrition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
import java.util.Locale

/**
 * Item 16 of the number-formatting audit: the shared narrative builders print
 * every figure through their `formatNumber` parameter. The default [machineNumber]
 * keeps the model-facing text ASCII (coach prompts, tool results), while a UI
 * caller passing [uiNumber] gets the app locale's decimal separator — the weekly
 * digest notification and the analytics card read `1850,5` on a Russian device
 * instead of `1850.5`.
 */
class NarrativeNumberFormatTest {

    private val utc = ZoneOffset.UTC
    private val ru: Locale = Locale.forLanguageTag("ru")

    private fun meal(
        id: String,
        type: String,
        calories: Double? = null,
        proteinG: Double? = null,
        caffeineMg: Double? = null,
        sodiumMg: Double? = null,
        loggedAtIso: String,
    ) = Meal(
        id = id,
        description = id,
        mealType = type,
        calories = calories,
        proteinG = proteinG,
        caffeineMg = caffeineMg,
        sodiumMg = sodiumMg,
        loggedAtIso = loggedAtIso,
    )

    /** One 2000 kcal / 100 g protein / 150 mg caffeine / 2000 mg sodium day on each
     *  of the seven days, plus 500 ml of water per day, so every nutrient line and
     *  the water line carry data with a whole average. */
    private fun week(): List<DailyBucket> {
        val meals = (1..7).map {
            meal(
                "$it",
                "lunch",
                2000.0,
                100.0,
                caffeineMg = 150.0,
                sodiumMg = 2000.0,
                loggedAtIso = "2026-01-0${it}T12:00:00Z",
            )
        }
        val water = (1..7).map { WaterEntry("w$it", 500, "2026-01-0${it}T09:00:00Z") }
        return buildDailyBuckets(meals, water, "2026-01-01", "2026-01-07", utc)
    }

    private fun russianUnits(): NarrativeTexts = NarrativeTexts.English.copy(
        kcalUnit = { "ккал" },
        gramUnit = { "г" },
        milligramUnit = { "мг" },
        milliliterUnit = { "мл" },
    )

    @Test
    fun `english narrative texts carry the unit tokens`() {
        val texts = NarrativeTexts.English
        assertEquals("kcal", texts.kcalUnit())
        assertEquals("g", texts.gramUnit())
        assertEquals("mg", texts.milligramUnit())
        assertEquals("ml", texts.milliliterUnit())
    }

    @Test
    fun `digest unit tokens follow the texts`() {
        val buckets = week()
        val goals =
            NutritionGoals(dailyCalories = 2200.0, dailyProteinG = 140.0, dailyWaterMl = 2000)

        val english = computeWeeklyDigest(buckets, goals, zone = utc)
        assertTrue(english.contains("Calories: 2000 kcal / 2200 kcal (91%)"))
        assertTrue(english.contains("Protein: 100g / 140g (71%)"))
        assertTrue(english.contains("Water: 500 ml / 2000 ml (25%)"))

        val localized =
            computeWeeklyDigest(buckets, goals, texts = russianUnits(), zone = utc)
        assertTrue(localized.contains("Calories: 2000 ккал / 2200 ккал (91%)"))
        assertTrue(localized.contains("Protein: 100г / 140г (71%)"))
        assertTrue(localized.contains("Water: 500 мл / 2000 мл (25%)"))
    }

    @Test
    fun `trends unit tokens follow the texts`() {
        val buckets = week()
        val goals = NutritionGoals(dailyCalories = 2200.0, dailyProteinG = 140.0)

        val english = computeTrends(buckets, goals)
        assertTrue(english.contains("7d avg: 2000 kcal"))
        assertTrue(english.contains("7d avg: 150 mg"))
        assertTrue(english.contains("7d avg: 500 ml"))

        val localized = computeTrends(buckets, goals, texts = russianUnits())
        assertTrue(localized.contains("7d avg: 2000 ккал"))
        assertTrue(localized.contains("7d avg: 100г"))
        assertTrue(localized.contains("7d avg: 150 мг"))
        assertTrue(localized.contains("7d avg: 2000 мг"))
        assertTrue(localized.contains("7d avg: 500 мл"))
    }

    @Test
    fun `digest prints goal and body figures through the ui formatter`() {
        val buckets = buildDailyBuckets(
            listOf(meal("1", "lunch", 1850.5, 100.0, loggedAtIso = "2026-01-01T12:00:00Z")),
            emptyList(),
            "2026-01-01",
            "2026-01-07",
            utc,
        )
        val goals = NutritionGoals(dailyCalories = 1850.5)
        val measurements =
            listOf(MeasurementEntry("m1", MetricKind.WAIST, 835.0, "2026-01-02T12:00:00Z", "k"))

        val machine = computeWeeklyDigest(
            buckets,
            goals,
            measurements = measurements,
            zone = utc,
        )
        // 1850.5 kcal over seven calendar days averages 264; the goal keeps its half.
        assertTrue(machine.contains("Calories: 264 kcal / 1850.5 kcal (14%)"))
        assertTrue(machine.contains("  Waist: 83.5 cm (logged 2026-01-02)"))

        val localized = computeWeeklyDigest(
            buckets,
            goals,
            measurements = measurements,
            zone = utc,
            formatNumber = uiNumber(ru),
        )
        assertTrue(localized.contains("Calories: 264 kcal / 1850,5 kcal (14%)"))
        assertTrue(localized.contains("  Waist: 83,5 cm (logged 2026-01-02)"))
    }

    @Test
    fun `trends prints one-decimal stats through the ui formatter`() {
        val buckets = buildDailyBuckets(
            listOf(meal("1", "lunch", 2000.0, 112.5, loggedAtIso = "2026-01-01T12:00:00Z")),
            emptyList(),
            "2026-01-01",
            "2026-01-07",
            utc,
        )

        assertTrue(computeTrends(buckets, null).contains("7d avg: 112.5g"))
        assertTrue(
            computeTrends(buckets, null, formatNumber = uiNumber(ru))
                .contains("7d avg: 112,5g")
        )
    }

    @Test
    fun `patterns body lines follow the ui formatter`() {
        val buckets = buildDailyBuckets(
            listOf(meal("1", "breakfast", 400.0, loggedAtIso = "2026-01-01T08:00:00Z")),
            emptyList(),
            "2026-01-01",
            "2026-01-02",
            utc,
        )
        val measurements =
            listOf(MeasurementEntry("m1", MetricKind.BODY_FAT, 185.0, "2026-01-02T12:00:00Z", "k"))

        val machine = computeMealPatterns(buckets, utc, measurements = measurements)
        assertTrue(machine.contains("  Body fat: 18.5 % (logged 2026-01-02)"))

        val localized = computeMealPatterns(
            buckets,
            utc,
            measurements = measurements,
            formatNumber = uiNumber(ru),
        )
        assertTrue(localized.contains("  Body fat: 18,5 % (logged 2026-01-02)"))
        assertTrue(localized.contains("breakfast: 1/1 days (100%)"))
    }

    @Test
    fun `weight trend prints figures through the ui formatter`() {
        val entries = listOf(WeightEntry("1", 78_550.0, "2026-01-01T08:00:00Z"))

        val machine = computeWeightTrend(entries, "2026-01-01", "2026-01-08", utc, 75_000.0, "kg")
        assertTrue(machine.contains("Latest: 78.6 kg (on 2026-01-01)"))
        assertTrue(machine.contains("3.6 kg to lose to reach target of 75 kg"))

        val localized = computeWeightTrend(
            entries,
            "2026-01-01",
            "2026-01-08",
            utc,
            75_000.0,
            "kg",
            formatNumber = uiNumber(ru),
        )
        assertTrue(localized.contains("Latest: 78,6 kg (on 2026-01-01)"))
        assertTrue(localized.contains("3,6 kg to lose to reach target of 75 kg"))
    }

    @Test
    fun `body metric lines print values through the ui formatter`() {
        val entries =
            listOf(MeasurementEntry("m1", MetricKind.WAIST, 835.0, "2026-01-02T12:00:00Z", "k"))

        assertEquals(
            listOf("  Waist: 83.5 cm (logged 2026-01-02)"),
            bodyMetricLines(entries, NarrativeTexts.English, utc, DisplayUnits("cm", "kg")),
        )
        assertEquals(
            listOf("  Waist: 83,5 cm (logged 2026-01-02)"),
            bodyMetricLines(
                entries,
                NarrativeTexts.English,
                utc,
                DisplayUnits("cm", "kg"),
                formatNumber = uiNumber(ru),
            ),
        )
    }
}
