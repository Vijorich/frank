package app.frank.nutrition

import app.frank.health.Sex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BodyIndexesTest {

    @Test
    fun `WHtR is waist over height and rejects missing or non-positive input`() {
        assertEquals(0.5, BodyIndexes.whtr(875.0, 1750.0)!!, 1e-9)
        assertNull(BodyIndexes.whtr(null, 1750.0))
        assertNull(BodyIndexes.whtr(875.0, null))
        assertNull(BodyIndexes.whtr(875.0, 0.0))
        assertNull(BodyIndexes.whtr(0.0, 1750.0))
        assertNull(BodyIndexes.whtr(Double.NaN, 1750.0))
    }

    @Test
    fun `WHtR bands follow the NICE boundaries 0_4 0_5 0_6`() {
        assertEquals(BodyIndexes.WhtrBand.BELOW_TARGET, BodyIndexes.whtrBand(0.39))
        assertEquals(BodyIndexes.WhtrBand.BELOW_TARGET, BodyIndexes.whtrBand(0.3999))
        assertEquals(BodyIndexes.WhtrBand.TARGET, BodyIndexes.whtrBand(0.4))
        assertEquals(BodyIndexes.WhtrBand.TARGET, BodyIndexes.whtrBand(0.49))
        assertEquals(BodyIndexes.WhtrBand.ABOVE_TARGET, BodyIndexes.whtrBand(0.5))
        assertEquals(BodyIndexes.WhtrBand.ABOVE_TARGET, BodyIndexes.whtrBand(0.59))
        assertEquals(BodyIndexes.WhtrBand.WELL_ABOVE, BodyIndexes.whtrBand(0.6))
        assertEquals(BodyIndexes.WhtrBand.WELL_ABOVE, BodyIndexes.whtrBand(0.75))
        assertNull(BodyIndexes.whtrBand(null))
        assertNull(BodyIndexes.whtrBand(Double.NaN))
    }

    @Test
    fun `WHtR status maps the four bands onto zone positions`() {
        assertEquals(ZoneStatus.BELOW, BodyIndexes.whtrStatus(0.35))
        assertEquals(ZoneStatus.IN, BodyIndexes.whtrStatus(0.45))
        assertEquals(ZoneStatus.ABOVE, BodyIndexes.whtrStatus(0.55))
        assertEquals(ZoneStatus.FAR_ABOVE, BodyIndexes.whtrStatus(0.65))
    }

    @Test
    fun `WHR is waist over hip and rejects missing input`() {
        assertEquals(0.9, BodyIndexes.whr(900.0, 1000.0)!!, 1e-9)
        assertNull(BodyIndexes.whr(null, 1000.0))
        assertNull(BodyIndexes.whr(900.0, null))
        assertNull(BodyIndexes.whr(900.0, 0.0))
    }

    @Test
    fun `the WHR threshold is WHO 0_90 for men and 0_85 for women, absent without sex`() {
        assertEquals(0.90, BodyIndexes.whrThreshold(Sex.MALE)!!, 1e-9)
        assertEquals(0.85, BodyIndexes.whrThreshold(Sex.FEMALE)!!, 1e-9)
        assertNull(BodyIndexes.whrThreshold(Sex.UNSPECIFIED))
        assertNull(BodyIndexes.whrThreshold(null))
        assertEquals(ZoneStatus.IN, BodyIndexes.whrStatus(0.89, Sex.MALE))
        assertEquals(ZoneStatus.ABOVE, BodyIndexes.whrStatus(0.90, Sex.MALE))
        assertEquals(ZoneStatus.IN, BodyIndexes.whrStatus(0.849, Sex.FEMALE))
        assertEquals(ZoneStatus.ABOVE, BodyIndexes.whrStatus(0.85, Sex.FEMALE))
        assertNull(BodyIndexes.whrStatus(0.95, null))
    }

    @Test
    fun `the ACE body-fat bands split at 6-14-18-25 percent for men`() {
        assertEquals(BodyIndexes.FatBand.ESSENTIAL_FAT, BodyIndexes.bodyFatBand(50.0, Sex.MALE))
        assertEquals(BodyIndexes.FatBand.ESSENTIAL_FAT, BodyIndexes.bodyFatBand(59.9, Sex.MALE))
        assertEquals(BodyIndexes.FatBand.ATHLETES, BodyIndexes.bodyFatBand(60.0, Sex.MALE))
        assertEquals(BodyIndexes.FatBand.ATHLETES, BodyIndexes.bodyFatBand(139.9, Sex.MALE))
        assertEquals(BodyIndexes.FatBand.FITNESS, BodyIndexes.bodyFatBand(140.0, Sex.MALE))
        assertEquals(BodyIndexes.FatBand.FITNESS, BodyIndexes.bodyFatBand(179.9, Sex.MALE))
        assertEquals(BodyIndexes.FatBand.ACCEPTABLE, BodyIndexes.bodyFatBand(180.0, Sex.MALE))
        assertEquals(BodyIndexes.FatBand.ACCEPTABLE, BodyIndexes.bodyFatBand(249.9, Sex.MALE))
        assertEquals(BodyIndexes.FatBand.OBESITY, BodyIndexes.bodyFatBand(250.0, Sex.MALE))
    }

    @Test
    fun `the ACE body-fat bands split at 14-21-25-32 percent for women`() {
        assertEquals(BodyIndexes.FatBand.ESSENTIAL_FAT, BodyIndexes.bodyFatBand(139.9, Sex.FEMALE))
        assertEquals(BodyIndexes.FatBand.ATHLETES, BodyIndexes.bodyFatBand(140.0, Sex.FEMALE))
        assertEquals(BodyIndexes.FatBand.ATHLETES, BodyIndexes.bodyFatBand(209.9, Sex.FEMALE))
        assertEquals(BodyIndexes.FatBand.FITNESS, BodyIndexes.bodyFatBand(210.0, Sex.FEMALE))
        assertEquals(BodyIndexes.FatBand.ACCEPTABLE, BodyIndexes.bodyFatBand(250.0, Sex.FEMALE))
        assertEquals(BodyIndexes.FatBand.ACCEPTABLE, BodyIndexes.bodyFatBand(319.9, Sex.FEMALE))
        assertEquals(BodyIndexes.FatBand.OBESITY, BodyIndexes.bodyFatBand(320.0, Sex.FEMALE))
    }

    @Test
    fun `the body-fat category is hidden without a stated sex`() {
        assertNull(BodyIndexes.bodyFatBand(200.0, null))
        assertNull(BodyIndexes.bodyFatBand(200.0, Sex.UNSPECIFIED))
        assertNull(BodyIndexes.bodyFatBand(null, Sex.MALE))
        assertNull(BodyIndexes.bodyFatBand(Double.NaN, Sex.MALE))
    }

    @Test
    fun `the Solovyov frame index splits men at 17_5 and 20 cm`() {
        assertEquals(BodyIndexes.FrameType.ASTHENIC, BodyIndexes.frameType(174.0, Sex.MALE))
        assertEquals(BodyIndexes.FrameType.NORMOSTHENIC, BodyIndexes.frameType(175.0, Sex.MALE))
        assertEquals(BodyIndexes.FrameType.NORMOSTHENIC, BodyIndexes.frameType(200.0, Sex.MALE))
        assertEquals(BodyIndexes.FrameType.HYPERSTHENIC, BodyIndexes.frameType(201.0, Sex.MALE))
    }

    @Test
    fun `the Solovyov frame index splits women at 15_5 and 17_5 cm`() {
        assertEquals(BodyIndexes.FrameType.ASTHENIC, BodyIndexes.frameType(154.0, Sex.FEMALE))
        assertEquals(BodyIndexes.FrameType.NORMOSTHENIC, BodyIndexes.frameType(155.0, Sex.FEMALE))
        assertEquals(BodyIndexes.FrameType.NORMOSTHENIC, BodyIndexes.frameType(175.0, Sex.FEMALE))
        assertEquals(BodyIndexes.FrameType.HYPERSTHENIC, BodyIndexes.frameType(176.0, Sex.FEMALE))
    }

    @Test
    fun `the frame index needs both a wrist value and a stated sex`() {
        assertNull(BodyIndexes.frameType(null, Sex.MALE))
        assertNull(BodyIndexes.frameType(180.0, null))
        assertNull(BodyIndexes.frameType(180.0, Sex.UNSPECIFIED))
    }

    @Test
    fun `the weight zone is the BMI 18_5 to 24_9 band for the profile height`() {
        val zone = BodyIndexes.bmiZoneGrams(175.0)!!
        assertEquals(18.5 * 1.75 * 1.75 * 1000.0, zone.low, 1e-6)
        assertEquals(24.9 * 1.75 * 1.75 * 1000.0, zone.high, 1e-6)
        assertNull(BodyIndexes.bmiZoneGrams(null))
        assertNull(BodyIndexes.bmiZoneGrams(0.0))
    }

    @Test
    fun `the waist strip flags every WHtR band as its zone status`() {
        fun statusFor(waistMm: Double) =
            BodyIndexes.waistStrip(175.0, waistMm, listOf(waistMm))!!.status
        assertEquals(ZoneStatus.BELOW, statusFor(600.0))
        assertEquals(ZoneStatus.IN, statusFor(840.0))
        assertEquals(ZoneStatus.ABOVE, statusFor(900.0))
        assertEquals(ZoneStatus.FAR_ABOVE, statusFor(1_100.0))
    }

    @Test
    fun `a hip zone runs from the WHR minimum to the axis top and stays open`() {
        val zone = BodyIndexes.hipZone(900.0, Sex.MALE, axisMaxMm = 3_000.0)!!
        assertEquals(1000.0, zone.low, 1e-9)
        assertEquals(3_000.0, zone.high, 1e-9)
        assertEquals(
            ZoneStatus.BELOW,
            BodyIndexes.hipStrip(900.0, Sex.MALE, 1_000.0, listOf(1_000.0), 3_000.0)!!.status,
        )
        assertEquals(
            ZoneStatus.IN,
            BodyIndexes.hipStrip(900.0, Sex.MALE, 1_100.0, listOf(1_100.0), 3_000.0)!!.status,
        )
        assertNull(BodyIndexes.hipZone(900.0, null, 3_000.0))
        assertNull(BodyIndexes.hipZone(null, Sex.MALE, 3_000.0))
    }

    @Test
    fun `the waist strip needs height and reports the WHtR readout`() {
        val strip = BodyIndexes.waistStrip(
            heightCm = 175.0,
            latestMm = 840.0,
            recentMm = listOf(850.0, 840.0),
        )!!
        assertEquals(ZoneReadout.WHTR, strip.readout)
        assertEquals(0.48, strip.indexValue!!, 1e-9)
        assertEquals(ZoneStatus.IN, strip.status)
        assertEquals(700.0, strip.zone.low, 1e-9)
        assertEquals(875.0, strip.zone.high, 1e-9)
        assertNull(BodyIndexes.waistStrip(null, 875.0, listOf(875.0)))
        assertNull(BodyIndexes.waistStrip(175.0, null, emptyList()))
    }

    @Test
    fun `the body-fat strip carries the ACE category and flags the obesity band`() {
        val strip = BodyIndexes.bodyFatStrip(
            sex = Sex.MALE,
            latestPermille = 260.0,
            recentPermille = listOf(265.0, 260.0),
            axisMinPermille = 20.0,
        )!!
        assertEquals(ZoneReadout.BODY_FAT, strip.readout)
        assertEquals(BodyIndexes.FatBand.OBESITY, strip.fatBand)
        assertEquals(ZoneStatus.ABOVE, strip.status)
        assertNull(BodyIndexes.bodyFatStrip(null, 260.0, listOf(260.0), 20.0))
    }

    @Test
    fun `the weight strip uses the BMI zone and reports the BMI readout`() {
        val strip = BodyIndexes.weightStrip(
            heightCm = 175.0,
            latestGrams = 90_000.0,
            recentGrams = listOf(90_500.0, 90_000.0),
        )!!
        assertEquals(ZoneReadout.BMI, strip.readout)
        assertEquals(29.4, strip.indexValue!!, 0.05)
        assertEquals(ZoneStatus.ABOVE, strip.status)
        assertNull(BodyIndexes.weightStrip(null, 90_000.0, listOf(90_000.0)))
    }

    @Test
    fun `the weight strip treats BMI 25_0 as over, matching the BMI tile`() {
        val strip = BodyIndexes.weightStrip(200.0, 100_000.0, listOf(100_000.0))!!
        assertEquals(25.0, strip.indexValue!!, 1e-9)
        assertEquals(ZoneStatus.ABOVE, strip.status)
    }

    @Test
    fun `the strip axis brackets the zone and the readings`() {
        val strip = BodyIndexes.waistStrip(175.0, 875.0, listOf(700.0, 1400.0))!!
        org.junit.Assert.assertTrue(strip.axisMin <= 700.0)
        org.junit.Assert.assertTrue(strip.axisMax >= 1400.0)
        org.junit.Assert.assertTrue(strip.axisMin <= strip.zone.low)
        org.junit.Assert.assertTrue(strip.zone.high <= strip.axisMax)
    }
}
