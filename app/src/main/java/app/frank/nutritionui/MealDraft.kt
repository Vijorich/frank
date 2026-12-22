package app.frank.nutritionui

import app.frank.nutrition.Meal
import app.frank.nutrition.MealItemInput
import app.frank.nutrition.MealVariation
import app.frank.nutrition.NutritionLimits
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.formatQuantity
import app.frank.nutrition.parseLocalToIso
import app.frank.nutrition.parseLocalizedNumber
import java.time.ZoneId
import java.util.Locale
import kotlin.math.round

/** Reads one numeric field's text: localized digits and separator, blank is
 *  null, and a negative number is not a nutrient. */
internal fun parseMealNumber(text: String): Double? =
    parseLocalizedNumber(text)?.takeIf { it >= 0 }

/** A field is in error when it holds text that is not a non-negative number or
 *  one past [max]: exactly the Save/Add gate's condition, so the field shows the
 *  same reason the button is disabled. */
internal fun mealFieldInvalid(text: String, max: Double): Boolean {
    if (text.isBlank()) return false
    val value = parseMealNumber(text) ?: return true
    return value > max
}

/** The value [field] carries on a logged meal, or null when it recorded none. */
internal fun Meal.nutrientValue(field: MealMacroField): Double? = when (field) {
    MealMacroField.Calories -> calories
    MealMacroField.Protein -> proteinG
    MealMacroField.Carbs -> carbsG
    MealMacroField.Fat -> fatG
    MealMacroField.Fiber -> fiberG
    MealMacroField.Sugar -> sugarG
    MealMacroField.Caffeine -> caffeineMg
    MealMacroField.Sodium -> sodiumMg
}

/** The opened snapshot a draft is compared against: the text each field was
 *  seeded with, not the parsed values, so only a real edit reads as dirty. */
internal fun openedMealDraft(
    existing: Meal?,
    mealType: String,
    time: String,
    date: String,
    locale: Locale,
): MealDraft = MealDraft(
    description = existing?.description ?: "",
    mealType = mealType,
    time = time,
    date = date,
    notes = existing?.notes ?: "",
    nutrients = MealMacroField.entries.associateWith { field ->
        field.spec.seed(existing?.nutrientValue(field), locale)
    },
)

/** The value one draft item contributes to [field], or null when it has none. */
internal fun MealItemInput.nutrientValue(field: MealMacroField): Double? = when (field) {
    MealMacroField.Calories -> calories
    MealMacroField.Protein -> proteinG
    MealMacroField.Carbs -> carbsG
    MealMacroField.Fat -> fatG
    MealMacroField.Fiber -> fiberG
    MealMacroField.Sugar -> sugarG
    MealMacroField.Caffeine -> caffeineMg
    MealMacroField.Sodium -> sodiumMg
}

/** The item-sum refill text per field: the spec's precision, empty when no row
 *  carries that nutrient, so an untouched field is cleared exactly as before. */
internal fun List<MealItemInput>.fieldSums(locale: Locale): Map<MealMacroField, String> =
    MealMacroField.entries.associateWith { field ->
        val values = mapNotNull { it.nutrientValue(field) }
        if (values.isEmpty()) "" else formatQuantity(values.sum(), locale, field.spec.decimals)
    }

/** The recall refill text for [field]. Calories keep the variation's own scalar
 *  text (as the recall always wrote it); the rest follow the spec precision. */
internal fun MealVariation.fieldText(field: MealMacroField, locale: Locale): String = when (field) {
    MealMacroField.Calories -> calories?.toString() ?: ""
    MealMacroField.Protein -> field.spec.seed(proteinG, locale)
    MealMacroField.Carbs -> field.spec.seed(carbsG, locale)
    MealMacroField.Fat -> field.spec.seed(fatG, locale)
    MealMacroField.Fiber -> field.spec.seed(fiberG, locale)
    MealMacroField.Sugar -> field.spec.seed(sugarG, locale)
    MealMacroField.Caffeine -> field.spec.seed(caffeineMg, locale)
    MealMacroField.Sodium -> field.spec.seed(sodiumMg, locale)
}

/** The typed text of one meal draft: the whole save input, kept apart from the
 *  TextFieldStates that carry the saveable text. */
internal data class MealDraft(
    val description: String,
    val mealType: String,
    val time: String,
    val date: String,
    val notes: String,
    val nutrients: Map<MealMacroField, String>,
    val itemsChanged: Boolean = false,
) {
    fun hasChanges(against: MealDraft): Boolean =
        itemsChanged ||
            description != against.description ||
            mealType != against.mealType ||
            time != against.time ||
            date != against.date ||
            notes != against.notes ||
            MealMacroField.entries.any { field ->
                nutrients[field].orEmpty() != against.nutrients[field].orEmpty()
            }

    /** The repository write model for this draft. Save is gated on a non-blank
     *  description at the bar, so the trimmed value is always real text. */
    fun toMealFields(
        existing: Meal?,
        itemDrafts: List<MealItemInput>,
    ): NutritionRepository.MealFields = NutritionRepository.MealFields(
        description = description.trim(),
        mealType = normalizedMealType(mealType),
        calories = parseMealNumber(nutrients[MealMacroField.Calories].orEmpty())
            ?.let { round(it) },
        proteinG = parseMealNumber(nutrients[MealMacroField.Protein].orEmpty()),
        carbsG = parseMealNumber(nutrients[MealMacroField.Carbs].orEmpty()),
        fatG = parseMealNumber(nutrients[MealMacroField.Fat].orEmpty()),
        fiberG = parseMealNumber(nutrients[MealMacroField.Fiber].orEmpty()),
        sugarG = parseMealNumber(nutrients[MealMacroField.Sugar].orEmpty()),
        caffeineMg = parseMealNumber(nutrients[MealMacroField.Caffeine].orEmpty()),
        sodiumMg = parseMealNumber(nutrients[MealMacroField.Sodium].orEmpty())
            ?.let { round(it) },
        // These have no manual field yet: keep what the product row stored
        // (an items edit recomputes them from the items below).
        saturatedFatG = existing?.saturatedFatG,
        addedSugarG = existing?.addedSugarG,
        notes = notes.trim().ifBlank { null }?.take(NutritionLimits.MAX_NOTES_CHARS),
        items = if (existing == null && itemsChanged) itemDrafts else emptyList(),
    )

    /** The instant the meal lands on: the draft's own day, clock and zone. */
    fun loggedAtIso(zone: ZoneId): String = parseLocalToIso(date, time, zone)
}
