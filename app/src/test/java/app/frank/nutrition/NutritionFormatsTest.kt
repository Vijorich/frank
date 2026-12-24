package app.frank.nutrition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

class NutritionFormatsTest {

    private val ru = Locale.forLanguageTag("ru-RU")
    private val en = Locale.forLanguageTag("en-US")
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
    private val enLabels = UnitLabels.English

    @Test
    fun `explicit date formats render the pattern`() {
        val iso = "2026-08-27"
        assertEquals("27.08.2026", NutritionFormats.formatDate(iso, "dd.MM.yyyy", ru))
        assertEquals("08/27/2026", NutritionFormats.formatDate(iso, "MM/dd/yyyy", en))
        assertEquals("27.08.26", NutritionFormats.formatDate(iso, "dd.MM.yy", ru))
        assertEquals("2026-08-27", NutritionFormats.formatDate(iso, "iso", en))
    }

    @Test
    fun `system date format follows the locale`() {
        val iso = "2026-08-27"
        val ruSystem = NutritionFormats.formatDate(iso, null, ru)
        assertTrue(ruSystem.contains("27"))
        val enSystem = NutritionFormats.formatDate(iso, null, en)
        assertTrue(enSystem.contains("27"))
        // The system SHORT style omits the century in en-US; other locales may not.
        assertFalse(enSystem.contains("2026"))
    }

    @Test
    fun `system short dates are zero-padded so adjacent days keep one length`() {
        // en-US SHORT is "M/d/yy": unpadded, 11/9/26 vs 11/10/26 differ in length
        // and would roll the diary's whole date line. Padding gives per-character
        // cells and a stable width (user decision 2026-12-03).
        val nine = NutritionFormats.formatDate("2026-11-09", null, en)
        val ten = NutritionFormats.formatDate("2026-11-10", null, en)
        assertEquals("11/09/26", nine)
        assertEquals("11/10/26", ten)
        assertEquals(nine.length, ten.length)
        // Locales whose SHORT pattern is already padded are untouched. ru's year
        // width varies by platform CLDR (yy on Android, yyyy on some JDKs), so pin
        // only the padded day/month prefix.
        assertTrue(NutritionFormats.formatDate("2026-11-09", null, ru).startsWith("09.11."))
    }

    @Test
    fun `unknown setting and corrupt date fall back safely`() {
        val iso = "2026-08-27"
        assertEquals(iso, NutritionFormats.formatDate(iso, "bogus", en))
        assertEquals("garbage", NutritionFormats.formatDate("garbage", "dd.MM.yyyy", en))
    }

    @Test
    fun `entry date-time keeps the time part`() {
        val instant = Instant.parse("2026-08-27T14:30:00Z")
        val text = NutritionFormats.formatDateTime(instant, ZoneId.of("UTC"), "dd.MM.yyyy", ru)
        assertEquals("27.08.2026 14:30", text)
    }

    @Test
    fun `length unit defaults follow the locale`() {
        assertEquals("in", NutritionFormats.defaultLengthUnit(Locale.forLanguageTag("en-US")))
        assertEquals("in", NutritionFormats.defaultLengthUnit(Locale.forLanguageTag("en-LR")))
        assertEquals("in", NutritionFormats.defaultLengthUnit(Locale.forLanguageTag("my-MM")))
        assertEquals("cm", NutritionFormats.defaultLengthUnit(ru))
        assertEquals("cm", NutritionFormats.defaultLengthUnit(Locale.forLanguageTag("de-DE")))
        assertEquals("cm", NutritionFormats.lengthUnit(null, ru))
        assertEquals("in", NutritionFormats.lengthUnit("in", ru))
        assertEquals("cm", NutritionFormats.lengthUnit("bogus", ru))
    }

    @Test
    fun `week start defaults follow the locale and honor the override`() {
        assertEquals(DayOfWeek.MONDAY, NutritionFormats.weekStart(null, ru))
        assertEquals(DayOfWeek.SUNDAY, NutritionFormats.weekStart(null, en))
        assertEquals(DayOfWeek.MONDAY, NutritionFormats.weekStart(1, en))
        assertEquals(DayOfWeek.SUNDAY, NutritionFormats.weekStart(7, ru))
        assertEquals(DayOfWeek.SUNDAY, NutritionFormats.weekStart(3, en))
    }

