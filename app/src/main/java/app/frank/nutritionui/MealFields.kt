package app.frank.nutritionui

import app.frank.R
import app.frank.nutrition.NutritionLimits
import app.frank.nutrition.formatQuantity
import java.util.Locale

/** The meal dialogs' eight nutrient drafts. The ordinal is also the touched
 *  bitmask's bit, so the declaration order must stay stable. */
internal enum class MealMacroField { Calories, Protein, Carbs, Fat, Fiber, Sugar, Caffeine, Sodium }

/** One numeric nutrient field: the label, hard bound, unit, seeded precision and
 *  test tag both meal dialogs render it with, declared once. */
internal data class MealFieldSpec(
    val field: MealMacroField,
    val labelRes: Int,
    val max: Double,
    val unitRes: Int,
    /** Display decimals of the seeded value (whole milligrams for caffeine and
     *  sodium, one decimal for grams and kcal). */
    val decimals: Int,
    val tag: String,
)

/** The headline group in the diary ladder's order: kcal, protein, carbs, fat. */
internal val PRIMARY_MEAL_FIELDS = listOf(
    MealFieldSpec(
        MealMacroField.Calories, R.string.nutrition_calories,
        NutritionLimits.MAX_CALORIES, R.string.unit_kcal, 1, "mealCaloriesField",
    ),
    MealFieldSpec(
        MealMacroField.Protein, R.string.nutrition_protein,
        NutritionLimits.MAX_MACRO_G, R.string.unit_g, 1, "mealProteinField",
    ),
    MealFieldSpec(
        MealMacroField.Carbs, R.string.nutrition_carbs,
        NutritionLimits.MAX_MACRO_G, R.string.unit_g, 1, "mealCarbsField",
    ),
    MealFieldSpec(
        MealMacroField.Fat, R.string.nutrition_fat,
        NutritionLimits.MAX_MACRO_G, R.string.unit_g, 1, "mealFatField",
    ),
)

/** The secondary group in the diary ladder's order: fiber, sugar, sodium, caffeine. */
internal val SECONDARY_MEAL_FIELDS = listOf(
    MealFieldSpec(
        MealMacroField.Fiber, R.string.nutrition_fiber,
        NutritionLimits.MAX_MACRO_G, R.string.unit_g, 1, "mealFiberField",
    ),
    MealFieldSpec(
        MealMacroField.Sugar, R.string.nutrition_sugar,
        NutritionLimits.MAX_MACRO_G, R.string.unit_g, 1, "mealSugarField",
    ),
    MealFieldSpec(
        MealMacroField.Sodium, R.string.nutrition_sodium,
        NutritionLimits.MAX_SODIUM_MG, R.string.unit_mg, 0, "mealSodiumField",
    ),
    MealFieldSpec(
        MealMacroField.Caffeine, R.string.nutrition_caffeine,
        NutritionLimits.MAX_CAFFEINE_MG, R.string.unit_mg, 0, "mealCaffeineField",
    ),
)

/** The spec by field, for walks over [MealMacroField] that are not tied to one
 *  dialog's display order. */
internal val MEAL_FIELD_SPECS: Map<MealMacroField, MealFieldSpec> =
    (PRIMARY_MEAL_FIELDS + SECONDARY_MEAL_FIELDS).associateBy { it.field }

internal val MealMacroField.spec: MealFieldSpec
    get() = MEAL_FIELD_SPECS.getValue(this)

/** The four meal types, in the diary's group order. */
internal val MEAL_TYPES = listOf("breakfast", "lunch", "dinner", "snack")

internal fun mealTypeLabelRes(t: String): Int = when (t) {
    "breakfast" -> R.string.meal_type_breakfast
    "lunch" -> R.string.meal_type_lunch
    "dinner" -> R.string.meal_type_dinner
    else -> R.string.meal_type_snack
}

/** Imported meals can carry any label; the four-way selector must always show a
 *  selection, so an unknown type reads as the snack chip (its label already maps
 *  every unknown to snack). */
internal fun normalizedMealType(type: String?): String =
    type?.takeIf { it in MEAL_TYPES } ?: "snack"

/** The seeded field text, in the spec's own display precision: a field must open
 *  on the figure the diary shows, and read back through the same parser. */
internal fun MealFieldSpec.seed(value: Double?, locale: Locale): String =
    value?.let { formatQuantity(it, locale, decimals) } ?: ""

/** The item editor keeps its own tags (its rows describe one item, not the meal's
 *  totals); every other part of the field comes from the shared spec. */
internal fun MealFieldSpec.itemTag(): String = "meal-item-" + when (field) {
    MealMacroField.Calories -> "kcal"
    MealMacroField.Protein -> "protein"
    MealMacroField.Carbs -> "carbs"
    MealMacroField.Fat -> "fat"
    MealMacroField.Fiber -> "fiber"
    MealMacroField.Sugar -> "sugar"
    MealMacroField.Caffeine -> "caffeine"
    MealMacroField.Sodium -> "sodium"
}
