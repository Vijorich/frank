package app.frank.chatwidgets

import app.frank.nutrition.GoalLimit
import app.frank.nutrition.NO_VALUE
import app.frank.nutrition.NutritionFormats
import app.frank.nutrition.exceedingTarget
import app.frank.nutrition.weightDecimals
import app.frank.widgetpayload.TrendsDay
import app.frank.widgetpayload.WeightDay
import app.frank.widgetpayload.WidgetGoals
import app.frank.widgetpayload.widgetPayloadJson
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.NumberFormat
import java.time.LocalDate
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A hard ceiling is stored by name; the goal enum itself never crosses the wire. */
internal fun WidgetGoals.isHardCeiling(limit: GoalLimit): Boolean = limit.name in hardCeilings

internal inline fun <reified T> parseWidgetPayload(json: String): T? =
    runCatching { widgetPayloadJson.decodeFromString<T>(json) }.getOrNull()

internal fun parseIsoDay(iso: String?): LocalDate? =
    runCatching { LocalDate.parse(iso) }.getOrNull()

/** A card date in the user's [setting] ([app.frank.settings.LocalDateFormat], null
 *  for the zero-padded system SHORT). Cards follow the same date setting as the
 *  diary, so a stored transcript and the current diary read one way; an
 *  unparsable value prints as stored. */
internal fun dayLabel(iso: String?, setting: String?, locale: Locale): String {
    if (iso == null) return ""
    return NutritionFormats.formatDate(iso, setting, locale)
}

/** A multi-day window as "start – end", both ends in [setting]'s date format.
 *  A window is never abbreviated to "5–7 Jul": the user's setting decides what a
 *  date looks like, and it may carry a year or a different field order. */
internal fun summaryRangeLabel(
    start: String?,
    end: String?,
    setting: String?,
    locale: Locale,
): String = dayLabel(start, setting, locale) + " – " + dayLabel(end, setting, locale)

internal fun recordedAverage(days: List<TrendsDay>, pick: (TrendsDay) -> Double?): Double? {
    var sum = 0.0
    var seen = 0
    for (day in days) {
        val v = pick(day) ?: continue
        seen++
        sum += v
    }
    if (seen == 0) return null
    return sum / seen
}

internal fun trendsDayHasNutrients(day: TrendsDay): Boolean =
    day.calories != null || day.proteinG != null || day.carbsG != null || day.fatG != null ||
        day.fiberG != null || day.sugarG != null || day.caffeineMg != null || day.sodiumMg != null

internal fun trendsDayHasData(day: TrendsDay): Boolean =
    trendsDayHasNutrients(day) || (day.waterMl ?: 0) > 0

/** Water alone has no nutrition trend. Any recorded nutrient, including an explicit
 *  zero or an optional-only meal, keeps the range out of the false empty state. */
internal fun trendsRangeHasNutrients(days: List<TrendsDay>): Boolean =
    days.any(::trendsDayHasNutrients)

internal fun fmtInt(v: Double, locale: Locale): String = widgetNumber(v, locale, WIDGET_FORMAT_INT, 0)

internal fun fmt1(v: Double, locale: Locale): String =
    widgetNumber(v, locale, WIDGET_FORMAT_ONE_DECIMAL, 1)

internal fun w1(v: Double, locale: Locale): String =
    widgetNumber(v, locale, WIDGET_FORMAT_WHOLE_DECIMAL, 1)

/** A weight at the user's [precision]: [weightDecimals] fraction digits with
 *  trailing zeros kept, grouping on. This is the card-side twin of the UI
 *  `formatWeight` form, so a weight card, the weight section and the diary PDF
 *  all print `75.0` or `75.05` for the same reading. */
internal fun widgetWeight(v: Double, precision: Double?, locale: Locale): String =
    if (weightDecimals(precision) == 2) {
        widgetNumber(v, locale, WIDGET_FORMAT_TWO_DECIMALS, 2)
    } else {
        widgetNumber(v, locale, WIDGET_FORMAT_WHOLE_DECIMAL, 1)
    }

private const val WIDGET_FORMAT_INT = 0
private const val WIDGET_FORMAT_ONE_DECIMAL = 1
private const val WIDGET_FORMAT_WHOLE_DECIMAL = 2
private const val WIDGET_FORMAT_TWO_DECIMALS = 3

/** Entries one thread's formatter cache may hold before it is dropped: enough for
 *  two locales' full set of kinds. A locale switch therefore never accumulates
 *  one formatter per locale the process has ever seen. */
private const val WIDGET_FORMAT_CACHE_MAX = 8

