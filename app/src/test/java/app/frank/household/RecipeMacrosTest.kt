package app.frank.household

import org.junit.Assert.assertEquals
import org.junit.Test

class RecipeMacrosTest {

    private fun recipe(
        servings: Double?,
        calories: Double? = 600.0,
        fiber: Double? = 12.0,
        sugar: Double? = 8.0,
        sodium: Double? = 400.0,
    ): Recipe = Recipe(
        id = "r1",
        title = "Плов",
        ingredients = listOf(RecipeIngredient(productId = "p1", quantity = 1.0)),
        steps = listOf("Готовить."),
        servings = servings,
        caloriesKcal = calories,
        fiberG = fiber,
        sugarG = sugar,
        sodiumMg = sodium,
        createdAtIso = "2026-09-02T10:00:00Z",
    )

    @Test
    fun `portions scale from the whole-recipe values`() {
        assertEquals(600.0, recipeMacrosFor(recipe(servings = 1.0), 1).calories!!, 0.001)
        assertEquals(300.0, recipeMacrosFor(recipe(servings = 2.0), 1).calories!!, 0.001)
        assertEquals(1200.0, recipeMacrosFor(recipe(servings = 2.0), 4).calories!!, 0.001)
    }

    @Test
    fun `micronutrients scale with the same math as the macros`() {
        val macros = recipeMacrosFor(recipe(servings = 2.0), 3)
        assertEquals(18.0, macros.fiberG!!, 0.001)
        assertEquals(12.0, macros.sugarG!!, 0.001)
        assertEquals(600.0, macros.sodiumMg!!, 0.001)
    }

    @Test
    fun `fractional servings divide honestly instead of rounding up to one`() {
        // Bad restored data: 0.5 must not pass as a full serving, which logged 2x the macros.
        assertEquals(1200.0, recipeMacrosFor(recipe(servings = 0.5), 1).calories!!, 0.001)
        assertEquals(2400.0, recipeMacrosFor(recipe(servings = 0.5), 2).calories!!, 0.001)
    }

    @Test
    fun `missing or non-positive servings fall back to one`() {
        assertEquals(600.0, recipeMacrosFor(recipe(servings = null), 1).calories!!, 0.001)
        assertEquals(600.0, recipeMacrosFor(recipe(servings = 0.0), 1).calories!!, 0.001)
        assertEquals(600.0, recipeMacrosFor(recipe(servings = -2.0), 1).calories!!, 0.001)
    }

    @Test
    fun `a missing recipe has no macros`() {
        assertEquals(RecipeMacros(null, null, null, null, null, null, null), recipeMacrosFor(null, 1))
    }
}