    @Test
    fun `height ruler converts to the display unit and back`() {
        assertEquals(175.0, NutritionFormats.heightRulerValue(175f, "cm"), 0.0)
        assertEquals(69.0, NutritionFormats.heightRulerValue(175f, "in"), 0.0)
        assertEquals(170.0, NutritionFormats.heightRulerValue(null, "cm"), 0.0)
        assertEquals(67.0, NutritionFormats.heightRulerValue(null, "in"), 0.0)
        assertEquals(175.0f, NutritionFormats.heightCmFromRuler(175.0, "cm"), 0.0f)
        assertEquals(175.26f, NutritionFormats.heightCmFromRuler(69.0, "in"), 0.0f)
        assertEquals(100.0, NutritionFormats.heightRulerRange("cm").start, 0.0)
        assertEquals(220.0, NutritionFormats.heightRulerRange("cm").endInclusive, 0.0)
        assertEquals(39.0, NutritionFormats.heightRulerRange("in").start, 0.0)
        assertEquals(87.0, NutritionFormats.heightRulerRange("in").endInclusive, 0.0)
    }

    @Test
    fun `height ruler formats like the display formatter`() {
        assertEquals("175 см", NutritionFormats.formatHeightRuler(175.0, "cm", ru, ruLabels))
        assertEquals("175 cm", NutritionFormats.formatHeightRuler(174.6, "cm", en, enLabels))
        assertEquals("5'9\"", NutritionFormats.formatHeightRuler(68.9, "in", en, enLabels))
        assertEquals("6'0\"", NutritionFormats.formatHeightRuler(71.65, "in", en, enLabels))
    }

    @Test
    fun `height ruler edit is the bare editable number without a unit marker`() {
        assertEquals("175", NutritionFormats.formatHeightRulerEdit(175.0, "cm"))
        assertEquals("175", NutritionFormats.formatHeightRulerEdit(174.6, "cm"))
        assertEquals("5'9", NutritionFormats.formatHeightRulerEdit(68.9, "in"))
        assertEquals("6'0", NutritionFormats.formatHeightRulerEdit(71.65, "in"))
    }

    @Test
    fun `height ruler keyboard accepts feet-and-inches and plain values`() {
        assertEquals(69.0, NutritionFormats.parseHeightRuler("5'9\"", "in")!!, 0.0)
        assertEquals(69.0, NutritionFormats.parseHeightRuler("5'9", "in")!!, 0.0)
        assertEquals(69.0, NutritionFormats.parseHeightRuler("5 9", "in")!!, 0.0)
        assertEquals(69.5, NutritionFormats.parseHeightRuler("5'9.5\"", "in")!!, 0.0)
        assertEquals(60.0, NutritionFormats.parseHeightRuler("5'", "in")!!, 0.0)
        assertEquals(69.0, NutritionFormats.parseHeightRuler("69", "in")!!, 0.0)
        assertEquals(175.0, NutritionFormats.parseHeightRuler("175 см", "cm")!!, 0.0)
        assertEquals(175.0, NutritionFormats.parseHeightRuler("175", "cm")!!, 0.0)
        assertEquals(175.5, NutritionFormats.parseHeightRuler("175,5 см", "cm")!!, 0.0)
        assertNull(NutritionFormats.parseHeightRuler("abc'xy", "in"))
        assertNull(NutritionFormats.parseHeightRuler("garbage", "in"))
        assertNull(NutritionFormats.parseHeightRuler("", "cm"))
    }

    @Test
    fun `weight and height ruler steps follow the precision setting`() {
        assertEquals(0.1, weightRulerStep(null), 0.0)
        assertEquals(0.1, weightRulerStep(1.0), 0.0)
        assertEquals(0.05, weightRulerStep(0.05), 0.0)
        assertEquals(1.0, heightRulerStep(null), 0.0)
        assertEquals(1.0, heightRulerStep(1.0), 0.0)
        assertEquals(0.5, heightRulerStep(0.5), 0.0)
    }