private data class WidgetFormatKey(val locale: Locale, val kind: Int)

/** `DecimalFormat`s are not thread-safe, so the cache is per thread; widget cards
 *  format several values per recomposition, and allocating a formatter (and its
 *  symbols) for each one added garbage. The cache is bounded (see
 *  [WIDGET_FORMAT_CACHE_MAX]), so a process that renders many locales keeps at
 *  most a couple of locales' formatters. */
private val widgetFormats =
    ThreadLocal.withInitial { HashMap<WidgetFormatKey, DecimalFormat>() }

private fun widgetFormat(locale: Locale, kind: Int): DecimalFormat {
    val cache = widgetFormats.get()!!
    if (cache.size >= WIDGET_FORMAT_CACHE_MAX) cache.clear()
    return cache.getOrPut(WidgetFormatKey(locale, kind)) {
        val df = when (kind) {
            WIDGET_FORMAT_INT -> NumberFormat.getIntegerInstance(locale) as DecimalFormat
            WIDGET_FORMAT_ONE_DECIMAL ->
                DecimalFormat("#,##0.#", DecimalFormatSymbols.getInstance(locale))

            WIDGET_FORMAT_WHOLE_DECIMAL ->
                DecimalFormat("#,##0.0", DecimalFormatSymbols.getInstance(locale))

            else -> DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(locale))
        }
        df.roundingMode = RoundingMode.HALF_UP
        df
    }
}

/** One figure in the card's number shape: grouped, half-up, [decimals] fraction
 *  digits as the [kind]'s pattern allows. A non-finite value prints [NO_VALUE]
 *  instead of `NaN`, and a value that rounds to zero prints the zero form, so a
 *  loss of a few grams never reads `−0.0`. */
private fun widgetNumber(v: Double, locale: Locale, kind: Int, decimals: Int): String {
    if (!v.isFinite()) return NO_VALUE
    val rounded = BigDecimal.valueOf(v).setScale(decimals, RoundingMode.HALF_UP)
    val printed = if (rounded.signum() == 0) rounded.abs() else rounded
    return widgetFormat(locale, kind).format(printed)
}

/** A signed weight delta at [precision]'s decimal places: U+2212 marks a loss and
 *  a delta that rounds to zero carries no sign at all. */
internal fun signedW1(v: Double, precision: Double?, locale: Locale): String {
    if (!v.isFinite()) return NO_VALUE
    val rounded = BigDecimal.valueOf(v).setScale(weightDecimals(precision), RoundingMode.HALF_UP)
    val sign = when {
        rounded.signum() > 0 -> "+"
        rounded.signum() < 0 -> "−"
        else -> ""
    }
    return sign + widgetWeight(rounded.abs().toDouble(), precision, locale)
}

internal data class MacroBits(
    val value: Double,
    val target: Double?,
    val pct: Double?,
    val over: Boolean,
    val frac: Float,
)

internal fun macroBits(value: Double, target: Double?, ceiling: Boolean): MacroBits {
    var pct: Double? = null
    if (target != null && target > 0) {
        pct = value / target * 100
    } else if (ceiling && target == 0.0) {
        pct = if (value > 0) 100.0 else 0.0
    }
    // Only an exceeded ceiling is "over": a passed minimum (protein, fiber,
    // water) keeps its series colour and must never defuse to red here.
    val over = exceedingTarget(ceiling, value, target)
    val frac = if (pct == null) 0f else (max(0.0, min(pct, 100.0)) / 100).toFloat()
    return MacroBits(value, target, pct, over, frac)
}

internal data class WeightMarkerPositions(val current: Float, val target: Float)

internal fun weightMarkerPositions(current: Double, target: Double): WeightMarkerPositions {
    if (abs(current - target) < 0.05) return WeightMarkerPositions(0.5f, 0.5f)
    val lo = min(current, target)
    val hi = max(current, target)
    val pad = (hi - lo) * 0.4
    val smin = lo - pad
    val span = hi - lo + pad * 2
    fun pos(v: Double): Float = (((v - smin) / span) * 100).toFloat().coerceIn(0f, 100f)
    return WeightMarkerPositions(pos(current), pos(target))
}

internal fun weightSlice(days: List<WeightDay>, endDate: String?, range: Int): List<WeightDay> {
    val sorted = days.sortedBy { it.date }
    if (sorted.isEmpty()) return emptyList()
    val end = parseIsoDay(endDate) ?: parseIsoDay(sorted.last().date) ?: return sorted
    val cutoff = end.minusDays((range - 1).toLong()).toString()
    return sorted.filter { it.date >= cutoff }
}
