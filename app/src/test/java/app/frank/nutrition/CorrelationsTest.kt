package app.frank.nutrition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CorrelationsTest {

    private fun series(days: Int, f: (Int) -> Double): Map<Long, Double> =
        (0 until days).associate { it.toLong() to f(it) }

    @Test
    fun `perfect linear relation gives plus or minus one`() {
        val xs = listOf(1.0, 2.0, 3.0, 4.0)
        assertEquals(1.0, pearson(xs, listOf(2.0, 4.0, 6.0, 8.0))!!, 1e-9)
        assertEquals(-1.0, pearson(xs, listOf(8.0, 6.0, 4.0, 2.0))!!, 1e-9)
    }

    @Test
    fun `no relation gives zero`() {
        assertEquals(0.0, pearson(listOf(1.0, 2.0, 3.0, 4.0), listOf(4.0, 5.0, 5.0, 4.0))!!, 1e-9)
    }

    @Test
    fun `zero variance gives null`() {
        assertNull(pearson(listOf(2.0, 2.0, 2.0), listOf(1.0, 2.0, 3.0)))
        assertNull(pearson(listOf(1.0, 2.0, 3.0), listOf(2.0, 2.0, 2.0)))
    }

    @Test
    fun `too few points gives null`() {
        assertNull(pearson(emptyList(), emptyList()))
        assertNull(pearson(listOf(1.0), listOf(2.0)))
        assertNull(pearson(listOf(1.0, 2.0), listOf(1.0)))
    }

    @Test
    fun `pairs below the threshold are hidden`() {
        val kcal = series(20) { 2000.0 + it * 10.0 }
        val metric = mapOf(
            MetricKind.STEPS to series(10) { 5000.0 + it * 100.0 },
            MetricKind.SLEEP_MINUTES to series(20) { 420.0 + it * 5.0 },
        )
        val result = nutritionCorrelations(kcal, metric)
        assertEquals(listOf(MetricKind.SLEEP_MINUTES), result.map { it.metric })
        assertEquals(20, result.single().days)
        assertEquals(1.0, result.single().r, 1e-9)
    }

    @Test
    fun `pairs use only common days`() {
        val kcal = series(20) { 2000.0 + it * 10.0 }
        val metric = mapOf(
            MetricKind.STEPS to series(14) { 4000.0 + it * 100.0 } + mapOf(100L to 9000.0),
        )
        val result = nutritionCorrelations(kcal, metric)
        val r = result.single()
        assertEquals(MIN_CORRELATION_DAYS, r.days)
        assertEquals(1.0, r.r, 1e-9)
    }

    @Test
    fun `strength classification boundaries`() {
        assertEquals(CorrelationStrength.WEAK, correlationStrength(0.0))
        assertEquals(CorrelationStrength.WEAK, correlationStrength(0.29))
        assertEquals(CorrelationStrength.MODERATE, correlationStrength(-0.3))
        assertEquals(CorrelationStrength.MODERATE, correlationStrength(0.59))
        assertEquals(CorrelationStrength.STRONG, correlationStrength(0.6))
        assertEquals(CorrelationStrength.STRONG, correlationStrength(-0.95))
    }

    @Test
    fun `result is capped within plus minus one`() {
        val r = pearson(
            series(15) { it.toDouble() }.values.toList(),
            series(15) { it * 2.0 }.values.toList()
        )
        assertTrue(r != null && r <= 1.0 && r >= -1.0)
    }
}
