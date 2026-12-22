package app.frank.chatwidgets

import app.frank.nutrition.GoalLimit
import app.frank.nutrition.NO_VALUE
import app.frank.nutrition.NutritionGoals
import app.frank.nutrition.goalsPayload
import app.frank.widgetpayload.TrendsDay
import app.frank.widgetpayload.WeightDay
import app.frank.widgetpayload.WidgetGoals
import app.frank.widgetpayload.WidgetTotals
import app.frank.widgetpayload.toStructuredContent
import app.frank.widgetpayload.widgetRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class WidgetPayloadsTest {

    private val en = Locale.US

    @Test
    fun `widgetRange accepts only the three presets`() {
        assertEquals(7, widgetRange(7))
        assertEquals(14, widgetRange(14))
        assertEquals(30, widgetRange(30))
        assertEquals(30, widgetRange(null))
        assertEquals(30, widgetRange(45))
    }

    @Test
    fun `macroBits floors and ceilings follow the widget rules`() {
        val floor = macroBits(150.0, 160.0, ceiling = false)
        assertEquals(150.0 / 160 * 100, floor.pct ?: 0.0, 0.0001)
        assertFalse(floor.over)

        val overCeiling = macroBits(61.3, 45.0, ceiling = true)
        assertTrue(overCeiling.over)

        val zeroCeiling = macroBits(5.0, 0.0, ceiling = true)
        assertTrue(zeroCeiling.over)
        val zeroFloor = macroBits(5.0, 0.0, ceiling = false)
        assertNull(zeroFloor.pct)
        assertEquals(0f, zeroFloor.frac)

        val noGoal = macroBits(200.0, null, ceiling = false)
        assertNull(noGoal.pct)
        assertEquals(0f, noGoal.frac)
    }

    @Test
    fun `goal payload encodes hard ceilings as an array`() {
        val goals = NutritionGoals(
            dailyCalories = 2000.0,
            dailySugarG = 25.0,
            hardCeilings = listOf(GoalLimit.CALORIES, GoalLimit.SUGAR),
        )
        val json = goalsPayload(goals)!!.toStructuredContent().toString()
        val parsed = parseWidgetPayload<WidgetGoals>(json)

        assertEquals(listOf("CALORIES", "SUGAR"), parsed!!.hardCeilings)
        assertTrue(parsed.isHardCeiling(GoalLimit.SUGAR))
    }

    @Test
    fun `goal payload keeps a fractional calorie goal`() {
        val goals = NutritionGoals(dailyCalories = 2200.7)
        val json = goalsPayload(goals)!!.toStructuredContent().toString()
        val parsed = parseWidgetPayload<WidgetGoals>(json)

        // The goal is a Double end to end: rounding it here made a stored card
        // disagree with the same goal rendered from the live store.
        assertEquals(2200.7, parsed!!.calories!!, 0.0)
    }

    @Test
    fun `absent optional nutrients stay null instead of becoming zero`() {
        val parsed = parseWidgetPayload<WidgetTotals>(
            """{"calories":500,"protein_g":null,"water_ml":250}"""
        )!!

        assertEquals(500.0, parsed.calories!!, 0.0)
        assertNull(parsed.proteinG)
        assertEquals(250, parsed.waterMl)
    }

    @Test
    fun `weight marker positions pad the scale and collapse at target`() {
        val at = weightMarkerPositions(75.0, 75.0)
        assertEquals(0.5f, at.current)
        assertEquals(0.5f, at.target)

        val spread = weightMarkerPositions(78.4, 75.0)
        assertEquals(77.8f, spread.current, 0.5f)
        assertEquals(22.2f, spread.target, 0.5f)
    }

    @Test
    fun `recorded average divides by recording days only`() {
        val days = listOf(
            trendsDay(calories = 2000.0, fiber = 10.0),
            trendsDay(calories = 1000.0, fiber = null),
            trendsDay(calories = 1500.0, fiber = 20.0),
        )
        assertEquals(15.0, recordedAverage(days) { it.fiberG } ?: 0.0, 0.0001)
        assertEquals(1500.0, recordedAverage(days) { it.calories } ?: 0.0, 0.0001)
        assertNull(recordedAverage(days) { it.caffeineMg })
    }

    @Test
    fun `trends day counts as logged on any recorded nutrient`() {
        assertTrue(trendsDayHasData(trendsDay(calories = 500.0)))
        assertTrue(trendsDayHasData(trendsDay(calories = 0.0, waterMl = 250)))
        assertTrue(trendsDayHasData(trendsDay(fiber = 3.0)))
        assertTrue(trendsDayHasData(trendsDay(sugar = 2.0)))
    }

    @Test
    fun `weight slice keeps days inside the trailing window`() {
        val days = listOf(
            WeightDay("2026-06-01", 81.0),
            WeightDay("2026-07-01", 80.0),
            WeightDay("2026-07-05", 78.9),
            WeightDay("2026-07-11", 78.5),
        )
        val slice = weightSlice(days, endDate = "2026-07-11", range = 7)
        assertEquals(listOf("2026-07-05", "2026-07-11"), slice.map { it.date })
        assertEquals(3, weightSlice(days, null, 30).size)
    }

    @Test
    fun `summary range puts both window ends in the user's date format`() {
        assertEquals(
            "05.07.2026 – 07.07.2026",
            summaryRangeLabel("2026-07-05", "2026-07-07", "dd.MM.yyyy", en),
        )
        // No same-month abbreviation and no year dropped: the setting decides the
        // shape of a date, and it may put the year first or last.
        assertEquals(
            "2026-07-05 – 2026-07-05",
            summaryRangeLabel("2026-07-05", "2026-07-05", "iso", en),
        )
        assertEquals(
            "28.06.2026 – 04.07.2026",
            summaryRangeLabel("2026-06-28", "2026-07-04", "dd.MM.yyyy", en),
        )
    }

    @Test
    fun `day label follows the date setting and degrades to the raw string`() {
        assertEquals("not-a-date", dayLabel("not-a-date", "iso", en))
        assertEquals("10.07.2026", dayLabel("2026-07-10", "dd.MM.yyyy", en))
        assertEquals("2026-07-10", dayLabel("2026-07-10", "iso", en))
        assertEquals("07/10/2026", dayLabel("2026-07-10", "MM/dd/yyyy", en))
        assertEquals("", dayLabel(null, "iso", en))
    }

    @Test
    fun `number formats mirror the HTML toLocaleString forms`() {
        assertEquals("2,035", fmtInt(2035.4, en))
        assertEquals("26.4", fmt1(26.4, en))
        assertEquals("58", fmt1(58.0, en))
        assertEquals("78.0", w1(78.0, en))
        assertEquals("75.0", widgetWeight(75.0, null, en))
        assertEquals("75.05", widgetWeight(75.05, 0.05, en))
        assertEquals("+0.9", signedW1(0.9, null, en))
        assertEquals("−1.5", signedW1(-1.5, null, en))
        assertEquals("−1.55", signedW1(-1.55, 0.05, en))
    }

    @Test
    fun `non-finite values print the no-value placeholder`() {
        assertEquals(NO_VALUE, fmtInt(Double.NaN, en))
        assertEquals(NO_VALUE, fmt1(Double.POSITIVE_INFINITY, en))
        assertEquals(NO_VALUE, w1(Double.NEGATIVE_INFINITY, en))
        assertEquals(NO_VALUE, widgetWeight(Double.NaN, null, en))
        assertEquals(NO_VALUE, signedW1(Double.NaN, 0.05, en))
    }

    @Test
    fun `a value that rounds to zero keeps its zero form and loses no sign`() {
        assertEquals("0", fmtInt(-0.2, en))
        assertEquals("0", fmt1(-0.04, en))
        assertEquals("0.0", w1(-0.04, en))
        assertEquals("0.00", widgetWeight(-0.004, 0.05, en))
        assertEquals("0.0", signedW1(-0.04, null, en))
        // A delta that survives the rounding keeps its sign.
        assertEquals("−0.1", signedW1(-0.06, null, en))
    }

    private fun trendsDay(
        calories: Double? = null,
        fiber: Double? = null,
        sugar: Double? = null,
        waterMl: Int = 0,
    ): TrendsDay =
        TrendsDay(
            date = "2026-07-01",
            calories = calories,
            fiberG = fiber,
            sugarG = sugar,
            waterMl = waterMl,
        )
}
