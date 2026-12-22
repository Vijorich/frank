package app.frank.nutrition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class EnergyExpenditureTest {

    private fun days(n: Int, start: String = "2026-09-01"): List<String> =
        (0 until n).map { LocalDate.parse(start).plusDays(it.toLong()).toString() }

    private fun weights(n: Int, startGrams: Double, gramsPerDay: Double): List<DailyPoint> =
        days(n).mapIndexed { i, d -> DailyPoint(d, startGrams + gramsPerDay * i) }

    private fun intakes(n: Int, kcal: Double): List<DailyPoint> =
        days(n).map { DailyPoint(it, kcal) }

    @Test
    fun `a steady deficit implies expenditure as intake minus the energy of the weight slope`() {
        // Losing 60 g/day on 2500 kcal/day: 2500 + 0.06 kg * 7700 = 2962 kcal.
        val estimate = EnergyExpenditure.estimateAdaptive(weights(28, 80_000.0, -60.0), intakes(28, 2500.0))
        assertNotNull(estimate)
        assertEquals(2962.0, estimate!!.kcal, 1.0)
        assertEquals(28, estimate.intakeDays)
        assertEquals(-0.42, estimate.weeklyWeightChangeKg, 0.01)
    }

    @Test
    fun `sparse weight or intake history yields no estimate`() {
        assertNull(EnergyExpenditure.estimateAdaptive(weights(5, 80_000.0, -60.0), intakes(28, 2500.0)))
        assertNull(EnergyExpenditure.estimateAdaptive(weights(28, 80_000.0, -60.0), intakes(11, 2500.0)))
        assertNull(EnergyExpenditure.estimateAdaptive(emptyList(), emptyList()))
        // 8 points but clustered inside one week: the span gate rejects it.
        assertNull(EnergyExpenditure.estimateAdaptive(weights(8, 80_000.0, -60.0), intakes(28, 2500.0)))
    }

    @Test
    fun `an implausible implied expenditure is rejected instead of surfaced`() {
        val estimate = EnergyExpenditure.estimateAdaptive(weights(28, 80_000.0, -60.0), intakes(28, 8000.0))
        assertNull(estimate)
    }

    @Test
    fun `the blend keeps the formula alone until something measured arrives`() {
        val formulaOnly = EnergyExpenditure.blend(2500.0, ExpenditureInput())
        assertEquals(2500.0, formulaOnly!!.blendedKcal, 1e-9)
        assertEquals(TdeeMethod.FORMULA, formulaOnly.method)
        assertNull(EnergyExpenditure.blend(null, ExpenditureInput()))
    }

    @Test
    fun `a fully confident adaptive estimate outvotes the formula`() {
        val blend = EnergyExpenditure.blend(
            2500.0,
            ExpenditureInput(adaptiveKcal = 2000.0, adaptiveDays = 28),
        )!!
        // (1*2500 + 2*2000) / 3
        assertEquals(2166.67, blend.blendedKcal, 0.1)
        assertEquals(TdeeMethod.ADAPTIVE, blend.method)
    }

    @Test
    fun `wearable and adaptive confidence scales with logged days`() {
        val lowConfidence = EnergyExpenditure.blend(
            2500.0,
            ExpenditureInput(adaptiveKcal = 2000.0, adaptiveDays = 7),
        )!!
        // (1*2500 + 0.5*2000) / 1.5
        assertEquals(2333.33, lowConfidence.blendedKcal, 0.1)

        val both = EnergyExpenditure.blend(
            2500.0,
            ExpenditureInput(adaptiveKcal = 2000.0, adaptiveDays = 28, wearableKcal = 2200.0, wearableDays = 14),
        )!!
        // (2500 + 2*2000 + 1.5*2200) / 4.5
        assertEquals(2177.78, both.blendedKcal, 0.1)
        assertEquals(TdeeMethod.BLEND, both.method)

        val wearableOnly = EnergyExpenditure.blend(
            2500.0,
            ExpenditureInput(wearableKcal = 2200.0, wearableDays = 14),
        )!!
        // (2500 + 1.5*2200) / 2.5
        assertEquals(2320.0, wearableOnly.blendedKcal, 0.1)
        assertEquals(TdeeMethod.WEARABLE, wearableOnly.method)
    }

    @Test
    fun `an implausible wearable average is rejected from the blend`() {
        // Same plausibility bar as the adaptive source: a glitched/duplicated
        // wearable total must not walk the blend outside human range.
        val glitched = EnergyExpenditure.blend(
            2500.0,
            ExpenditureInput(wearableKcal = 9500.0, wearableDays = 14),
        )!!
        assertEquals(TdeeMethod.FORMULA, glitched.method)
        assertEquals(2500.0, glitched.blendedKcal, 0.1)
        assertNull(glitched.wearableKcal)

        val negative = EnergyExpenditure.blend(
            2500.0,
            ExpenditureInput(wearableKcal = -100.0, wearableDays = 14),
        )!!
        assertEquals(TdeeMethod.FORMULA, negative.method)
    }
}
