package app.frank.nutritionui

import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.household.HouseholdRepository
import app.frank.household.IngredientInput
import app.frank.household.MealSlot
import app.frank.household.MenuPlanSlot
import app.frank.household.MenuPlanSlotStatus
import app.frank.household.RecipeDraft
import app.frank.nutrition.Meal
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.todayInTz
import app.frank.nutrition.TestRepos
import app.frank.household.PlanMealLogRequest
import app.frank.planning.PlanMealService
import app.frank.ui.FrankTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.nio.file.Files
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PlanGhostSectionTest {

    @get:Rule
    val rule = createComposeRule()

    private fun householdRepo(): HouseholdRepository {
        val dir = Files.createTempDirectory("menuplan-ghost").toFile()
        return HouseholdRepository(
            TestStores.household(TestDb.forDir(dir)),
            zone = { ZoneId.of("UTC") })
    }

    private fun nutritionRepo(): NutritionRepository {
        return TestRepos.nutrition()
    }

    private fun seedOmelet(repo: HouseholdRepository): String =
        repo.createRecipe(
            RecipeDraft(
                title = "Омлет",
                ingredients = listOf(IngredientInput("Яйца", 3.0)),
                steps = listOf("Жарить."),
            ),
            atIso = "2026-09-02T10:00:00Z",
        ).recipe.id

    private fun setGhosts(
        householdRepo: HouseholdRepository,
        nutritionRepo: NutritionRepository,
        date: String = "2026-09-03",
        today: String = "2026-09-03",
        onGhostLogged: (Meal, MenuPlanSlot) -> Unit = { _, _ -> },
    ) {
        val service = PlanMealService(householdRepo, nutritionRepo)
        rule.setContent {
            FrankTheme {
                val plan by householdRepo.menuPlan.collectAsStateWithLifecycle()
                val recipes by householdRepo.recipes.collectAsStateWithLifecycle()
                val products by householdRepo.products.collectAsStateWithLifecycle()
                PlanGhostSection(
                    date = date,
                    today = today,
                    plan = plan,
                    recipes = recipes,
                    products = products,
                    onLogRequested = { slot, description, portions, note ->
                        val result = service.logSlot(
                            PlanMealLogRequest(
                                slotId = slot.id,
                                description = description,
                                portions = portions,
                                note = note,
                                atIso = "2026-09-03T12:00:00Z",
                            )
                        )
                        if (result.mealCreated) {
                            val meal = nutritionRepo.meals.value.single { it.id == result.mealId }
                            onGhostLogged(meal, result.before)
                        }
                    },
                )
            }
        }
        rule.waitForIdle()
    }

    @Test
    fun `today's planned meals render as ghosts`() {
        val household = householdRepo()
        val recipeId = seedOmelet(household)
        household.setPlanSlot("2026-09-03", MealSlot.BREAKFAST, recipeId = recipeId)
        household.setPlanSlot("2026-09-03", MealSlot.SNACK, productName = "Йогурт")
        setGhosts(household, nutritionRepo())

        rule.onNodeWithTag("planGhostSection").assertExists()
        rule.onNodeWithTag("ghost-row-breakfast").assertExists()
        rule.onNodeWithTag("ghost-row-snack").assertExists()
        rule.onNodeWithText("Омлет").assertExists()
        rule.onNodeWithText("Йогурт").assertExists()
    }

    @Test
    fun `other days never render ghosts`() {
        val household = householdRepo()
        val recipeId = seedOmelet(household)
        household.setPlanSlot("2026-09-04", MealSlot.BREAKFAST, recipeId = recipeId)
        setGhosts(household, nutritionRepo(), date = "2026-09-04", today = "2026-09-03")

        rule.onNodeWithTag("planGhostSection").assertDoesNotExist()
        rule.onNodeWithText("Омлет").assertDoesNotExist()
    }

    @Test
    fun `completed and dangling slots render no ghost`() {
        val household = householdRepo()
        val recipeId = seedOmelet(household)
        val planned = household.setPlanSlot("2026-09-03", MealSlot.BREAKFAST, recipeId = recipeId)
        household.completePlanSlotById(planned.slot.id)
        val soupId = household.createRecipe(
            RecipeDraft(
                title = "Суп",
                ingredients = listOf(IngredientInput("Вода", 1.0, "l")),
                steps = listOf("Сварить."),
            ),
        ).recipe.id
        household.setPlanSlot("2026-09-03", MealSlot.LUNCH, recipeId = soupId)
        household.deleteRecipe(soupId)
        setGhosts(household, nutritionRepo())

        rule.onNodeWithTag("ghost-row-breakfast").assertDoesNotExist()
        rule.onNodeWithTag("ghost-row-lunch").assertDoesNotExist()
        rule.onNodeWithTag("planGhostSection").assertDoesNotExist()
    }

    @Test
    fun `one tap logs a normal diary meal, links the slot and closes it`() {
        val household = householdRepo()
        val nutrition = nutritionRepo()
        val recipeId = seedOmelet(household)
        household.setPlanSlot("2026-09-03", MealSlot.BREAKFAST, recipeId = recipeId)
        var loggedMeal: Meal? = null
        var loggedSlot: MenuPlanSlot? = null
        setGhosts(household, nutrition, onGhostLogged = { m, s -> loggedMeal = m; loggedSlot = s })

        rule.onNodeWithTag("ghost-add-breakfast").performClick()

        rule.waitUntil(timeoutMillis = 5_000) {
            nutrition.meals.value.isNotEmpty() &&
                household.planFor("2026-09-03").single().isCompleted
        }
        val meal = nutrition.meals.value.single()
        assertEquals("Омлет", meal.description)
        assertEquals("breakfast", meal.mealType)
        assertEquals("menuplan:${household.planFor("2026-09-03").single().id}:0", meal.sourceId)
        assertNull(meal.notes)
        assertEquals(MenuPlanSlotStatus.COMPLETED, household.planFor("2026-09-03").single().status)
        rule.onNodeWithTag("ghost-row-breakfast").assertDoesNotExist()
        assertEquals("Омлет", loggedMeal?.description)
        assertEquals(MealSlot.BREAKFAST, loggedSlot?.slot)
    }

    @Test
    fun `recipe macros carry over per serving`() {
        val household = householdRepo()
        val nutrition = nutritionRepo()
        val recipeId = household.createRecipe(
            RecipeDraft(
                title = "Плов",
                ingredients = listOf(IngredientInput("Рис", 200.0, "g")),
                steps = listOf("Готовить."),
                servings = 2.0,
                caloriesKcal = 600.0,
                proteinG = 20.0,
            ),
        ).recipe.id
        household.setPlanSlot("2026-09-03", MealSlot.DINNER, recipeId = recipeId)
        setGhosts(household, nutrition)

        rule.onNodeWithTag("ghost-add-dinner").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { nutrition.meals.value.isNotEmpty() }
        assertEquals(300.0, nutrition.meals.value.single().calories!!, 0.001)
        assertEquals(10.0, nutrition.meals.value.single().proteinG!!, 0.001)
    }

    @Test
    fun `portions dialog multiplies recipe macros`() {
        val household = householdRepo()
        val nutrition = nutritionRepo()
        val recipeId = household.createRecipe(
            RecipeDraft(
                title = "Плов",
                ingredients = listOf(IngredientInput("Рис", 200.0, "g")),
                steps = listOf("Готовить."),
                servings = 2.0,
                caloriesKcal = 600.0,
            ),
        ).recipe.id
        household.setPlanSlot("2026-09-03", MealSlot.DINNER, recipeId = recipeId)
        setGhosts(household, nutrition)

        rule.onNodeWithTag("ghost-portions-dinner").performClick()
        rule.onNodeWithTag("ghostPortionsField").performTextClearance()
        rule.onNodeWithTag("ghostPortionsField").performTextInput("3")
        rule.onNodeWithTag("ghostSave").performClick()

        rule.waitUntil(timeoutMillis = 5_000) { nutrition.meals.value.isNotEmpty() }
        val meal = nutrition.meals.value.single()
        assertEquals(900.0, meal.calories!!, 0.001)
        assertEquals("3 portions from the menu plan", meal.notes)
        assertEquals("menuplan:${household.planFor("2026-09-03").single().id}:0", meal.sourceId)
        assertEquals(MenuPlanSlotStatus.COMPLETED, household.planFor("2026-09-03").single().status)
    }

    @Test
    fun `product ghosts do not offer a misleading portions action`() {
        val household = householdRepo()
        val nutrition = nutritionRepo()
        household.setPlanSlot("2026-09-03", MealSlot.DINNER, productName = "Суп")
        setGhosts(household, nutrition)

        rule.onNodeWithTag("ghost-portions-dinner").assertDoesNotExist()
        rule.onNodeWithTag("ghost-add-dinner").performClick()

        rule.waitUntil(timeoutMillis = 5_000) { nutrition.meals.value.isNotEmpty() }
        val meal = nutrition.meals.value.single()
        assertEquals("Суп", meal.description)
        assertEquals("dinner", meal.mealType)
        assertNull(meal.notes)
        assertNull(meal.calories)
    }

    @Test
    fun `invalid portions show an error and block saving`() {
        val household = householdRepo()
        val nutrition = nutritionRepo()
        val recipeId = seedOmelet(household)
        household.setPlanSlot("2026-09-03", MealSlot.DINNER, recipeId = recipeId)
        setGhosts(household, nutrition)

        rule.onNodeWithTag("ghost-portions-dinner").performClick()
        rule.onNodeWithTag("ghostPortionsField").performTextClearance()
        rule.onNodeWithTag("ghostPortionsField").performTextInput("0")
        assertEquals(
            "Enter a whole number of 1 or more",
            rule.onNodeWithTag("ghostPortionsField").fetchSemanticsNode()
                .config[SemanticsProperties.Error],
        )
        rule.onNodeWithTag("ghostSave").assertIsNotEnabled()
    }

    @Test
    fun `reopening the same slot starts a fresh log attempt with a new source id`() {
        val household = householdRepo()
        val nutrition = nutritionRepo()
        household.setPlanSlot("2026-09-03", MealSlot.DINNER, productName = "Суп")
        setGhosts(household, nutrition)

        rule.onNodeWithTag("ghost-add-dinner").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { nutrition.meals.value.size == 1 }
        val firstId = household.planFor("2026-09-03").single().id
        household.setPlanSlot("2026-09-03", MealSlot.DINNER, productName = "Суп")
        rule.waitUntil(timeoutMillis = 5_000) {
            !household.planFor("2026-09-03").single().isCompleted
        }
        assertEquals(firstId, household.planFor("2026-09-03").single().id)
        rule.onNodeWithTag("ghost-add-dinner").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            household.planFor("2026-09-03").single().isCompleted
        }
        assertEquals(2, nutrition.meals.value.size)
        assertEquals(
            setOf("menuplan:$firstId:0", "menuplan:$firstId:1"),
            nutrition.meals.value.map { it.sourceId }.toSet(),
        )
    }

    @Test
    fun `the diary screen shows today's ghosts but not tomorrow's`() {
        val nutrition = nutritionRepo()
        val household = householdRepo()
        val today = todayInTz(nutrition.zone())
        val tomorrow = java.time.LocalDate.parse(today).plusDays(1).toString()
        val recipeId = seedOmelet(household)
        household.setPlanSlot(today, MealSlot.BREAKFAST, recipeId = recipeId)
        household.setPlanSlot(tomorrow, MealSlot.BREAKFAST, recipeId = recipeId)

        rule.setContent {
            FrankTheme {
                NutritionScreen(
                    onBack = {},
                    deps = NutritionScreenDeps(nutrition, household),
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag("diary-list").performScrollToIndex(1)
        rule.onNodeWithTag("planGhostSection").assertExists()
        rule.onNodeWithTag("ghost-row-breakfast").assertExists()
    }

    @Test
    fun `undo snackbar removes the meal and reopens the slot`() {
        val nutrition = nutritionRepo()
        val household = householdRepo()
        val today = todayInTz(nutrition.zone())
        val recipeId = seedOmelet(household)
        household.setPlanSlot(today, MealSlot.BREAKFAST, recipeId = recipeId)

        rule.setContent {
            FrankTheme {
                NutritionScreen(
                    onBack = {},
                    deps = NutritionScreenDeps(nutrition, household),
                )
            }
        }
        rule.onNodeWithTag("diary-list").performScrollToIndex(1)
        rule.onNodeWithTag("ghost-add-breakfast").performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            nutrition.meals.value.isNotEmpty() && household.planFor(today).single().isCompleted
        }
        rule.onNodeWithText("Undo").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            nutrition.meals.value.isEmpty() && !household.planFor(today).single().isCompleted
        }
        assertTrue(household.planFor(today).single().recipeId == recipeId)
    }

    @Test
    fun `reopening a completed entry emits a second ghost-logged callback with a fresh id`() {
        val household = householdRepo()
        val nutrition = nutritionRepo()
        household.setPlanSlot("2026-09-03", MealSlot.DINNER, productName = "Суп")
        var emissions = 0
        setGhosts(household, nutrition, onGhostLogged = { _, _ -> emissions++ })

        rule.onNodeWithTag("ghost-add-dinner").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { nutrition.meals.value.size == 1 }
        assertEquals(1, emissions)

        household.setPlanSlot("2026-09-03", MealSlot.DINNER, productName = "Суп")
        rule.waitUntil(timeoutMillis = 5_000) {
            !household.planFor("2026-09-03").single().isCompleted
        }
        rule.onNodeWithTag("ghost-add-dinner").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            household.planFor("2026-09-03").single().isCompleted
        }
        assertEquals(2, nutrition.meals.value.size)
        assertEquals(2, emissions)
    }

    @Test
    fun `undo after the planned product was deleted only removes the meal`() {
        val nutrition = nutritionRepo()
        val household = householdRepo()
        val today = todayInTz(nutrition.zone())
        val mark = app.frank.householdui.journalMark(household)
        household.setPlanSlot(today, MealSlot.DINNER, productName = "Суп")

        rule.setContent {
            FrankTheme {
                NutritionScreen(
                    onBack = {},
                    deps = NutritionScreenDeps(nutrition, household),
                )
            }
        }
        rule.onNodeWithTag("diary-list").performScrollToIndex(1)
        rule.onNodeWithTag("ghost-add-dinner").performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            nutrition.meals.value.size == 1 && household.planFor(today).single().isCompleted
        }
        val firstNew = app.frank.householdui.firstEntryAfter(household, mark)
        assertNotNull(firstNew)
        kotlinx.coroutines.runBlocking { household.rollbackTo(firstNew!!.id) }
        rule.waitUntil(timeoutMillis = 5_000) { household.planFor(today).isEmpty() }

        rule.onNodeWithText("Undo").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { nutrition.meals.value.isEmpty() }
        assertTrue(household.planFor(today).isEmpty())
    }
}
