package app.frank.nutritionui

import androidx.compose.runtime.Immutable
import app.frank.nutrition.FoodResult

/**
 * Everything the portion dialog needs to preview one product: the label's own
 * nutrient figures plus the grams they are expressed per, and the package
 * geometry that gives one-tap portions. Built once from [FoodResult] so the
 * dialog reads a single immutable value instead of a ten-parameter signature.
 *
 * [isComplete] is about the four numbers the macro preview is built from, not
 * about the record's overall quality: a product with kcal and all three macros
 * is complete even when fiber or sodium is missing.
 */
@Immutable
data class PortionFacts(
    val name: String,
    val brand: String? = null,
    val kcal: Double?,
    val proteinG: Double?,
    val carbsG: Double?,
    val fatG: Double?,
    val fiberG: Double? = null,
    val sugarG: Double? = null,
    val sodiumMg: Double? = null,
    val caffeineMg: Double? = null,
    val saturatedFatG: Double? = null,
    val addedSugarG: Double? = null,
    /** Field-name -> label modifier, shared by every row so `<`/`≈` survives. */
    val modifiers: Map<String, String> = emptyMap(),
    val imageUrl: String? = null,
    val basisGrams: Double = 100.0,
    val servingGrams: Double? = null,
    val packageGrams: Double? = null,
) {
    val isComplete: Boolean
        get() = kcal != null && proteinG != null && carbsG != null && fatG != null

    companion object {
        fun from(food: FoodResult): PortionFacts = PortionFacts(
            name = food.name,
            brand = food.brand,
            kcal = food.calories,
            proteinG = food.proteinG,
            carbsG = food.carbsG,
            fatG = food.fatG,
            fiberG = food.fiberG,
            sugarG = food.sugarG,
            sodiumMg = food.sodiumMg,
            caffeineMg = food.caffeineMg,
            saturatedFatG = food.saturatedFatG,
            addedSugarG = food.addedSugarG,
            modifiers = food.modifiers,
            imageUrl = food.imageFrontSmallUrl,
            basisGrams = food.basisGrams,
            servingGrams = food.servingGrams,
            packageGrams = food.packageGrams,
        )
    }
}
