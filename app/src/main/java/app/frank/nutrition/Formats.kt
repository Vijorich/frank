package app.frank.nutrition

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.FormatStyle
import java.time.chrono.IsoChronology
import java.time.temporal.WeekFields
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.roundToInt

/** Characters outside a quoted literal that name a single day or month field. */
private val SingleDayField = Regex("(?<!d)d(?!d)")
private val SingleMonthField = Regex("(?<!M)M(?!M)")

object NutritionFormats {

    val DATE_FORMAT_KEYS = listOf("dd.MM.yyyy", "MM/dd/yyyy", "dd.MM.yy", "iso")

    /** `DateTimeFormatter` is immutable and thread-safe, so one cache serves every
     *  caller. Building one parses the pattern, which is not free on the per-row date
     *  labels the history lists render. */
    private data class FormatterKey(val pattern: String, val locale: Locale)

    private val formatters = ConcurrentHashMap<FormatterKey, DateTimeFormatter>()
    private val paddedShortPatterns = ConcurrentHashMap<Locale, String>()
    private val paddedShortDates = ConcurrentHashMap<Locale, DateTimeFormatter>()
    private val numericDayMonths = ConcurrentHashMap<Locale, DateTimeFormatter>()
    private val dayMonths = ConcurrentHashMap<Locale, DateTimeFormatter>()

    private fun formatterOf(pattern: String, locale: Locale): DateTimeFormatter =
        formatters.getOrPut(FormatterKey(pattern, locale)) {
            DateTimeFormatter.ofPattern(pattern, locale)
        }

    fun isLengthUnit(x: String?): Boolean = x == "cm" || x == "in"

    private val IMPERIAL_LENGTH_COUNTRIES = setOf("US", "LR", "MM")

    fun defaultLengthUnit(locale: Locale): String =
        if (locale.country in IMPERIAL_LENGTH_COUNTRIES) "in" else "cm"

    fun lengthUnit(setting: String?, locale: Locale): String =
        if (isLengthUnit(setting)) setting!! else defaultLengthUnit(locale)

    fun weekStart(setting: Int?, locale: Locale): DayOfWeek = when (setting) {
        1 -> DayOfWeek.MONDAY
        7 -> DayOfWeek.SUNDAY
        else -> WeekFields.of(locale).firstDayOfWeek
    }

    fun formatDate(dateIso: String, setting: String?, locale: Locale): String {
        val date = runCatching { LocalDate.parse(dateIso) }.getOrNull() ?: return dateIso
        return when {
            setting == null -> paddedLocalizedShortDate(locale).format(date)

            setting in DATE_FORMAT_KEYS && setting != "iso" ->
                date.format(formatterOf(setting, locale))

            else -> dateIso
        }
    }

    /**
     * The system locale's SHORT date, zero-padded: single-digit day and month
     * fields render as two digits ("11/9/26" → "11/09/26"), so adjacent days keep
     * one length — the diary's rolling date pairs characters cell by cell, and a
     * length change would roll the whole line and shift the row's width (user
     * decision 2026-12-03). Locales whose SHORT pattern spells month names keep
     * them: such dates still roll as one line. Quoted literals in the pattern are
     * never touched.
     *
     * Cached per locale: this runs for every history row's date label, and the
     * pattern rewrite compiles two regexes.
     */
    private fun paddedLocalizedShortPattern(locale: Locale): String =
        paddedShortPatterns.getOrPut(locale) {
            val pattern = DateTimeFormatterBuilder.getLocalizedDateTimePattern(
                FormatStyle.SHORT, null, IsoChronology.INSTANCE, locale,
            )
            pattern.split("'").mapIndexed { index, chunk ->
                // Odd chunks are quoted literals; only pad outside them.
                if (index % 2 == 1) chunk else chunk
                    .replace(SingleDayField, "dd")
                    .replace(SingleMonthField, "MM")
            }.joinToString("'")
        }

    private fun paddedLocalizedShortDate(locale: Locale): DateTimeFormatter =
        paddedShortDates.getOrPut(locale) {
            formatterOf(paddedLocalizedShortPattern(locale), locale)
        }

    /**
     * The locale's own day-and-month order, taken from its MEDIUM date pattern
     * with the year (and era) removed: `MMM d` for en-US, `d MMM` for en-GB and
     * ru, `M月d日` for ja. A fixed `d MMM` reads as a foreign date order to
     * every month-first locale.
     */
    private fun localizedDayMonth(locale: Locale): DateTimeFormatter =
        dayMonths.getOrPut(locale) {
            val medium = DateTimeFormatterBuilder.getLocalizedDateTimePattern(
                FormatStyle.MEDIUM, null, IsoChronology.INSTANCE, locale,
            )
            formatterOf(withoutYear(medium), locale)
        }