    @Test
    fun `height ruler shows decimals only when the precision asks for them`() {
        assertEquals("175 см", NutritionFormats.formatHeightRuler(175.0, "cm", ru, ruLabels, 1.0))
        assertEquals("175 cm", NutritionFormats.formatHeightRuler(175.0, "cm", en, enLabels, 1.0))
        assertEquals("175,5 см", NutritionFormats.formatHeightRuler(175.5, "cm", ru, ruLabels, 0.5))
        assertEquals("175.5 cm", NutritionFormats.formatHeightRuler(175.5, "cm", en, enLabels, 0.5))
    }

    @Test
    fun `validators accept only known keys`() {
        assertTrue(NutritionFormats.isLengthUnit("cm"))
        assertTrue(NutritionFormats.isLengthUnit("in"))
        assertFalse(NutritionFormats.isLengthUnit("ft"))
    }

    @Test
    fun `history headers and rows format a full ISO date`() {
        val iso = "2026-10-15"
        assertEquals("2026 October", NutritionFormats.formatMonthYear(iso, en))
        val ruHeader = NutritionFormats.formatMonthYear(iso, ru)
        assertTrue(ruHeader.startsWith("2026"))
        assertTrue(ruHeader.contains("октябр", ignoreCase = true))
        // Measurement rows carry a numeric, zero-padded day/month in the locale's
        // own short-date order instead of repeating the month name.
        assertEquals("12/24", NutritionFormats.formatNumericDayMonth("2026-12-24", en))
        assertEquals("24.12", NutritionFormats.formatNumericDayMonth("2026-12-24", ru))
        assertEquals("01/09", NutritionFormats.formatNumericDayMonth("2026-01-09", en))
        assertEquals("09.01", NutritionFormats.formatNumericDayMonth("2026-01-09", ru))
        assertEquals("09/01", NutritionFormats.formatNumericDayMonth("2026-01-09", Locale.UK))
        // Widget chart axes keep the named day-month label.
        assertEquals("Oct 15", NutritionFormats.formatDayMonth(iso, en))
        assertEquals("15 окт.", NutritionFormats.formatDayMonth(iso, ru))
    }

    @Test
    fun `history date formatters fall back to the raw string`() {
        assertEquals("garbage", NutritionFormats.formatMonthYear("garbage", en))
        assertEquals("garbage", NutritionFormats.formatDayMonth("garbage", en))
        assertEquals("garbage", NutritionFormats.formatNumericDayMonth("garbage", en))
    }

    @Test
    fun `formatTime is a locale-independent clock`() {
        val instant = Instant.parse("2026-10-15T07:30:00Z")
        assertEquals("07:30", NutritionFormats.formatTime(instant, ZoneId.of("UTC")))
        assertEquals("10:30", NutritionFormats.formatTime(instant, ZoneId.of("Europe/Moscow")))
    }

    @Test
    fun `the 12-hour clock writes a localized h-mm a`() {
        // The UI passes the system 12/24-hour setting; prompt and tool callers keep
        // the 24-hour default, so only the explicit false branch changes.
        val morning = Instant.parse("2026-10-15T07:30:00Z")
        assertEquals(
            "7:30 AM",
            NutritionFormats.formatTime(
                morning,
                ZoneId.of("UTC"),
                is24Hour = false,
                locale = Locale.forLanguageTag("en-US"),
            ),
        )
        assertEquals(
            "07:30",
            NutritionFormats.formatTime(morning, ZoneId.of("UTC"), is24Hour = true, locale = en),
        )
    }

    @Test
    fun `formatDateTime follows the 12-hour setting`() {
        val instant = Instant.parse("2026-10-15T14:30:00Z")
        assertEquals(
            "10/15/2026 2:30 PM",
            NutritionFormats.formatDateTime(
                instant,
                ZoneId.of("UTC"),
                "MM/dd/yyyy",
                Locale.forLanguageTag("en-US"),
                is24Hour = false,
            ),
        )
        assertEquals(
            "10/15/2026 14:30",
            NutritionFormats.formatDateTime(instant, ZoneId.of("UTC"), "MM/dd/yyyy", en),
        )
    }
}
