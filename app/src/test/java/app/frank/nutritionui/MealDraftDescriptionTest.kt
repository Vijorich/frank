package app.frank.nutritionui

import app.frank.nutrition.MealItemInput
import app.frank.nutrition.generatedMealDescription
import org.junit.Assert.assertEquals
import org.junit.Test

class MealDraftDescriptionTest {

    @Test
    fun `distinct food rows keep their order`() {
        val description = generatedMealDescription(
            listOf(MealItemInput("Oats"), MealItemInput("Apple")),
        )

        assertEquals("Oats, Apple", description)
    }

    @Test
    fun `repeated portions fold into one counted entry`() {
        val description = generatedMealDescription(
            listOf(
                MealItemInput("Onigiri · Brand"),
                MealItemInput("Apple"),
                MealItemInput("Onigiri · Brand"),
            ),
        )

        assertEquals("Onigiri · Brand ×2, Apple", description)
    }

    @Test
    fun `no rows generate no description`() {
        assertEquals("", generatedMealDescription(emptyList()))
    }
}