    /** [pattern] without its year and era field runs, and without the literal
     *  text that surrounded them (`MMM d, yyyy` → `MMM d`, `d MMM yyyy 'г.'` →
     *  `d MMM`, `yyyy年M月d日` → `M月d日`). */
    private fun withoutYear(pattern: String): String {
        val tokens = patternTokens(pattern)
        val kept = tokens.filterNot { it.isYearField() }
        val first = kept.indexOfFirst { it.isField() }
        val last = kept.indexOfLast { it.isField() }
        return if (first < 0) "d MMM" else kept.subList(first, last + 1).joinToString("")
    }

    /** Splits a pattern into quoted literals, runs of pattern letters and
     *  single literal characters; `''` inside a quoted literal stays part of it. */
    private fun patternTokens(pattern: String): List<String> = buildList {
        var i = 0
        while (i < pattern.length) {
            val c = pattern[i]
            when {
                c == '\'' -> {
                    var j = i + 1
                    while (j < pattern.length) {
                        if (pattern[j] != '\'') {
                            j++
                        } else if (j + 1 < pattern.length && pattern[j + 1] == '\'') {
                            j += 2
                        } else {
                            break
                        }
                    }
                    val stop = if (j < pattern.length) j + 1 else pattern.length
                    add(pattern.substring(i, stop))
                    i = stop
                }

                c.isPatternLetter() -> {
                    var j = i
                    while (j < pattern.length && pattern[j] == c) j++
                    add(pattern.substring(i, j))
                    i = j
                }

                else -> {
                    add(c.toString())
                    i++
                }
            }
        }
    }

    private fun String.isField(): Boolean = first().isPatternLetter()

    private fun String.isYearField(): Boolean = isField() && all { it in "GyYu" }

    private fun Char.isPatternLetter(): Boolean = code < 128 && isLetter()

    fun formatDateTime(
        instant: Instant,
        zone: ZoneId,
        setting: String?,
        locale: Locale,
        is24Hour: Boolean = true,
    ): String {
        val zoned = instant.atZone(zone)
        val date = formatDate(zoned.toLocalDate().toString(), setting, locale)
        val time = zoned.toLocalTime().format(timeFormatter(locale, is24Hour))
        return "$date $time"
    }

    /**
     * The clock every surface shares: `HH:mm` while the system is on 24-hour
     * time, `h:mm a` while it is on 12-hour time, so a row and the time picker
     * beside it never disagree. Prompt and tool callers keep the 24-hour default.
     */
    fun timeFormatter(locale: Locale, is24Hour: Boolean): DateTimeFormatter =
        formatterOf(if (is24Hour) "HH:mm" else "h:mm a", locale)

    /** "2026 October" — the group label the history lists use. The year leads so a
     *  multi-year history scans year first, then month; each row carries the numeric
     *  day/month + time instead of repeating the date. */
    fun formatMonthYear(dateIso: String, locale: Locale): String {
        val date = runCatching { LocalDate.parse(dateIso) }.getOrNull() ?: return dateIso
        return date.format(formatterOf("yyyy LLLL", locale))
    }

    /** "15 Oct" — the named day-month label widget chart axes use. The order is
     *  the locale's own (see [localizedDayMonth]). */
    fun formatDayMonth(dateIso: String, locale: Locale): String {
        val date = runCatching { LocalDate.parse(dateIso) }.getOrNull() ?: return dateIso
        return date.format(localizedDayMonth(locale))
    }

    /** "12/24" (en-US) or "24.12" (ru) — the numeric day-month label the measurement
     *  history rows carry under a [formatMonthYear] header. The order and separators
     *  come from the locale's own SHORT date pattern with the year removed, zero-padded
     *  like the rest of the app's short dates so adjacent days keep one width. */
    fun formatNumericDayMonth(dateIso: String, locale: Locale): String {
        val date = runCatching { LocalDate.parse(dateIso) }.getOrNull() ?: return dateIso
        return date.format(numericDayMonth(locale))
    }

    private fun numericDayMonth(locale: Locale): DateTimeFormatter =
        numericDayMonths.getOrPut(locale) {
            formatterOf(withoutYear(paddedLocalizedShortPattern(locale)), locale)
        }

