package app.frank.nutritionui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import app.frank.nutrition.NO_VALUE
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale

/**
 * A whole-number figure in [locale]'s digits, with the `NumberFormat` remembered
 * for the calling composition.
 *
 * Same output as `formatQuantity(value, locale, decimals = 0)`: half-up rounding,
 * no grouping, trailing zeros dropped, [NO_VALUE] for a non-finite value. The
 * allocations differ: the formatter is built once per remembered locale and
 * reused while that composition lives. Remember it **above** a row loop — the
 * diary's meal list, the diary-search results, the import preview — and pass the
 * lambda into the rows; remembered inside a row it is rebuilt once per composed
 * row, which is the cost this helper exists to avoid.
 */
@Composable
internal fun rememberWholeNumberText(locale: Locale): (Double) -> String {
    val format = remember(locale) {
        NumberFormat.getIntegerInstance(locale).apply {
            isGroupingUsed = false
            roundingMode = RoundingMode.HALF_UP
        }
    }
    return remember(format) {
        { value ->
            // Round on the BigDecimal, not in the formatter: that keeps `-0.4`
            // printing "0" (a formatter would write "-0") and matches
            // formatQuantity exactly.
            if (!value.isFinite()) {
                NO_VALUE
            } else {
                format.format(BigDecimal.valueOf(value).setScale(0, RoundingMode.HALF_UP))
            }
        }
    }
}
