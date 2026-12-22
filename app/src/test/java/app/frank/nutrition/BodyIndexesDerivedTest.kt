package app.frank.nutrition

import app.frank.health.Sex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** RFM, US Navy body fat and the visceral bands added on top of the classic
 *  indexes — boundary behaviour and the published reference values. */
class BodyIndexesDerivedTest {

    @Test
    fun `RFM is 64 minus 20 height over waist for men`() {
        assertEquals(24.0, BodyIndexes.rfmPercent(1750.0, 875.0, Sex.MALE)!!, 1e-9)
        assertEquals(36.0, BodyIndexes.rfmPercent(1750.0, 875.0, Sex.FEMALE)!!, 1e-9)
        // 1.75 m man with a 0.90 m waist: 64 - 20 * 1.944 = 25.1.
        assertEquals(25.11, BodyIndexes.rfmPercent(1750.0, 900.0, Sex.MALE)!!, 0.01)
    }

    @Test
    fun `RFM rejects missing sex height or waist`() {
        assertNull(BodyIndexes.rfmPercent(null, 875.0, Sex.MALE))
        assertNull(BodyIndexes.rfmPercent(1750.0, null, Sex.MALE))
        assertNull(BodyIndexes.rfmPercent(1750.0, 875.0, null))
        assertNull(BodyIndexes.rfmPercent(1750.0, 875.0, Sex.UNSPECIFIED))
        assertNull(BodyIndexes.rfmPercent(1750.0, 0.0, Sex.MALE))
    }

    @Test
    fun `RFM drops implausible outputs like the Navy gate`() {
        // A 400 mm waist on a 175 cm frame: the raw formula says -23%.
        assertNull(BodyIndexes.rfmPercent(1750.0, 400.0, Sex.MALE))
        // A 470 mm waist on a 175 cm woman: the raw formula says above 70%.
        assertNull(BodyIndexes.rfmPercent(1750.0, 470.0, Sex.FEMALE))
        // The gate edges themselves stay valid.
        assertNotNull(BodyIndexes.rfmPercent(1750.0, 875.0, Sex.MALE))
    }

    @Test
    fun `vo2 bands follow the ACSM age and sex tables with clamped boundaries`() {
        // Male 20-29: poor below 33, fair below 36.5, good below 42.5,
        // excellent below 47.5, superior above.
        val young = { v: Double -> BodyIndexes.vo2Band(v, Sex.MALE, 25) }
        assertEquals(BodyIndexes.Vo2Band.POOR, young(32.9))
        assertEquals(BodyIndexes.Vo2Band.FAIR, young(33.0))
        assertEquals(BodyIndexes.Vo2Band.FAIR, young(36.4))
        assertEquals(BodyIndexes.Vo2Band.GOOD, young(36.5))
        assertEquals(BodyIndexes.Vo2Band.EXCELLENT, young(42.5))
        assertEquals(BodyIndexes.Vo2Band.SUPERIOR, young(47.6))

        // Age bands: the same 32.0 reads poor at 20-29 (below 33), fair at
        // 30-39 (inside 31.5-35.5) and good at 60+ (inside 28.3-32.5).
        assertEquals(BodyIndexes.Vo2Band.POOR, BodyIndexes.vo2Band(32.0, Sex.MALE, 25))
        assertEquals(BodyIndexes.Vo2Band.FAIR, BodyIndexes.vo2Band(32.0, Sex.MALE, 35))
        assertEquals(BodyIndexes.Vo2Band.GOOD, BodyIndexes.vo2Band(32.0, Sex.MALE, 65))

        // Female 50-59 table is its own scale (28.4-32.3 is excellent there).
        assertEquals(BodyIndexes.Vo2Band.EXCELLENT, BodyIndexes.vo2Band(29.0, Sex.FEMALE, 55))
        assertEquals(BodyIndexes.Vo2Band.FAIR, BodyIndexes.vo2Band(29.0, Sex.MALE, 55))
    }

    @Test
    fun `vo2 bands need a value and a sexed table, unknown age falls back to 30`() {
        assertNull(BodyIndexes.vo2Band(null, Sex.MALE, 30))
        assertNull(BodyIndexes.vo2Band(0.0, Sex.MALE, 30))
        assertNull(BodyIndexes.vo2Band(40.0, null, 30))
        assertNull(BodyIndexes.vo2Band(40.0, Sex.UNSPECIFIED, 30))
        // 30 is the goal-math default: the 30-39 male table (excellent below
        // 45), not the 20-29 one (excellent below 47.5) — 42 separates them.
        assertEquals(BodyIndexes.Vo2Band.EXCELLENT, BodyIndexes.vo2Band(42.0, Sex.MALE, null))
        assertEquals(BodyIndexes.Vo2Band.GOOD, BodyIndexes.vo2Band(42.0, Sex.MALE, 29))
    }

