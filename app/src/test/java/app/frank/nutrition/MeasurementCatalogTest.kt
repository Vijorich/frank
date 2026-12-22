package app.frank.nutrition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MeasurementCatalogTest {

    @Test
    fun `catalog pins all thirty-four metric kinds`() {
        assertEquals(MetricKind.entries.toSet(), MeasurementCatalog.all.map { it.kind }.toSet())
        assertEquals(34, MeasurementCatalog.all.size)
    }

    @Test
    fun `activity totals use columns and sleep uses nightly dots`() {
        for (kind in listOf(
            MetricKind.STEPS,
            MetricKind.ACTIVE_MINUTES,
            MetricKind.ACTIVE_CALORIES,
            MetricKind.STRENGTH_MINUTES,
            MetricKind.TOTAL_CALORIES,
        )) {
            assertEquals("$kind chart", MetricChartKind.DAILY_COLUMNS, MeasurementCatalog.spec(kind).chartKind)
        }
        val sleep = MeasurementCatalog.spec(MetricKind.SLEEP_MINUTES)
        assertEquals(MetricChartKind.NIGHT_DOTS, sleep.chartKind)
        assertEquals(420.0..540.0, sleep.healthyBand)
        assertEquals(MetricChartKind.TREND_LINE, MeasurementCatalog.spec(MetricKind.WEIGHT).chartKind)
    }

    @Test
    fun `activity calories are whole kilocalories, resting heart rate whole beats`() {
        val kcal = MeasurementCatalog.spec(MetricKind.ACTIVE_CALORIES)
        assertEquals(CanonicalUnit.KCAL, kcal.unit)
        assertEquals(10.0, kcal.step, 0.0)
        assertEquals(0.0, kcal.minValue, 0.0)
        assertEquals(10_000.0, kcal.maxValue, 0.0)
        val rhr = MeasurementCatalog.spec(MetricKind.RESTING_HR)
        assertEquals(CanonicalUnit.BPM, rhr.unit)
        assertEquals(1.0, rhr.step, 0.0)
        assertEquals(25.0, rhr.minValue, 0.0)
        assertEquals(150.0, rhr.maxValue, 0.0)
    }

    @Test
    fun `weight spec keeps the legacy plausible bounds`() {
        val spec = MeasurementCatalog.spec(MetricKind.WEIGHT)
        assertEquals(CanonicalUnit.GRAMS, spec.unit)
        assertEquals(100.0, spec.step, 0.0)
        assertEquals(MIN_PLAUSIBLE_WEIGHT_G, spec.minValue, 0.0)
        assertEquals(MAX_PLAUSIBLE_WEIGHT_G, spec.maxValue, 0.0)
    }

    @Test
    fun `circumferences are millimetres with a half-centimetre step`() {
        val circumferences = listOf(
            MetricKind.WAIST, MetricKind.HIP, MetricKind.WRIST, MetricKind.NECK,
            MetricKind.CHEST, MetricKind.ARM, MetricKind.THIGH,
        )
        for (kind in circumferences) {
            val spec = MeasurementCatalog.spec(kind)
            assertEquals("$kind unit", CanonicalUnit.MILLIMETERS, spec.unit)
            assertEquals("$kind step", 5.0, spec.step, 0.0)
        }
    }

    @Test
    fun `percentages are permille with a tenth-of-a-percent step`() {
        for (kind in listOf(MetricKind.BODY_FAT, MetricKind.BODY_WATER)) {
            val spec = MeasurementCatalog.spec(kind)
            assertEquals(CanonicalUnit.PERMILLE, spec.unit)
            assertEquals(1.0, spec.step, 0.0)
        }
        assertEquals(20.0, MeasurementCatalog.spec(MetricKind.BODY_FAT).minValue, 0.0)
        assertEquals(700.0, MeasurementCatalog.spec(MetricKind.BODY_FAT).maxValue, 0.0)
        assertEquals(200.0, MeasurementCatalog.spec(MetricKind.BODY_WATER).minValue, 0.0)
        assertEquals(800.0, MeasurementCatalog.spec(MetricKind.BODY_WATER).maxValue, 0.0)
    }

    @Test
    fun `masses are grams with a tenth-of-a-kilogram step`() {
        assertEquals(100.0, MeasurementCatalog.spec(MetricKind.MUSCLE_MASS).step, 0.0)
        assertEquals(CanonicalUnit.GRAMS, MeasurementCatalog.spec(MetricKind.MUSCLE_MASS).unit)
        assertEquals(100.0, MeasurementCatalog.spec(MetricKind.BONE_MASS).step, 0.0)
        assertEquals(CanonicalUnit.GRAMS, MeasurementCatalog.spec(MetricKind.BONE_MASS).unit)
    }

    @Test
    fun `visceral level is a whole number from 1 to 59`() {
        val spec = MeasurementCatalog.spec(MetricKind.VISCERAL_LEVEL)
        assertEquals(CanonicalUnit.COUNT, spec.unit)
        assertEquals(1.0, spec.step, 0.0)
        assertEquals(1.0, spec.minValue, 0.0)
        assertEquals(59.0, spec.maxValue, 0.0)
    }

    @Test
    fun `wrist is bounded to a plausible 10 to 30 cm`() {
        val wrist = MeasurementCatalog.spec(MetricKind.WRIST)
        assertTrue(wrist.isValidValue(100.0))
        assertTrue(wrist.isValidValue(300.0))
        assertFalse(wrist.isValidValue(99.0))
        assertFalse(wrist.isValidValue(301.0))
    }

    @Test
    fun `every trackable metric validates its inclusive bounds`() {
        for (kind in MeasurementCatalog.trackableKinds + MetricKind.WEIGHT) {
            val spec = MeasurementCatalog.spec(kind)
            assertTrue("$kind min", spec.isValidValue(spec.minValue))
            assertTrue("$kind max", spec.isValidValue(spec.maxValue))
            assertFalse("$kind below min", spec.isValidValue(spec.minValue - spec.step))
            assertFalse("$kind above max", spec.isValidValue(spec.maxValue + spec.step))
        }
    }

    @Test
    fun `validation accepts the inclusive bounds and rejects the implausible`() {
        val waist = MeasurementCatalog.spec(MetricKind.WAIST)
        assertTrue(waist.isValidValue(400.0))
        assertTrue(waist.isValidValue(2_500.0))
        assertFalse(waist.isValidValue(399.0))
        assertFalse(waist.isValidValue(2_501.0))
        assertFalse(waist.isValidValue(Double.NaN))
        assertFalse(waist.isValidValue(Double.POSITIVE_INFINITY))
    }

    @Test
    fun `count metrics reject fractional values`() {
        val visceral = MeasurementCatalog.spec(MetricKind.VISCERAL_LEVEL)
        assertTrue(visceral.isValidValue(12.0))
        assertFalse(visceral.isValidValue(12.5))
        assertTrue(MeasurementCatalog.spec(MetricKind.WEIGHT).isValidValue(75_500.0))
        assertTrue(MeasurementCatalog.spec(MetricKind.WRIST).isValidValue(165.0))
    }

    @Test
    fun `trackable metrics are everything but weight, in the spec table order`() {
        assertEquals(
            listOf(
                MetricKind.WAIST,
                MetricKind.HIP,
                MetricKind.BODY_FAT,
                MetricKind.BODY_WATER,
                MetricKind.MUSCLE_MASS,
                MetricKind.BONE_MASS,
                MetricKind.VISCERAL_LEVEL,
                MetricKind.WRIST,
                MetricKind.NECK,
                MetricKind.CHEST,
                MetricKind.ARM,
                MetricKind.THIGH,
                MetricKind.STEPS,
                MetricKind.SLEEP_MINUTES,
                MetricKind.ACTIVE_MINUTES,
                MetricKind.ACTIVE_CALORIES,
                MetricKind.RESTING_HR,
                MetricKind.STRENGTH_MINUTES,
                MetricKind.TOTAL_CALORIES,
                MetricKind.VO2_MAX,
                MetricKind.HRV_RMSSD,
                MetricKind.BLOOD_GLUCOSE,
                MetricKind.SYSTOLIC_BP,
                MetricKind.DIASTOLIC_BP,
                MetricKind.OXYGEN_SATURATION,
                MetricKind.RESPIRATORY_RATE,
                MetricKind.BODY_TEMPERATURE,
                MetricKind.BASAL_METABOLIC_RATE,
                MetricKind.DISTANCE,
                MetricKind.FLOORS_CLIMBED,
                MetricKind.HEART_RATE_AVG,
                MetricKind.HEART_RATE_MAX,
                MetricKind.HEART_RATE_MIN,
            ),
            MeasurementCatalog.trackableKinds,
        )
        assertEquals(MeasurementCatalog.all.map { it.kind } - MetricKind.WEIGHT,
            MeasurementCatalog.trackableKinds)
    }

    @Test
    fun `activity kinds are the Health Connect activity imports in spec order`() {
        assertEquals(
            listOf(
                MetricKind.STEPS,
                MetricKind.SLEEP_MINUTES,
                MetricKind.ACTIVE_MINUTES,
                MetricKind.ACTIVE_CALORIES,
                MetricKind.RESTING_HR,
                MetricKind.STRENGTH_MINUTES,
                MetricKind.TOTAL_CALORIES,
                MetricKind.VO2_MAX,
                MetricKind.HRV_RMSSD,
                MetricKind.BASAL_METABOLIC_RATE,
                MetricKind.DISTANCE,
                MetricKind.FLOORS_CLIMBED,
                MetricKind.HEART_RATE_AVG,
                MetricKind.HEART_RATE_MAX,
                MetricKind.HEART_RATE_MIN,
            ),
            MeasurementCatalog.activityKinds,
        )
    }

    @Test
    fun `every kind carries exactly one origin`() {
        val byOrigin = MeasurementCatalog.all.groupBy { it.origin }
        assertEquals(
            MetricKind.entries.toSet(),
            byOrigin.values.flatten().map { it.kind }.toSet(),
        )
        assertEquals(13, byOrigin.getValue(MetricOrigin.MANUAL).size)
        assertEquals(15, byOrigin.getValue(MetricOrigin.HC_ACTIVITY).size)
        assertEquals(6, byOrigin.getValue(MetricOrigin.HC_VITAL).size)
    }

    @Test
    fun `enabled metrics default to weight only and weight can never be disabled`() {
        assertEquals(setOf(MetricKind.WEIGHT), NutritionSettings().enabledMetricKinds())
        assertEquals(
            setOf(MetricKind.WEIGHT),
            NutritionSettings(enabledMetrics = emptyList()).enabledMetricKinds()
        )

        val settings = NutritionSettings(enabledMetrics = listOf("WEIGHT", "WAIST", "BODY_FAT"))
        assertEquals(
            setOf(MetricKind.WEIGHT, MetricKind.WAIST, MetricKind.BODY_FAT),
            settings.enabledMetricKinds()
        )

        val noisy = NutritionSettings(enabledMetrics = listOf("WAIST", "no-such-metric"))
        assertEquals(setOf(MetricKind.WEIGHT, MetricKind.WAIST), noisy.enabledMetricKinds())
    }
}
