package app.frank.household

import app.frank.tools.Arg

/** A complete recipe as the editor and create_recipe hand it to the store. */
data class RecipeDraft(
    val title: String,
    val ingredients: List<IngredientInput>,
    val steps: List<String>,
    val servings: Double? = null,
    val timeMinutes: Int? = null,
    val notes: String? = null,
    val images: List<String> = emptyList(),
    val caloriesKcal: Double? = null,
    val proteinG: Double? = null,
    val carbsG: Double? = null,
    val fatG: Double? = null,
    val fiberG: Double? = null,
    val sugarG: Double? = null,
    val sodiumMg: Double? = null,
)

/**
 * A per-field edit used by update_recipe.
 *
 * [title], [ingredients] and [steps] read `null` as "keep the stored value": a blank
 * title is not a new title, and the tool rejects an explicit null for the two lists
 * before it builds the patch (a recipe keeps at least one ingredient, and `[]` is how
 * steps are removed).
 *
 * Every other field keeps its tool-argument state in an [Arg], because an absent key
 * and an explicit JSON null mean different things here: absent keeps the stored value,
 * null clears it. A present value that does not parse as a number also arrives as
 * `Arg.Value(null)` and clears the field; update_recipe has always read a wrong type
 * that way, so it is preserved rather than normalised.
 */
internal data class RecipePatch(
    val title: String? = null,
    val ingredients: List<IngredientInput>? = null,
    val steps: List<String>? = null,
    val servings: Arg<Double?> = Arg.Absent,
    val timeMinutes: Arg<Int?> = Arg.Absent,
    val notes: Arg<String?> = Arg.Absent,
    val caloriesKcal: Arg<Double?> = Arg.Absent,
    val proteinG: Arg<Double?> = Arg.Absent,
    val carbsG: Arg<Double?> = Arg.Absent,
    val fatG: Arg<Double?> = Arg.Absent,
    val fiberG: Arg<Double?> = Arg.Absent,
    val sugarG: Arg<Double?> = Arg.Absent,
    val sodiumMg: Arg<Double?> = Arg.Absent,
)