    /**
     * `HH:mm`, or `h:mm a` when [is24Hour] is false. [locale] supplies the
     * AM/PM text; the default keeps prompt and tool text independent of the
     * device.
     */
    fun formatTime(
        instant: Instant,
        zone: ZoneId,
        is24Hour: Boolean = true,
        locale: Locale = Locale.getDefault(Locale.Category.FORMAT),
    ): String =
        instant.atZone(zone).toLocalTime().format(timeFormatter(locale, is24Hour))

    const val HEIGHT_RULER_FALLBACK_CM = 170.0

    const val HEIGHT_RULER_CM_MIN = 100.0

    const val HEIGHT_RULER_CM_MAX = 220.0

    const val HEIGHT_RULER_IN_MIN = 39.0

    const val HEIGHT_RULER_IN_MAX = 87.0

    fun heightRulerValue(heightCm: Float?, lengthUnit: String, step: Double = 1.0): Double {
        val cm =
            heightCm?.takeIf { it.isFinite() && it > 0.0 }?.toDouble() ?: HEIGHT_RULER_FALLBACK_CM
        return if (lengthUnit == "in") (cm / 2.54).roundToInt().toDouble()
        else roundToStep(cm, step)
    }

    fun heightCmFromRuler(value: Double, lengthUnit: String): Float =
        (if (lengthUnit == "in") value * 2.54 else value).toFloat()

    fun heightRulerRange(lengthUnit: String): ClosedFloatingPointRange<Double> =
        if (lengthUnit == "in") HEIGHT_RULER_IN_MIN..HEIGHT_RULER_IN_MAX
        else HEIGHT_RULER_CM_MIN..HEIGHT_RULER_CM_MAX

    fun formatHeightRuler(
        value: Double,
        lengthUnit: String,
        locale: Locale,
        labels: UnitLabels,
        step: Double = 1.0
    ): String {
        if (lengthUnit == "in") {
            val totalInches = value.roundToInt()
            return "${totalInches / 12}'${totalInches % 12}\""
        }
        return formatStepValue(value, step, locale) + " " + lengthUnitLabel("cm", labels)
    }

    fun formatHeightRulerEdit(
        value: Double,
        lengthUnit: String,
        locale: Locale = Locale.US,
        step: Double = 1.0
    ): String {
        if (lengthUnit == "in") {
            val totalInches = value.roundToInt()
            return "${totalInches / 12}'${totalInches % 12}"
        }
        return formatStepValue(value, step, locale)
    }

    fun parseHeightRuler(text: String, lengthUnit: String): Double? {
        val t = text.trim()
        if (lengthUnit != "in") {
            return parseLocalizedNumber(t.removeSuffix("см").removeSuffix("cm").trim())
        }
        return parseFeetInches(t) ?: parseLocalizedNumber(t)
    }

    private fun parseFeetInches(text: String): Double? {
        val t = text.trim().trimEnd('"', '″').trim().replace('’', '\'')
        if (t.isEmpty()) return null
        val at = t.indexOf('\'')
        if (at >= 0) {
            val feet = parseLocalizedNumber(t.substring(0, at)) ?: return null
            val tail = t.substring(at + 1).trim()
            val inches = if (tail.isEmpty()) 0.0 else parseLocalizedNumber(tail) ?: return null
            return feet * 12.0 + inches
        }
        val parts = t.split(Regex("\\s+"))
        if (parts.size == 2) {
            val feetValue = parseLocalizedNumber(parts[0]) ?: return null
            val inchesValue = parseLocalizedNumber(parts[1]) ?: return null
            return feetValue * 12.0 + inchesValue
        }
        return null
    }

    private fun roundToStep(v: Double, step: Double): Double = round(v / step) * step

    private fun formatStepValue(value: Double, step: Double, locale: Locale): String {
        val places = stepDecimalPlaces(step)
        val factor = 10.0.pow(places)
        val rounded = round(value * factor) / factor
        return String.format(locale, "%.${places}f", rounded)
    }

    private fun stepDecimalPlaces(step: Double): Int {
        var scaled = step
        var places = 0
        while (places < 8 && abs(scaled - round(scaled)) > 1e-9) {
            scaled *= 10
            places++
        }
        return places
    }
}

/** Transliterates every Unicode decimal digit to ASCII so the numeric parsers can
 *  read back what the locale formatters wrote (Arabic-Indic, Devanagari, full-width
 *  digits in the edit fields prefilled from [MeasurementFormat]). */
internal fun asciiDigits(text: String): String = buildString(text.length) {
    for (ch in text) {
        val d = Character.digit(ch, 10)
        append(if (d >= 0) ('0' + d) else ch)
    }
}
