package app.frank.nutrition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ZoneAnalysisTest {

    @Test
    fun `position reports distance below, above and margin inside a two-sided zone`() {
        val zone = Zone(420.0, 540.0)
        val below = ZoneAnalysis.position(zone, 390.0, upperUnbounded = false)
        assertEquals(30.0, below.belowLowerBy!!, 1e-9)
        assertNull(below.aboveUpperBy)
        assertNull(below.marginInsideBy)

        val above = ZoneAnalysis.position(zone, 570.0, upperUnbounded = false)
        assertNull(above.belowLowerBy)
        assertEquals(30.0, above.aboveUpperBy!!, 1e-9)

        val inside = ZoneAnalysis.position(zone, 450.0, upperUnbounded = false)
        assertNull(inside.belowLowerBy)
        assertNull(inside.aboveUpperBy)
        assertEquals(30.0, inside.marginInsideBy!!, 1e-9)
        // The margin is to the NEAREST bound, not always the lower one.
        assertEquals(10.0, ZoneAnalysis.position(zone, 530.0, false).marginInsideBy!!, 1e-9)
    }

    @Test
    fun `a one-sided zone measures the only bound it has`() {
        val zone = Zone(900.0, 1_500.0)
        val above = ZoneAnalysis.position(zone, 950.0, upperUnbounded = true)
        assertNull(above.aboveUpperBy)
        assertEquals(50.0, above.marginInsideBy!!, 1e-9)
        assertEquals(true, above.upperUnbounded)

        val below = ZoneAnalysis.position(zone, 850.0, upperUnbounded = true)
        assertEquals(50.0, below.belowLowerBy!!, 1e-9)
        assertNull(below.marginInsideBy)
    }

    @Test
    fun `trend direction follows the side of the band the reading is on`() {
        assertEquals(
            ZoneAnalysis.TrendDirection.TOWARD_RANGE,
            ZoneAnalysis.trendDirection(ZoneStatus.BELOW, 15.0),
        )
        assertEquals(
            ZoneAnalysis.TrendDirection.AWAY_FROM_RANGE,
            ZoneAnalysis.trendDirection(ZoneStatus.BELOW, -15.0),
        )
        assertEquals(
            ZoneAnalysis.TrendDirection.TOWARD_RANGE,
            ZoneAnalysis.trendDirection(ZoneStatus.ABOVE, -15.0),
        )
        assertEquals(
            ZoneAnalysis.TrendDirection.AWAY_FROM_RANGE,
            ZoneAnalysis.trendDirection(ZoneStatus.ABOVE, 15.0),
        )
        // Inside the band a week delta is noise: no direction is claimed.
        assertNull(ZoneAnalysis.trendDirection(ZoneStatus.IN, 15.0))
        assertNull(ZoneAnalysis.trendDirection(ZoneStatus.BELOW, 0.0))
        assertNull(ZoneAnalysis.trendDirection(ZoneStatus.BELOW, null))
    }

    @Test
    fun `week delta compares the latest day with the last day a week older`() {
        val daily = listOf(
            "2026-10-01" to 840.0,
            "2026-10-08" to 850.0,
            "2026-10-15" to 870.0,
        )
        assertEquals(20.0, ZoneAnalysis.weekDelta(daily)!!, 1e-9)
        // Six days apart is not a week.
        assertNull(
            ZoneAnalysis.weekDelta(listOf("2026-10-09" to 840.0, "2026-10-15" to 870.0))
        )
        assertNull(ZoneAnalysis.weekDelta(emptyList()))
        assertNull(ZoneAnalysis.weekDelta(listOf("2026-10-15" to 870.0)))
    }
}
