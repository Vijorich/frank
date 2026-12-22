package app.frank.nutrition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class InsightEngineTest {

    private fun day(offset: Long, start: String = "2026-09-01"): String =
        LocalDate.parse(start).plusDays(offset).toString()

    private fun series(n: Int, start: String = "2026-09-01", value: (Int) -> Double): List<DailyPoint> =
        (0 until n).map { DailyPoint(LocalDate.parse(start).plusDays(it.toLong()).toString(), value(it)) }

    @Test
    fun `a steady deficit yields the pace line with the target pace`() {
        val inputs = InsightEngine.InsightInputs(
            weightGramsByDay = series(28) { 80_000.0 - 60.0 * it },
            intakeKcalByDay = series(28) { 2500.0 },
            goals = NutritionGoals(weeklyWeightChangeKg = -0.5),
        )
        val lines = InsightEngine.compute(inputs)
        assertEquals(1, lines.size)
        assertTrue(lines[0].startsWith("Weight trend: -0.4 kg/week"))
        assertTrue(lines[0].contains("target pace -0.5 kg/week"))
    }

    @Test
    fun `the composition line splits fat and lean and shares the lean fraction`() {
        val inputs = InsightEngine.InsightInputs(
            weightGramsByDay = listOf(DailyPoint(day(0), 80_000.0), DailyPoint(day(27), 78_000.0)),
            bodyFatPermilleByDay = listOf(DailyPoint(day(0), 250.0), DailyPoint(day(27), 230.0)),
        )
        val lines = InsightEngine.compute(inputs)
        assertEquals(1, lines.size)
        assertTrue(lines[0].contains("weight -2 kg"))
        assertTrue(lines[0].contains("fat -2.1 kg"))
        assertTrue(lines[0].contains("lean +0.1 kg"))
    }

    @Test
    fun `weight loss without waist movement is flagged as a possible non-fat loss`() {
        val inputs = InsightEngine.InsightInputs(
            weightGramsByDay = listOf(DailyPoint(day(0), 80_000.0), DailyPoint(day(27), 78_000.0)),
            waistMmByDay = listOf(DailyPoint(day(0), 900.0), DailyPoint(day(27), 895.0)),
        )
        val lines = InsightEngine.compute(inputs)
        assertTrue(lines.any { it.startsWith("Weight is down") && it.contains("waist is not shrinking") })
    }

    @Test
    fun `a stale waist series cannot contradict a recent weight trend`() {
        val inputs = InsightEngine.InsightInputs(
            weightGramsByDay = listOf(DailyPoint(day(0), 80_000.0), DailyPoint(day(27), 78_000.0)),
            waistMmByDay = listOf(DailyPoint(day(0), 900.0), DailyPoint(day(10), 895.0)),
        )
        assertEquals(0, InsightEngine.compute(inputs).size)
    }

    @Test
    fun `the waist divergence line respects the imperial length unit`() {
        val inputs = InsightEngine.InsightInputs(
            weightGramsByDay = listOf(DailyPoint(day(0), 80_000.0), DailyPoint(day(27), 78_000.0)),
            waistMmByDay = listOf(DailyPoint(day(0), 900.0), DailyPoint(day(27), 905.0)),
            units = DisplayUnits(length = "in", weight = "lb"),
        )
        val lines = InsightEngine.compute(inputs)
        assertEquals(1, lines.size)
        assertTrue(lines[0].contains("+0.2 in)"))
    }

    @Test
    fun `a sustained resting HR rise over the personal baseline is reported with the delta`() {
        val inputs = InsightEngine.InsightInputs(
            restingHrByDay = (1..30).map {
                DailyPoint(day(it.toLong() - 1), if (it >= 28) 70.0 else 60.0)
            },
        )
        val lines = InsightEngine.compute(inputs)
        assertEquals(1, lines.size)
        assertTrue(lines[0].contains("Resting HR 70 bpm (median of the last 3 days)"))
        assertTrue(lines[0].contains("27-day baseline 60 bpm (+10)"))
    }

    @Test
    fun `a single-day resting HR spike stays silent`() {
        val inputs = InsightEngine.InsightInputs(
            restingHrByDay = (1..30).map {
                DailyPoint(day(it.toLong() - 1), if (it == 30) 70.0 else 60.0)
            },
        )
        assertEquals(0, InsightEngine.compute(inputs).size)
    }

    @Test
    fun `a rise sustained long enough to own the baseline stays silent`() {
        // 20 elevated days out of 30: the median baseline absorbs the rise, so
        // the "sustained deviation" is ~0 and no line fires.
        val inputs = InsightEngine.InsightInputs(
            restingHrByDay = (1..30).map {
                DailyPoint(day(it.toLong() - 1), if (it >= 11) 70.0 else 60.0)
            },
        )
        assertEquals(0, InsightEngine.compute(inputs).size)
    }

    @Test
    fun `sleep debt below three hours stays silent`() {
        val inputs = InsightEngine.InsightInputs(
            sleepMinutesByDay = series(7) { 400.0 },
        )
        assertEquals(0, InsightEngine.compute(inputs).size)
    }

    @Test
    fun `a single logged short night stays silent`() {
        val inputs = InsightEngine.InsightInputs(
            sleepMinutesByDay = listOf(DailyPoint(day(6), 240.0)),
        )
        assertEquals(0, InsightEngine.compute(inputs).size)
    }

    @Test
    fun `five short nights are enough to report the debt`() {
        val inputs = InsightEngine.InsightInputs(
            sleepMinutesByDay = series(5) { 330.0 },
        )
        val lines = InsightEngine.compute(inputs)
        assertEquals(1, lines.size)
        assertTrue(lines[0].contains("over the last 5 nights"))
    }

    @Test
    fun `a week of short nights reports the debt`() {
        val inputs = InsightEngine.InsightInputs(
            sleepMinutesByDay = series(7) { 330.0 },
        )
        val lines = InsightEngine.compute(inputs)
        assertEquals(1, lines.size)
        assertTrue(lines[0].contains("avg 5 h 30 min"))
        assertTrue(lines[0].contains("below the 7 h/night minimum"))
    }

    @Test
    fun `the visceral band change line names the vendor band`() {
        val inputs = InsightEngine.InsightInputs(
            visceralLevelByDay = listOf(DailyPoint(day(0), 8.0), DailyPoint(day(20), 12.0)),
        )
        val lines = InsightEngine.compute(inputs)
        assertEquals(1, lines.size)
        assertTrue(lines[0].contains("Visceral level 12 (up from 8"))
        assertTrue(lines[0].contains("elevated band (10-14)"))
    }

    @Test
    fun `a fast daily jump with high sodium reads as water retention`() {
        val inputs = InsightEngine.InsightInputs(
            weightGramsByDay = (0..8).map { DailyPoint(day(it.toLong()), 80_000.0) } +
                DailyPoint(day(9), 81_500.0),
            goals = NutritionGoals(dailySodiumMg = 2300.0),
            sodiumAvgMg = 3600.0,
        )
        val lines = InsightEngine.compute(inputs)
        assertEquals(1, lines.size)
        assertTrue(lines[0].contains("jumped to"))
        assertTrue(lines[0].contains("water retention, not fat"))
    }

    @Test
    fun `a fast daily jump without a sodium or water trigger stays silent`() {
        val inputs = InsightEngine.InsightInputs(
            weightGramsByDay = (0..8).map { DailyPoint(day(it.toLong()), 80_000.0) } +
                DailyPoint(day(9), 81_500.0),
            goals = NutritionGoals(dailySodiumMg = 2300.0),
            sodiumAvgMg = 2100.0,
        )
        assertEquals(0, InsightEngine.compute(inputs).size)
    }

    @Test
    fun `the luteal phase line explains retention and appetite`() {
        val inputs = InsightEngine.InsightInputs(
            cycle = CyclePhase.CycleInfo(22, CyclePhase.Phase.LUTEAL, 28),
        )
        val lines = InsightEngine.compute(inputs)
        assertEquals(1, lines.size)
        assertTrue(lines[0].contains("Cycle day 22 of ~28 (luteal phase)"))
    }

    @Test
    fun `the insight list is capped so the snapshot stays compact`() {
        val inputs = InsightEngine.InsightInputs(
            weightGramsByDay = series(28) { 80_000.0 - 60.0 * it },
            intakeKcalByDay = series(28) { 2500.0 },
            bodyFatPermilleByDay = listOf(DailyPoint(day(0), 250.0), DailyPoint(day(27), 230.0)),
            waistMmByDay = listOf(DailyPoint(day(0), 900.0), DailyPoint(day(27), 895.0)),
            restingHrByDay = (1..30).map {
                DailyPoint(day(it.toLong() - 1), if (it >= 28) 70.0 else 60.0)
            },
            sleepMinutesByDay = series(7) { 330.0 },
            visceralLevelByDay = listOf(DailyPoint(day(0), 8.0), DailyPoint(day(20), 12.0)),
            goals = NutritionGoals(weeklyWeightChangeKg = -0.5),
            cycle = CyclePhase.CycleInfo(22, CyclePhase.Phase.LUTEAL, 28),
        )
        val lines = InsightEngine.compute(inputs)
        assertEquals(InsightEngine.MAX_LINES, lines.size)
    }
}
