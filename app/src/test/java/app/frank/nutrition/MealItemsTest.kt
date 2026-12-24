package app.frank.nutrition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MealItemsTest {

    private fun repo(): NutritionRepository =
        TestRepos.nutrition()

    private fun fields(vararg items: MealItemInput) = NutritionRepository.MealFields(
        description = "",
        mealType = "lunch",
        calories = null,
        proteinG = null,
        carbsG = null,
        fatG = null,
        fiberG = null,
        sugarG = null,
        caffeineMg = null,
        items = items.toList(),
    )

    @Test
    fun `items set the meal totals and generate the description`() {
        val repo = repo()
        val logged = repo.logMeal(
            fields(
                MealItemInput("Chicken", grams = 150.0, calories = 247.5, proteinG = 46.5, fatG = 5.4),
                MealItemInput("Rice", grams = 200.0, calories = 260.0, proteinG = 5.4, carbsG = 56.0),
            ),
            "2026-08-20T12:00:00Z",
            "",
        )
        val meal = logged.meal
        assertEquals("Chicken, Rice", meal.description)
        assertEquals(507.5, meal.calories!!, 0.001)
        assertEquals(51.9, meal.proteinG!!, 0.001)
        assertEquals(56.0, meal.carbsG!!, 0.001)
        assertEquals(5.4, meal.fatG!!, 0.001)
        assertNull(meal.fiberG)

        val items = repo.mealItemsFor(meal.id)
        assertEquals(listOf("Chicken", "Rice"), items.map { it.name })
        assertEquals(listOf(0, 1), items.map { it.sortIndex })
        assertEquals(2, items.size)
    }

    @Test
    fun `blank description folds repeated item names`() {
        val repo = repo()
        val meal = repo.logMeal(
            fields(
                MealItemInput("Onigiri", grams = 100.0, calories = 120.0),
                MealItemInput("Onigiri", grams = 100.0, calories = 120.0),
            ),
            "2026-08-20T12:00:00Z",
            "",
        ).meal

        assertEquals("Onigiri ×2", meal.description)
        assertEquals(240.0, meal.calories!!, 0.001)
    }

    @Test
    fun `fifty items keep every row and round the summed totals once`() {
        val repo = repo()
        val items = (0 until 50).map {
            MealItemInput(
                name = "Item $it",
                grams = 10.05,
                calories = 199.99,
                proteinG = 1.11,
                sodiumMg = 12.34,
            )
        }
        val meal = repo.logMeal(fields(*items.toTypedArray()), "2026-08-20T12:00:00Z", "").meal

        assertEquals(50, repo.mealItemsFor(meal.id).size)
        assertEquals(9_999.5, meal.calories!!, 0.001)
        assertEquals(55.5, meal.proteinG!!, 0.001)
        assertEquals(617.0, meal.sodiumMg!!, 0.001)

        repo.clearMeals()
        assertTrue(repo.mealItems.value.isEmpty())
    }

    @Test
    fun `replace recomputes totals and delete plus restore keeps the items`() {
        val repo = repo()
        val meal = repo.logMeal(fields(MealItemInput("Toast", calories = 120.0)), "2026-08-20T08:00:00Z", "").meal
        val replaced = repo.replaceMealItems(
            meal.id,
            listOf(
                MealItemInput("Toast", calories = 120.0),
                MealItemInput("Butter", grams = 10.0, calories = 72.0, fatG = 8.1),
            ),
        )!!
        assertEquals(192.0, replaced.calories!!, 0.001)
        assertEquals(2, repo.mealItemsFor(meal.id).size)

        val kept = repo.mealItemsFor(meal.id)
        assertTrue(repo.deleteMeal(meal.id))
        assertTrue(repo.mealItemsFor(meal.id).isEmpty())
        assertTrue(repo.restoreMeal(meal, kept))
        assertEquals(2, repo.mealItemsFor(meal.id).size)
    }

    @Test
    fun `saturated fat and added sugar persist on the item and its meal total`() {
        val repo = repo()
        val meal = repo.logMeal(
            fields(
                MealItemInput(
                    "Chocolate",
                    grams = 100.0,
                    calories = 540.0,
                    saturatedFatG = 10.6,
                    addedSugarG = 56.3,
                ),
            ),
            "2026-08-20T12:00:00Z",
            "",
        ).meal

        assertEquals(10.6, meal.saturatedFatG!!, 0.001)
        assertEquals(56.3, meal.addedSugarG!!, 0.001)
        val item = repo.mealItemsFor(meal.id).single()
        assertEquals(10.6, item.saturatedFatG!!, 0.001)
        assertEquals(56.3, item.addedSugarG!!, 0.001)
    }

    @Test
    fun `items are part of the idempotency key`() {
        val repo = repo()
        val first = repo.logMeal(
            fields(MealItemInput("Apple", grams = 100.0, calories = 52.0)),
            "2026-08-20T10:00:00Z",
            "",
        )
        val second = repo.logMeal(
            fields(MealItemInput("Pear", grams = 100.0, calories = 57.0)),
            "2026-08-20T10:00:00Z",
            "",
        )
        assertTrue(!first.deduplicated && !second.deduplicated)
        assertEquals(2, repo.meals.value.size)
    }
}
