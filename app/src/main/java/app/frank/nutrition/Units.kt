package app.frank.nutrition

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.pow
import kotlin.math.round


const val GRAMS_PER_KG = 1000.0
const val GRAMS_PER_LB = 453.59237

/** What a UI formatter prints for a non-finite value, mirroring
 *  `R.string.nutrition_no_value` (en dash). The machine-facing formatters ([nf],
 *  [nf1], [nfInt]) keep the explicit `NaN` / `Infinity` token instead: tool text
 *  must stay ASCII and say what it got. */
const val NO_VALUE = "\u2013"

const val MIN_PLAUSIBLE_WEIGHT_G = 20_000.0
const val MAX_PLAUSIBLE_WEIGHT_G = 500_000.0

/** Typical-adult preview grip for an unset weight (DESIGN.md §6.3): shown on the
 *  ruler dial only, never persisted until the dialog's Save. */
const val UNSET_WEIGHT_GRIP_G = 70_000.0

fun isPlausibleWeightGrams(grams: Double): Boolean =
    grams.isFinite() && grams >= MIN_PLAUSIBLE_WEIGHT_G && grams <= MAX_PLAUSIBLE_WEIGHT_G

fun isWeightUnit(x: String?): Boolean = x == "kg" || x == "lb"

fun weightRulerStep(precision: Double?): Double = if (precision == 0.05) 0.05 else 0.1

fun heightRulerStep(precision: Double?): Double = if (precision == 0.5) 0.5 else 1.0

fun gramsToDisplay(grams: Double, unit: String): Double =
    if (unit == "kg") grams / GRAMS_PER_KG else grams / GRAMS_PER_LB

fun toGrams(value: Double, unit: String): Double {
    require(value.isFinite()) { "Invalid weight value: ${nf(value)}" }
    val grams = if (unit == "kg") value * GRAMS_PER_KG else value * GRAMS_PER_LB
    return round(grams)
}

fun fromGrams(grams: Double, unit: String): Double {
    val value = if (unit == "kg") grams / GRAMS_PER_KG else grams / GRAMS_PER_LB
    return round(value * 10) / 10
}

fun weightUnitLabel(unit: String, labels: UnitLabels): String = labels.weight(unit)

fun lengthUnitLabel(unit: String, labels: UnitLabels): String = labels.length(unit)

fun formatMinutes(totalMinutes: Long, labels: UnitLabels): String {
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    return if (hours <= 0) {
        "$minutes ${labels.minutes}"
    } else {
        "$hours ${labels.hours} $minutes ${labels.minutes}"
    }
}

/** Decimal places implied by the weight precision setting: 0.05 kg steps need
 *  two, the 0.1 default needs one. */
fun weightDecimals(precision: Double?): Int = if (precision == 0.05) 2 else 1

/**
 * Formats a weight at the user's chosen precision. Passing [precision] keeps
 * trailing zeros (`75.0 kg`, `70.05 kg`) so the display matches the ruler step;
 * omitting it keeps the historical compact form that drops `.0`.
 */
fun formatWeight(grams: Double, unit: String, precision: Double? = null): String {
    if (!grams.isFinite()) return nf(grams) + " " + unit
    if (precision == null) return nf(fromGrams(grams, unit)) + " " + unit
    return formatFixed(grams, unit, precision, Locale.US) + " " + unit
}

fun formatWeight(
    grams: Double,
    unit: String,
    locale: Locale,
    labels: UnitLabels,
    precision: Double? = null,
): String {
    if (!grams.isFinite()) return NO_VALUE
    if (precision == null) {
        return formatLocalized(fromGrams(grams, unit), locale) + " " +
            weightUnitLabel(unit, labels)
    }
    return formatFixed(grams, unit, precision, locale) + " " + weightUnitLabel(unit, labels)
}

private fun formatFixed(grams: Double, unit: String, precision: Double, locale: Locale): String {
    val value = gramsToDisplay(grams, unit)
    val places = weightDecimals(precision)
    val rounded = java.math.BigDecimal.valueOf(value)
        .setScale(places, java.math.RoundingMode.HALF_UP)
    val format = NumberFormat.getNumberInstance(locale)
    format.isGroupingUsed = false
    format.minimumFractionDigits = places
    format.maximumFractionDigits = places
    return format.format(rounded)
}

/**
 * Display text for a value in [locale]'s digits and separators: at most three
 * fraction digits, half-up, trailing zeros dropped, no grouping. Whole values
 * used to go through `toLong().toString()` (ASCII digits) and fractions through
 * a default `NumberFormat` (half-even), so one line could mix digit shapes and
 * round two ways; this now shares [formatQuantity]'s single policy.
 */
fun formatLocalized(v: Double, locale: Locale): String = formatQuantity(v, locale, decimals = 3)

