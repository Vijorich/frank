package app.frank.planning

import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.household.HouseholdRepository
import app.frank.household.IngredientInput
import app.frank.household.MealSlot
import app.frank.household.MenuPlanSlotStatus
import app.frank.household.PlanMealLogRequest
import app.frank.household.RecipeDraft
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.TestRepos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
class PlanMealServiceTest {

    private fun repos(): Pair<HouseholdRepository, NutritionRepository> {
        val dir = File.createTempFile("planmeal", "test").apply { delete(); mkdirs() }
        return HouseholdRepository(
            TestStores.household(TestDb.forDir(dir)),
            zone = { ZoneId.of("UTC") },
        ) to TestRepos.nutrition()
    }

    private fun HouseholdRepository.addRecipe(servings: Double = 2.0): String =
        createRecipe(
            RecipeDraft(
                title = "Плов",
                ingredients = listOf(IngredientInput("Рис", 200.0, "g")),
                steps = listOf("Готовить."),
                servings = servings,
                caloriesKcal = 600.0,
                proteinG = 20.0,
                carbsG = 80.0,
                fatG = 10.0,
                fiberG = 4.0,
                sugarG = 6.0,
                sodiumMg = 400.0,
            ),
            atIso = "2026-09-02T10:00:00Z",
        ).recipe.id

    @Test
    fun `recipe log scales all macros by portions and links the completed entry`() {
        val (household, nutrition) = repos()
        val recipeId = household.addRecipe()
        val entry = household.setPlanSlot(
            "2026-09-03",
            MealSlot.LUNCH,
            recipeId = recipeId,
            quantity = 1.0,
        ).slot
        val service = PlanMealService(household, nutrition)
        val result = service.logSlot(
            PlanMealLogRequest(
                slotId = entry.id,
                description = "Плов",
                portions = 2,
                note = "2 portions from the menu plan",
                atIso = "2026-09-03T12:00:00Z",
            )
        )

        assertTrue(result.mealCreated)
        assertFalse(result.deduplicated)
        assertEquals(MenuPlanSlotStatus.COMPLETED, result.completed.status)
        assertEquals(result.mealId, result.completed.loggedMealId)
        assertEquals("2026-09-03T12:00:00Z", result.completed.completedAtIso)
        val meal = nutrition.meals.value.single()
        assertEquals("Плов", meal.description)
        assertEquals("2 portions from the menu plan", meal.notes)
        // Whole-dish values above are for 2 servings; eating 2 servings = the whole dish.
        assertEquals(600.0, meal.calories!!, 1e-9)
        assertEquals(20.0, meal.proteinG!!, 1e-9)
        assertEquals(80.0, meal.carbsG!!, 1e-9)
        assertEquals(10.0, meal.fatG!!, 1e-9)
        assertEquals(4.0, meal.fiberG!!, 1e-9)
        assertEquals(6.0, meal.sugarG!!, 1e-9)
        assertEquals(400.0, meal.sodiumMg!!, 1e-9)
        assertEquals("menuplan:${entry.id}:0", meal.sourceId)
        assertEquals("menuplan:${entry.id}:0", meal.idempotencyKey)
    }

    @Test
    fun `product log stores supplied nutrition and no guessed macros`() {
        val (household, nutrition) = repos()
        val entry = household.setPlanSlot(
            "2026-09-03",
            MealSlot.SNACK,
            productName = "Яблоко",
            quantity = 1.0,
        ).slot
        val service = PlanMealService(household, nutrition)
        service.logSlot(
            PlanMealLogRequest(
                slotId = entry.id,
                description = "Яблоко",
                portions = 1,
                atIso = "2026-09-03T15:00:00Z",
            )
        )
        val meal = nutrition.meals.value.single()
        assertEquals("Яблоко", meal.description)
        assertNull(meal.calories)
        assertNull(meal.proteinG)
        assertEquals(MenuPlanSlotStatus.COMPLETED, household.planEntryById(entry.id)!!.status)
    }

    @Test
    fun `a retry of the same entry attempt dedupes and completes without offering a new meal`() {
        val (household, nutrition) = repos()
        val recipeId = household.addRecipe()
        val entry = household.setPlanSlot(
            "2026-09-03",
            MealSlot.DINNER,
            recipeId = recipeId,
        ).slot
        val service = PlanMealService(household, nutrition)
        val sourceId = service.sourceIdFor(entry)
        // Simulate a diary write that succeeded before the plan completion did.
        val existing = nutrition.logMeal(
            NutritionRepository.MealFields(
                description = "Плов",
                mealType = "dinner",
                calories = 300.0,
                proteinG = null,
                carbsG = null,
                fatG = null,
                fiberG = null,
                sugarG = null,
                caffeineMg = null,
            ),
            "2026-09-03T18:00:00Z",
            idempotencyKey = sourceId,
            sourceId = sourceId,
        )
        assertEquals(1, nutrition.meals.value.size)

        val result = service.logSlot(
            PlanMealLogRequest(
                slotId = entry.id,
                description = "Плов",
                atIso = "2026-09-03T18:00:01Z",
            )
        )
        assertFalse(result.mealCreated)
        assertTrue(result.deduplicated)
        assertEquals(existing.meal.id, result.mealId)
        assertEquals(1, nutrition.meals.value.size)
        assertEquals(existing.meal.id, household.planEntryById(entry.id)!!.loggedMealId)
        assertEquals(MenuPlanSlotStatus.COMPLETED, household.planEntryById(entry.id)!!.status)
    }

    @Test
    fun `replanning content after completion advances source id instead of reusing the old meal`() {
        val (household, nutrition) = repos()
        val firstRecipe = household.addRecipe()
        val secondRecipe = household.createRecipe(
            RecipeDraft(
                title = "Суп",
                ingredients = listOf(IngredientInput("Вода", 500.0, "ml")),
                steps = listOf("Варить."),
                caloriesKcal = 120.0,
            ),
        ).recipe.id
        val entry = household.setPlanSlot(
            "2026-09-03",
            MealSlot.LUNCH,
            recipeId = firstRecipe,
        ).slot
        val service = PlanMealService(household, nutrition)
        service.logSlot(
            PlanMealLogRequest(
                slotId = entry.id,
                description = "Плов",
                atIso = "2026-09-03T12:00:00Z",
            )
        )
        household.setPlanSlot(
            "2026-09-03",
            MealSlot.LUNCH,
            recipeId = secondRecipe,
        )
        val replanned = household.planEntryById(entry.id)!!
        assertEquals(1, replanned.logSequence)
        assertEquals(MenuPlanSlotStatus.PLANNED, replanned.status)
        service.logSlot(
            PlanMealLogRequest(
                slotId = entry.id,
                description = "Суп",
                atIso = "2026-09-03T13:00:00Z",
            )
        )
        assertEquals(2, nutrition.meals.value.size)
        assertEquals(
            setOf("menuplan:${entry.id}:0", "menuplan:${entry.id}:1"),
            nutrition.meals.value.map { it.sourceId }.toSet(),
        )
        assertEquals("Суп", nutrition.meals.value.last().description)
    }
}
