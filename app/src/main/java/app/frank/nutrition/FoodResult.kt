package app.frank.nutrition

import kotlinx.serialization.Serializable

/**
 * A packaged product resolved from Open Food Facts, flattened to what the app
 * needs for a meal row plus the metadata the coach and the UI can show.
 *
 * Nutrient values are kept EXACTLY as Open Food Facts serves them (no rounding
 * at ingest): a per-100 g product is expressed per 100 g, a per-serving product
 * per [basisGrams]. Rounding happens only for display, so scaling a 5 g portion
 * does not inherit a 0.1 g error.
 *
 * New optional fields all have defaults. The disk cache stores the raw OFF
 * product, not this mapped record, so adding a field re-maps existing rows on
 * the next read instead of invalidating the cache.
 */
@Serializable
data class FoodResult(
    val name: String,
    val brand: String?,
    val serving: String?,
    val calories: Double?,
    val proteinG: Double?,
    val carbsG: Double?,
    val fatG: Double?,
    val fiberG: Double?,
    val sugarG: Double?,
    val sodiumMg: Double? = null,
    /** Grams the nutrient fields are expressed per: 100 for per-100 g values,
     *  or the serving weight for per-serving values (Open Food Facts serves
     *  either, and the portion dialog must scale by this, not by a fixed 100). */
    val basisGrams: Double = 100.0,
    val barcode: String,
    /** How the row was acquired: "barcode" for a scan/lookup, "search" for a
     *  Search-a-licious hit. Carried on the result because one shared portion +
     *  scaling path serves both flows, so the caller cannot tag it itself. */
    val source: String = "barcode",

    /** Extra label nutrients. They fit the meal schema (caffeine) or are shown
     *  in the portion dialog / LLM summary without being stored per meal. */
    val caffeineMg: Double? = null,
    val saturatedFatG: Double? = null,
    val saltG: Double? = null,
    val addedSugarG: Double? = null,

    /** Package and serving geometry, for "1 serving"/"1 package" presets. */
    val quantityLabel: String? = null,
    val packageGrams: Double? = null,
    val servingGrams: Double? = null,

    /** OFF's computed labels. Display/context only, never a medical verdict. */
    val nutriscoreGrade: String? = null,
    val novaGroup: Int? = null,
    val nutrientLevels: Map<String, String> = emptyMap(),

    /** Composition. OFF is community data: allergens are a hint, not a guarantee. */
    val allergens: List<String> = emptyList(),
    val traces: List<String> = emptyList(),
    val additives: List<String> = emptyList(),
    val ingredientsText: String? = null,

    /** Data quality signals used for ranking and for an honest "may be incomplete". */
    val completeness: Double? = null,
    val dataQualityTags: List<String> = emptyList(),
    val lastModifiedT: Long? = null,
    val uniqueScansN: Int? = null,
    val imageFrontUrl: String? = null,
    val imageFrontSmallUrl: String? = null,
    val imageNutritionUrl: String? = null,
    val obsolete: Boolean = false,

    /** Open Food Facts label modifiers keyed by [FoodAmount] field name: `"<"` for
     *  "less than", `"~"` for "about". A modifier is not a precision hint; a `<0.1 g`
     *  sodium figure must not read as exactly 0.1 g in the UI or the LLM summary. */
    val modifiers: Map<String, String> = emptyMap(),
)

/** Field names used as keys in [FoodResult.modifiers]. */
object FoodAmount {
    const val CALORIES = "calories"
    const val PROTEIN = "proteinG"
    const val CARBS = "carbsG"
    const val FAT = "fatG"
    const val FIBER = "fiberG"
    const val SUGAR = "sugarG"
    const val ADDED_SUGAR = "addedSugarG"
    const val SATURATED_FAT = "saturatedFatG"
    const val SALT = "saltG"
    const val SODIUM = "sodiumMg"
    const val CAFFEINE = "caffeineMg"
}

/** The label modifier for one field, or null when OFF published an exact value. */
fun FoodResult.modifierOf(field: String): String? = modifiers[field]

/** `"<"` / `"≈"` / `">"`, or an empty string for an exact value. */
fun modifierPrefix(modifier: String?): String = when (modifier) {
    "<" -> "<"
    "~" -> "≈"
    ">" -> ">"
    else -> ""
}
