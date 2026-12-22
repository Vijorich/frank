package app.frank.household

import kotlin.math.abs

/** Small unit-compatibility layer for shopping/meal-plan quantities.
 *
 * Mass (`g`/`kg`) and volume (`ml`/`l`) convert within their dimension; every
 * other unit (counts, cups, pieces, custom words) matches only its own normalized
 * spelling. Raw conversion treats a missing/blank unit as its own dimension; the
 * shopping/plan callers resolve a missing unit to the product's `defaultUnit`
 * before calling in, so both read coverage and write merging use that same rule.
 */
internal object Units {
    private data class Spec(val dimension: String, val factor: Double, val base: String)

    private val aliases: Map<String, Spec> = mapOf(
        "g" to Spec("mass", 1.0, "g"),
        "gram" to Spec("mass", 1.0, "g"),
        "grams" to Spec("mass", 1.0, "g"),
        "г" to Spec("mass", 1.0, "g"),
        "гр" to Spec("mass", 1.0, "g"),
        "kg" to Spec("mass", 1000.0, "g"),
        "kilogram" to Spec("mass", 1000.0, "g"),
        "kilograms" to Spec("mass", 1000.0, "g"),
        "кг" to Spec("mass", 1000.0, "g"),
        "ml" to Spec("volume", 1.0, "ml"),
        "milliliter" to Spec("volume", 1.0, "ml"),
        "milliliters" to Spec("volume", 1.0, "ml"),
        "millilitre" to Spec("volume", 1.0, "ml"),
        "millilitres" to Spec("volume", 1.0, "ml"),
        "мл" to Spec("volume", 1.0, "ml"),
        "l" to Spec("volume", 1000.0, "ml"),
        "liter" to Spec("volume", 1000.0, "ml"),
        "liters" to Spec("volume", 1000.0, "ml"),
        "litre" to Spec("volume", 1000.0, "ml"),
        "litres" to Spec("volume", 1000.0, "ml"),
        "л" to Spec("volume", 1000.0, "ml"),
    )

    fun key(unit: String?): String =
        unit?.trim()?.lowercase()?.ifEmpty { null } ?: ""

    fun canonical(unit: String?): String {
        val raw = key(unit)
        if (raw.isEmpty()) return ""
        return aliases[raw]?.base ?: raw
    }

    private fun spec(unit: String?): Spec {
        val raw = key(unit)
        if (raw.isEmpty()) return Spec("", 1.0, "")
        return aliases[raw] ?: Spec("other", 1.0, raw)
    }

    /** Converts [quantity] from [fromUnit] into [toUnit], or null when the units are
     *  not compatible. */
    fun convert(quantity: Double, fromUnit: String?, toUnit: String?): Double? {
        val from = spec(fromUnit)
        val to = spec(toUnit)
        if (from.dimension != to.dimension) return null
        if (from.dimension == "other" && from.base != to.base) return null
        return quantity * from.factor / to.factor
    }

    fun compatible(a: String?, b: String?): Boolean = convert(1.0, a, b) != null

    fun sameQuantity(a: Double, b: Double): Boolean = abs(a - b) <= 1e-9
}