/**
 * Display text for one measured value inside UI copy: at most [decimals]
 * fraction digits with trailing zeros dropped, in [locale]'s separators, no
 * grouping. A product's own precision never reaches the screen: Open Food Facts
 * serving weights derived from fluid ounces arrive as `236.588`, and the figure
 * shown, offered and stored should be `236.6`.
 *
 * This is the UI half of one policy: [nf], [nf1] and [nfInt] are the machine
 * half (ASCII, same half-up rounding), so a figure the coach quotes and the
 * figure on the screen agree to the precision each surface shows. Feed the
 * result of this function to [parseLocalizedNumber] to read it back.
 *
 * A non-finite value prints [NO_VALUE], never `NaN`: a seed the parser then
 * rejects keeps Save/Add disabled, which is the right outcome for a broken value.
 */
fun formatQuantity(value: Double, locale: Locale, decimals: Int = 1): String {
    if (!value.isFinite()) return NO_VALUE
    val places = decimals.coerceAtLeast(0)
    val rounded = BigDecimal.valueOf(value)
        .setScale(places, RoundingMode.HALF_UP)
        .stripTrailingZeros()
    val format = NumberFormat.getNumberInstance(locale)
    format.isGroupingUsed = false
    format.minimumFractionDigits = 0
    format.maximumFractionDigits = places
    return format.format(rounded)
}

/**
 * Reads back what [formatQuantity], [formatDecimal] or a locale formatter wrote:
 * transliterates every Unicode decimal digit to ASCII and accepts any locale's
 * decimal mark. A field seeded with `236,6`, `٢٣٦٫٦` or `236.6` must parse to the
 * same number in all three, or the dialog's Save/Add would stay disabled for a
 * whole class of system locales.
 */
fun parseLocalizedNumber(text: String): Double? {
    val normalized = asciiDigits(text.trim())
        .replace(',', '.')
        .replace('\u066B', '.')
        .replace("\u00A0", "")
        .replace("\u202F", "")
    return normalized.toDoubleOrNull()?.takeIf { it.isFinite() }
}

fun pickWriteUnit(explicit: String?, preference: String?): String {
    val unit = explicit ?: preference
    require(unit != null && isWeightUnit(unit)) {
        "No weight unit given and no preference set. Pass unit ('kg' or 'lb'), or set a default first with set_units."
    }
    return unit
}

fun toStoredInteger(value: Double): Int = round(value).toInt()

fun roundTo(value: Double, places: Int): Double {
    val f = 10.0.pow(places)
    return round(value * f) / f
}

/**
 * Whole units of a quantity for text: rounds half-up, never truncates. Calories
 * and milligrams are read as integers (`308 kcal`, `61 mg`), so a 307.8 kcal
 * meal is 308 and a 60.9 mg cola is 61, in coach text exactly as on screen.
 */
fun nfInt(v: Double): String = nfFixed(v, decimals = 0)

/**
 * One-decimal figure for text: the precision macros, portions and goals are
 * logged at. Rounds exactly like [formatQuantity], so a figure the coach quotes
 * and the figure on screen never disagree.
 */
fun nf1(v: Double): String = nfFixed(v, decimals = 1)

/** [nf]'s rounding (half-up, trailing zeros dropped) at a fixed decimal cap. */
private fun nfFixed(v: Double, decimals: Int): String {
    if (!v.isFinite()) return v.toString()
    if (v == 0.0) return "0"
    return BigDecimal.valueOf(v)
        .setScale(decimals, RoundingMode.HALF_UP)
        .stripTrailingZeros()
        .toPlainString()
}

/**
 * Compact decimal for machine-facing text: coach prompts and tool results, CSV,
 * the PDF export, log lines. ASCII digits and `.`, no grouping, never an
 * exponent.
 *
 * Six significant digits keep every figure the app tracks exact (the finest
 * grid is 0.05 kg, measurements carry two decimals) while cutting the binary
 * tail a scaled or summed double carries: `8.7 * 7` prints `60.9`, not
 * `60.89999999999999`. Display copy inside UI strings uses [formatQuantity],
 * which adds the locale's separator.
 */
fun nf(v: Double): String {
    if (!v.isFinite()) return v.toString()
    if (v == 0.0) return "0"
    return BigDecimal.valueOf(v)
        .round(MathContext(NF_SIGNIFICANT_DIGITS, RoundingMode.HALF_UP))
        .stripTrailingZeros()
        .toPlainString()
}

/** Significant digits [nf] keeps before trailing zeros are dropped. */
private const val NF_SIGNIFICANT_DIGITS = 6

/**
 * The machine-facing number formatter for the shared narrative builders
 * (`computeWeeklyDigest`, `computeTrends`, `computeMealPatterns`,
 * `computeWeightTrend`, `bodyMetricLines`): ASCII, half-up, at the precision
 * the builder asks for. Their UI callers pass [uiNumber] instead.
 */
val machineNumber: (Double, Int) -> String = { value, decimals ->
    when (decimals) {
        0 -> nfInt(value)
        1 -> nf1(value)
        else -> nf(roundTo(value, decimals))
    }
}

/** The UI number formatter for the same builders: [locale]'s separator and
 *  digits at the precision the builder asks for, trailing zeros dropped. */
fun uiNumber(locale: Locale): (Double, Int) -> String =
    { value, decimals -> formatQuantity(value, locale, decimals) }
