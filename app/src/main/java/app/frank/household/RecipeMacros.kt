package app.frank.household


internal data class RecipeMacros(
    val calories: Double?,
    val proteinG: Double?,
    val carbsG: Double?,
    val fatG: Double?,
    val fiberG: Double?,
    val sugarG: Double?,
    val sodiumMg: Double?,
)

internal fun recipeMacrosFor(recipe: Recipe?, portions: Int): RecipeMacros {
    if (recipe == null) return RecipeMacros(null, null, null, null, null, null, null)
    // The stored nutrition is for the whole recipe: divide by its servings before
    // scaling to the logged portions. Values <= 0 (bad restored data) mean "one
    // serving" so the division stays honest and finite.
    val perServing = recipe.servings?.takeIf { it > 0.0 } ?: 1.0
    fun scale(value: Double?): Double? = value?.let { it / perServing * portions }
    return RecipeMacros(
        calories = scale(recipe.caloriesKcal),
        proteinG = scale(recipe.proteinG),
        carbsG = scale(recipe.carbsG),
        fatG = scale(recipe.fatG),
        fiberG = scale(recipe.fiberG),
        sugarG = scale(recipe.sugarG),
        sodiumMg = scale(recipe.sodiumMg),
    )
}