    @Test
    fun `Navy body fat for a man needs only neck and waist and matches the reference example`() {
        // 180 cm, 38 cm neck, 90 cm waist -> ~19.8% (standard example value).
        assertEquals(19.8, BodyIndexes.navyBodyFatPercent(Sex.MALE, 1800.0, 380.0, 900.0, null)!!, 0.1)
        assertNull(BodyIndexes.navyBodyFatPercent(Sex.MALE, 1800.0, 950.0, 900.0, null))
        assertNull(BodyIndexes.navyBodyFatPercent(Sex.MALE, null, 380.0, 900.0, null))
        assertNull(BodyIndexes.navyBodyFatPercent(null, 1800.0, 380.0, 900.0, null))
    }

    @Test
    fun `Navy body fat for a woman requires the hip and matches the reference example`() {
        // 165 cm, 32 cm neck, 80 cm waist, 98 cm hip -> ~31.4%.
        assertEquals(
            31.4,
            BodyIndexes.navyBodyFatPercent(Sex.FEMALE, 1650.0, 320.0, 800.0, 980.0)!!,
            0.1,
        )
        assertNull(BodyIndexes.navyBodyFatPercent(Sex.FEMALE, 1650.0, 320.0, 800.0, null))
        assertNull(BodyIndexes.navyBodyFatPercent(Sex.FEMALE, 1650.0, 320.0, 800.0, 0.0))
    }

    @Test
    fun `visceral bands split at 9 and 14`() {
        assertEquals(BodyIndexes.VisceralBand.HEALTHY, BodyIndexes.visceralBand(1.0))
        assertEquals(BodyIndexes.VisceralBand.HEALTHY, BodyIndexes.visceralBand(9.0))
        assertEquals(BodyIndexes.VisceralBand.ELEVATED, BodyIndexes.visceralBand(10.0))
        assertEquals(BodyIndexes.VisceralBand.ELEVATED, BodyIndexes.visceralBand(14.0))
        assertEquals(BodyIndexes.VisceralBand.HIGH, BodyIndexes.visceralBand(15.0))
        assertNull(BodyIndexes.visceralBand(null))
    }

    @Test
    fun `the visceral strip marks the healthy 1-9 zone and the position in it`() {
        val strip = BodyIndexes.visceralStrip(12.0, listOf(9.0, 10.0, 12.0))
        assertNotNull(strip)
        assertEquals(ZoneReadout.VISCERAL, strip!!.readout)
        assertEquals(1.0, strip.zone.low, 1e-9)
        assertEquals(9.0, strip.zone.high, 1e-9)
        assertEquals(ZoneStatus.ABOVE, strip.status)
        assertEquals(12.0, strip.current, 1e-9)
        assertNull(BodyIndexes.visceralStrip(null, emptyList()))
    }

    @Test
    fun `the sleep strip judges nights against the fixed 7-9 h band`() {
        val strip = BodyIndexes.sleepStrip(450.0)
        assertNotNull(strip)
        assertEquals(ZoneReadout.SLEEP, strip!!.readout)
        // A fixed axis, not fitted to the data: the band keeps its place night
        // after night, which is the point of a range the user learns to read.
        assertEquals(0.0, strip.axisMin, 1e-9)
        assertEquals(720.0, strip.axisMax, 1e-9)
        assertEquals(420.0, strip.zone.low, 1e-9)
        assertEquals(540.0, strip.zone.high, 1e-9)
        assertEquals(ZoneStatus.IN, strip.status)
    }

    @Test
    fun `nights under 7 h read below the band and nights over 9 h above it`() {
        assertEquals(ZoneStatus.BELOW, BodyIndexes.sleepStrip(419.0)!!.status)
        assertEquals(ZoneStatus.IN, BodyIndexes.sleepStrip(420.0)!!.status)
        assertEquals(ZoneStatus.IN, BodyIndexes.sleepStrip(540.0)!!.status)
        assertEquals(ZoneStatus.ABOVE, BodyIndexes.sleepStrip(541.0)!!.status)
        // A 13 h night stays on the axis: the marker pins to the right edge
        // (coerced in the row) instead of stretching the scale for everyone.
        val long = BodyIndexes.sleepStrip(780.0)!!
        assertEquals(ZoneStatus.ABOVE, long.status)
        assertEquals(720.0, long.axisMax, 1e-9)
        assertNull(BodyIndexes.sleepStrip(null))
        assertNull(BodyIndexes.sleepStrip(0.0))
    }
}
