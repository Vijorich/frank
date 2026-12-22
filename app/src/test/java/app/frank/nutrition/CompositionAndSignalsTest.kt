package app.frank.nutrition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class CompositionAndSignalsTest {

    private fun day(offsetFromStart: Long, start: String = "2026-09-01"): String =
        LocalDate.parse(start).plusDays(offsetFromStart).toString()

    @Test
    fun `a weight loss with falling body fat splits into fat and lean deltas`() {
        // 80 kg -> 78 kg, 25% -> 23% fat: fat 20 -> 17.94 kg, lean 60 -> 60.06 kg.
        val weights = listOf(DailyPoint(day(0), 80_000.0), DailyPoint(day(27), 78_000.0))
        val fat = listOf(DailyPoint(day(0), 250.0), DailyPoint(day(27), 230.0))
        val change = CompositionTrends.compositionChange(weights, fat)
        assertNotNull(change)
        assertEquals(-2.0, change!!.weightDeltaKg, 1e-9)
        assertEquals(-2.06, change.fatDeltaKg!!, 0.01)
        assertEquals(0.06, change.leanDeltaKg!!, 0.01)
        assertEquals(-0.03, change.leanShareOfLoss!!, 0.01)
    }

    @Test
    fun `a diet losing a quarter of the mass as lean shows a positive lean share`() {
        // 80 -> 78 kg with unchanged 25% fat: fat -0.5, lean -1.5.
        val weights = listOf(DailyPoint(day(0), 80_000.0), DailyPoint(day(27), 78_000.0))
        val fat = listOf(DailyPoint(day(0), 250.0), DailyPoint(day(27), 250.0))
        val change = CompositionTrends.compositionChange(weights, fat)
        assertEquals(-0.5, change!!.fatDeltaKg!!, 0.01)
        assertEquals(-1.5, change.leanDeltaKg!!, 0.01)
        assertEquals(0.75, change.leanShareOfLoss!!, 0.01)
    }

    @Test
    fun `without body fat the change is weight-only`() {
        val weights = listOf(DailyPoint(day(0), 80_000.0), DailyPoint(day(27), 78_000.0))
        val change = CompositionTrends.compositionChange(weights, emptyList())
        assertNotNull(change)
        assertNull(change!!.fatDeltaKg)
        assertNull(change.leanDeltaKg)
        assertNull(change.leanShareOfLoss)
        assertNull(CompositionTrends.compositionChange(emptyList(), emptyList()))
    }

    @Test
    fun `body fat measured too far from a weigh-in cannot be paired`() {
        val weights = listOf(DailyPoint(day(0), 80_000.0), DailyPoint(day(27), 78_000.0))
        val fat = listOf(DailyPoint(day(15), 250.0))
        val change = CompositionTrends.compositionChange(weights, fat)
        assertNotNull(change)
        assertNull(change!!.fatDeltaKg)
    }

    @Test
    fun `sleep debt accumulates only the hours below the 7-hour minimum`() {
        val minutes = listOf(420, 420, 420, 420, 420, 360, 360).mapIndexed { i, v ->
            DailyPoint(day(i.toLong()), v.toDouble())
        }
        val stats = WellnessSignals.sleepStats(minutes)
        assertNotNull(stats)
        assertEquals(7, stats!!.nights)
        assertEquals(402.857, stats.avgMinutes, 0.01)
        assertEquals(120L, stats.debtMinutes)
        assertNull(WellnessSignals.sleepStats(emptyList()))
    }

    @Test
    fun `the resting HR baseline is the 30-day median and the deviation is signed`() {
        val base = (1..30).map { DailyPoint(day(it.toLong() - 1), 60.0) }
        assertEquals(60.0, WellnessSignals.rhrBaseline(base)!!, 1e-9)
        assertEquals(9.0, WellnessSignals.rhrDeviation(69.0, 60.0)!!, 1e-9)
        assertEquals(-3.0, WellnessSignals.rhrDeviation(57.0, 60.0)!!, 1e-9)
        assertNull(WellnessSignals.rhrDeviation(null, 60.0))
    }

    @Test
    fun `the sleep-intake split compares the day after short and adequate nights`() {
        // Sleep: night D-1 drives intake day D. 4 short nights (5h50) -> 2600 kcal,
        // 3 adequate nights (7h30) -> 2100 kcal. A 6h night falls between the
        // buckets (<6h strict, >=7h adequate) and is ignored.
        val sleep = (0..7).map { DailyPoint(day(it.toLong()), if (it < 4) 350.0 else 450.0) }
        val intake = (1..7).map { DailyPoint(day(it.toLong()), if (it <= 4) 2600.0 else 2100.0) }
        val split = WellnessSignals.sleepIntakeSplit(sleep, intake)
        assertNotNull(split)
        assertEquals(4, split!!.shortSleepDays)
        assertEquals(2600.0, split.shortSleepAvgKcal, 1e-9)
        assertEquals(3, split.adequateSleepDays)
        assertEquals(2100.0, split.adequateSleepAvgKcal, 1e-9)
        // Not enough days on both sides -> nothing.
        assertNull(WellnessSignals.sleepIntakeSplit(sleep.take(3), intake.take(3)))
    }

    @Test
    fun `cycle phase uses the median own-cycle gap and the textbook luteal length`() {
        val starts = listOf("2026-09-01", "2026-09-29", "2026-10-27")
        assertEquals(28, CyclePhase.averageCycleDays(starts))

        val luteal = CyclePhase.info(starts, "2026-11-20")
        assertEquals(25, luteal!!.dayOfCycle)
        assertEquals(CyclePhase.Phase.LUTEAL, luteal.phase)

        // Ovulation day 14 of a 28-day cycle: the ovulatory window ends on it.
        val ovulatory = CyclePhase.info(starts, "2026-11-09")
        assertEquals(14, ovulatory!!.dayOfCycle)
        assertEquals(CyclePhase.Phase.OVULATORY, ovulatory.phase)
        val lutealFromDay15 = CyclePhase.info(starts, "2026-11-10")
        assertEquals(15, lutealFromDay15!!.dayOfCycle)
        assertEquals(CyclePhase.Phase.LUTEAL, lutealFromDay15.phase)

        val menstrual = CyclePhase.info(starts, "2026-10-28")
        assertEquals(2, menstrual!!.dayOfCycle)
        assertEquals(CyclePhase.Phase.MENSTRUAL, menstrual.phase)

        assertNull(CyclePhase.info(emptyList(), "2026-11-20"))
        assertNull(CyclePhase.info(listOf("2026-12-01"), "2026-11-20"))
    }

    @Test
    fun `cycle length clamps to the clinical range and handles overdue starts`() {
        // Irregular gaps 21/29/40/23 days: median 26, inside the clinical range.
        val irregular = listOf(
            "2026-01-01", "2026-01-22", "2026-02-20", "2026-04-01", "2026-04-24",
        )
        assertEquals(26, CyclePhase.averageCycleDays(irregular))

        // A pathological 10-day gap clamps up to the 21-day clinical minimum.
        val short = listOf("2026-01-01", "2026-01-11")
        assertEquals(21, CyclePhase.averageCycleDays(short))

        // A 90-day gap clamps down to the 45-day clinical maximum.
        val long = listOf("2026-01-01", "2026-04-01")
        assertEquals(45, CyclePhase.averageCycleDays(long))

        // No usable gap at all: one start only, default 28.
        assertEquals(28, CyclePhase.averageCycleDays(listOf("2026-01-01")))

        // Day past the estimated cycle end: a late new cycle is assumed.
        val overdue = CyclePhase.info(listOf("2026-10-01"), "2026-11-05")
        assertEquals(36, overdue!!.dayOfCycle)
        assertEquals(CyclePhase.Phase.MENSTRUAL, overdue.phase)
    }
}
