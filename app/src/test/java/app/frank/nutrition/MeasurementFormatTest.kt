package app.frank.nutrition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class MeasurementFormatTest {

    private val cmKg = DisplayUnits("cm", "kg")

    private val enLabels = UnitLabels.English
    private val ruLabels = UnitLabels(
        kg = "кг",
        lb = "фунт",
        cm = "см",
        inch = "дюйм",
        minutes = "мин",
        hours = "ч",
        kcal = "ккал",
        bpm = "уд/мин",
        milliseconds = "мс",
        vo2 = "мл/кг/мин",
        mmolL = "ммоль/л",
        mmhg = "мм рт. ст.",
        brpm = "д/мин",
        km = "км",
        celsius = "°C",
    )

    private val waist = MeasurementCatalog.spec(MetricKind.WAIST)
    private val bodyFat = MeasurementCatalog.spec(MetricKind.BODY_FAT)
    private val weight = MeasurementCatalog.spec(MetricKind.WEIGHT)
    private val muscle = MeasurementCatalog.spec(MetricKind.MUSCLE_MASS)
    private val visceral = MeasurementCatalog.spec(MetricKind.VISCERAL_LEVEL)

    @Test
    fun `display step follows the metric grid in every unit`() {
        assertEquals(0.5, MeasurementFormat.displayStep(waist, cmKg), 1e-9)
        assertEquals(0.2, MeasurementFormat.displayStep(waist, DisplayUnits("in", "kg")), 1e-9)
        assertEquals(0.1, MeasurementFormat.displayStep(bodyFat, cmKg), 1e-9)
        assertEquals(0.1, MeasurementFormat.displayStep(weight, cmKg), 1e-9)
        assertEquals(0.22, MeasurementFormat.displayStep(muscle, DisplayUnits("cm", "lb")), 1e-9)
        assertEquals(1.0, MeasurementFormat.displayStep(visceral, cmKg), 1e-9)
    }

    @Test
    fun `toDisplay converts canonical values without rounding`() {
        assertEquals(81.5, MeasurementFormat.toDisplay(waist, 815.0, cmKg), 1e-9)
        assertEquals(
            815.0 / MeasurementFormat.MM_PER_INCH,
            MeasurementFormat.toDisplay(waist, 815.0, DisplayUnits("in", "kg")),
            1e-9
        )
        assertEquals(18.5, MeasurementFormat.toDisplay(bodyFat, 185.0, cmKg), 1e-9)
        assertEquals(75.53, MeasurementFormat.toDisplay(weight, 75_530.0, cmKg), 1e-9)
        assertEquals(
            75_530.0 / GRAMS_PER_LB,
            MeasurementFormat.toDisplay(weight, 75_530.0, DisplayUnits("cm", "lb")),
            1e-9
        )
        assertEquals(12.0, MeasurementFormat.toDisplay(visceral, 12.0, cmKg), 1e-9)
    }

    @Test
    fun `fromDisplay round-trips the metric grid`() {
        assertEquals(815.0, MeasurementFormat.fromDisplay(waist, 81.5, cmKg), 1e-9)
        assertEquals(185.0, MeasurementFormat.fromDisplay(bodyFat, 18.5, cmKg), 1e-9)
        assertEquals(75_530.0, MeasurementFormat.fromDisplay(weight, 75.53, cmKg), 1e-9)
        assertEquals(12.0, MeasurementFormat.fromDisplay(visceral, 12.0, cmKg), 1e-9)
        assertEquals(815.1, MeasurementFormat.fromDisplay(waist, 81.51, cmKg), 1e-9)
    }

    @Test
    fun `fromDisplay never escapes the plausible bounds at the imperial ends`() {
        val minIn = MeasurementFormat.toDisplay(waist, waist.minValue, DisplayUnits("in", "kg"))
        val maxIn = MeasurementFormat.toDisplay(waist, waist.maxValue, DisplayUnits("in", "kg"))
        val lo = MeasurementFormat.fromDisplay(waist, minIn, DisplayUnits("in", "kg"))
        val hi = MeasurementFormat.fromDisplay(waist, maxIn, DisplayUnits("in", "kg"))
        assertEquals(waist.minValue, lo, 0.0)
        assertEquals(waist.maxValue, hi, 0.0)
        assertTrue(waist.isValidValue(lo) && waist.isValidValue(hi))
    }

    @Test
    fun `display bounds are the catalog range in the display unit`() {
        assertEquals(40.0, MeasurementFormat.toDisplay(waist, waist.minValue, cmKg), 1e-9)
        assertEquals(250.0, MeasurementFormat.toDisplay(waist, waist.maxValue, cmKg), 1e-9)
        assertEquals(
            waist.minValue / MeasurementFormat.MM_PER_INCH,
            MeasurementFormat.toDisplay(waist, waist.minValue, DisplayUnits("in", "kg")),
            1e-9
        )
        assertEquals(
            waist.maxValue / MeasurementFormat.MM_PER_INCH,
            MeasurementFormat.toDisplay(waist, waist.maxValue, DisplayUnits("in", "kg")),
            1e-9
        )
    }

    @Test
    fun `wrist input clamps to the plausible bounds on every path out of the dialog`() {
        val wrist = MeasurementCatalog.spec(MetricKind.WRIST)
        assertEquals(wrist.minValue, MeasurementFormat.fromDisplay(wrist, 5.0, cmKg), 0.0)
        assertEquals(wrist.maxValue, MeasurementFormat.fromDisplay(wrist, 40.0, cmKg), 0.0)
        val maxIn = MeasurementFormat.toDisplay(wrist, wrist.maxValue, DisplayUnits("in", "kg"))
        assertTrue(
            wrist.isValidValue(
                MeasurementFormat.fromDisplay(
                    wrist,
                    maxIn,
                    DisplayUnits("in", "kg")
                )
            )
        )
    }

    @Test
    fun `format prints the value with a short unit label`() {
        assertEquals("81.5 cm", MeasurementFormat.format(waist, 815.0, cmKg))
        assertEquals("32.09 in", MeasurementFormat.format(waist, 815.0, DisplayUnits("in", "kg")))
        assertEquals("18.5 %", MeasurementFormat.format(bodyFat, 185.0, cmKg))
        assertEquals("75.5 kg", MeasurementFormat.format(weight, 75_500.0, cmKg))
        assertEquals("75 kg", MeasurementFormat.format(weight, 75_000.0, cmKg))
        assertEquals(
            "165.3 lb",
            MeasurementFormat.format(weight, 75_000.0, DisplayUnits("cm", "lb"))
        )
        assertEquals("12", MeasurementFormat.format(visceral, 12.0, cmKg))
    }

    @Test
    fun `the user-facing format localizes the number and the unit word`() {
        val ru = Locale.forLanguageTag("ru-RU")
        val en = Locale.US
        assertEquals("81,5 см", MeasurementFormat.format(waist, 815.0, cmKg, ru, ruLabels))
        assertEquals("75,5 кг", MeasurementFormat.format(weight, 75_500.0, cmKg, ru, ruLabels))
        assertEquals(
            "165,3 фунт",
            MeasurementFormat.format(
                weight, 75_000.0, DisplayUnits("cm", "lb"), ru, ruLabels
            )
        )
        assertEquals(
            "32,09 дюйм",
            MeasurementFormat.format(waist, 815.0, DisplayUnits("in", "kg"), ru, ruLabels)
        )
        assertEquals("18,5 %", MeasurementFormat.format(bodyFat, 185.0, cmKg, ru, ruLabels))
        assertEquals("12", MeasurementFormat.format(visceral, 12.0, cmKg, ru, ruLabels))
        assertEquals("81.5 cm", MeasurementFormat.format(waist, 815.0, cmKg, en, enLabels))
        assertEquals("75.5 kg", MeasurementFormat.format(weight, 75_500.0, cmKg, en, enLabels))
    }

    @Test
    fun `display unit label per canonical unit`() {
        assertEquals("cm", MeasurementFormat.displayUnit(waist, cmKg))
        assertEquals("in", MeasurementFormat.displayUnit(waist, DisplayUnits("in", "kg")))
        assertEquals("%", MeasurementFormat.displayUnit(bodyFat, cmKg))
        assertEquals("kg", MeasurementFormat.displayUnit(weight, cmKg))
        assertEquals("lb", MeasurementFormat.displayUnit(weight, DisplayUnits("cm", "lb")))
        assertEquals("", MeasurementFormat.displayUnit(visceral, cmKg))
    }

    @Test
    fun `display value prints the rounded number without a unit`() {
        assertEquals("81.5", MeasurementFormat.displayValue(waist, 815.0, cmKg))
        assertEquals(
            "15.75",
            MeasurementFormat.displayValue(waist, waist.minValue, DisplayUnits("in", "kg"))
        )
        assertEquals("12", MeasurementFormat.displayValue(visceral, 12.0, cmKg))
    }

    @Test
    fun `minutes format as a human-readable duration`() {
        val sleep = MeasurementCatalog.spec(MetricKind.SLEEP_MINUTES)
        val ru = Locale.forLanguageTag("ru-RU")
        assertEquals("7 h 12 min", MeasurementFormat.format(sleep, 432.0, cmKg))
        assertEquals("7 ч 12 мин", MeasurementFormat.format(sleep, 432.0, cmKg, ru, ruLabels))
        assertEquals("45 min", MeasurementFormat.format(sleep, 45.0, cmKg))
        assertEquals("45 мин", MeasurementFormat.format(sleep, 45.0, cmKg, ru, ruLabels))
        assertEquals("24 h 0 min", MeasurementFormat.format(sleep, 1440.0, cmKg))
        assertEquals("7 h 12 min", MeasurementFormat.format(sleep, 432.4, cmKg))
    }

    @Test
    fun `the user-facing format prints the no-value placeholder for a broken figure`() {
        val ru = Locale.forLanguageTag("ru-RU")
        assertEquals(NO_VALUE, MeasurementFormat.format(waist, Double.NaN, cmKg, ru, ruLabels))
        assertEquals(
            NO_VALUE,
            MeasurementFormat.format(weight, Double.POSITIVE_INFINITY, cmKg, Locale.US, enLabels),
        )
    }
}
