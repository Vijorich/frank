package app.frank.ui

import app.frank.nutrition.MAX_PLAUSIBLE_WEIGHT_G
import app.frank.nutrition.MIN_PLAUSIBLE_WEIGHT_G
import app.frank.nutrition.gramsToDisplay
import app.frank.nutrition.nf
import app.frank.nutrition.parseLocalizedNumber
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.round

fun snapToStep(value: Double, step: Double, minValue: Double, maxValue: Double): Double {
    require(step.isFinite() && step > 0) { "step must be positive and finite: ${nf(step)}" }
    val snapped = round(value / step) * step
    return snapped.coerceIn(minValue, maxValue)
}

internal fun parseSnappedRulerValue(
    text: String,
    step: Double,
    minValue: Double,
    maxValue: Double,
): Double? {
    val value = parseLocalizedNumber(text) ?: return null
    if (value < minValue || value > maxValue) return null
    return snapToStep(value, step, minValue, maxValue)
}

/**
 * The ruler readout. Rounds exactly like the text formatters ([formatQuantity]'s
 * BigDecimal HALF_UP) rather than `kotlin.math.round`, which rounds negative
 * halves toward zero: the number under the grip and the same value printed
 * beside it must agree. A value that rounds to zero prints `0`, never `-0`.
 */
fun formatRulerValue(value: Double, step: Double, locale: Locale, pad: Boolean = false): String {
    val places = decimalPlaces(step)
    val rounded = BigDecimal.valueOf(value).setScale(places, RoundingMode.HALF_UP)
    // BigDecimal keeps the sign of a negative that rounds to zero ("-0.0"), and a
    // DecimalFormat would print it: normalize the zero before formatting.
    val display = if (rounded.signum() == 0) BigDecimal.ZERO.setScale(places) else rounded
    return rulerFormat(locale, places, pad).format(display)
}

/** `DecimalFormat`s are not thread-safe, so the cache is per thread; the key set
 *  (locale × fraction digits × pad) is tiny and bounded. */
private val rulerFormats = ThreadLocal.withInitial { HashMap<RulerFormatKey, DecimalFormat>() }

private data class RulerFormatKey(val locale: Locale, val places: Int, val pad: Boolean)

/** The ruler's readout formats three values per drag frame, so the formatter is
 *  reused instead of allocated per call. */
private fun rulerFormat(locale: Locale, places: Int, pad: Boolean): DecimalFormat =
    rulerFormats.get()!!.getOrPut(RulerFormatKey(locale, places, pad)) {
        val df = NumberFormat.getInstance(locale) as DecimalFormat
        df.isGroupingUsed = false
        df.roundingMode = RoundingMode.HALF_UP
        df.maximumFractionDigits = places
        df.minimumFractionDigits = if (pad) places else 0
        df
    }

private fun decimalPlaces(step: Double): Int {
    var scaled = step
    var places = 0
    while (places < 8 && abs(scaled - round(scaled)) > 1e-9) {
        scaled *= 10
        places++
    }
    return places
}

internal fun snappedWeightDisplay(grams: Double, unit: String, precision: Double): Double =
    snapToStep(
        gramsToDisplay(grams, unit),
        precision,
        gramsToDisplay(MIN_PLAUSIBLE_WEIGHT_G, unit),
        gramsToDisplay(MAX_PLAUSIBLE_WEIGHT_G, unit),
    )
