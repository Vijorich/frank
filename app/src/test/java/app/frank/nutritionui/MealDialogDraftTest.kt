package app.frank.nutritionui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.nutrition.MealItemInput
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.TestRepos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.ZoneOffset

/**
 * The row overflow menu and the two draft fields that only the save path can
 * prove: notes and the meal type. The draft rows come from a logged meal's own
 * items, so the menu addresses real, index-tagged rows.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h1000dp")
class MealDialogDraftTest {

    @get:Rule
    val rule = createComposeRule()

    private fun repo() = TestRepos.nutrition()

    /** A logged meal with two food rows, opened for editing. */
    private fun repoWithItems(): NutritionRepository {
        val repo = repo()
        repo.logMeal(
            NutritionRepository.MealFields(
                description = "Chicken and rice",
                mealType = "lunch",
                calories = 507.5,
                proteinG = 51.9,
                carbsG = 56.0,
                fatG = 5.4,
                fiberG = null,
                sugarG = null,
                caffeineMg = null,
                notes = null,
                items = listOf(
                    MealItemInput("Chicken", grams = 150.0, calories = 247.5),
                    MealItemInput("Rice", grams = 200.0, calories = 260.0),
                ),
            ),
            "2026-09-10T12:00:00Z",
            "k1",
        )
        return repo
    }

    private fun openEditDialog(repo: NutritionRepository) {
        val existing = repo.meals.value.single()
        rule.setContent {
            MealDialog(
                repo = repo,
                zone = ZoneOffset.UTC,
                date = "2026-09-10",
                existing = existing,
                onDismiss = {},
            )
        }
        rule.waitForIdle()
    }

    private fun openAddDialog(repo: NutritionRepository) {
        rule.setContent {
            MealDialog(
                repo = repo,
                zone = ZoneOffset.UTC,
                date = "2026-09-10",
                existing = null,
                onDismiss = {},
            )
        }
        rule.waitForIdle()
    }

    @Test
    fun `the row menu edit action opens that draft in the item editor`() {
        openEditDialog(repoWithItems())

        rule.onNodeWithTag("meal-item-menu-0").performScrollTo().performClick()
        rule.onNodeWithTag("meal-item-edit-0").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("meal-item-editor").fetchSemanticsNodes().isNotEmpty()
        }

        rule.onNodeWithTag("meal-item-name").assertTextContains("Chicken")
    }

    @Test
    fun `changing an item's grams clears the label nutrients with no field`() {
        val repo = repo()
        val meal = repo.logMeal(
            NutritionRepository.MealFields(
                description = "Chocolate",
                mealType = "snack",
                calories = null,
                proteinG = null,
                carbsG = null,
                fatG = null,
                fiberG = null,
                sugarG = null,
                caffeineMg = null,
                items = listOf(
                    MealItemInput(
                        "Chocolate",
                        grams = 100.0,
                        calories = 540.0,
                        saturatedFatG = 10.6,
                        addedSugarG = 56.3,
                    ),
                ),
            ),
            "2026-09-10T12:00:00Z",
            "k1",
        ).meal
        openEditDialog(repo)

        rule.onNodeWithTag("meal-item-menu-0").performScrollTo().performClick()
        rule.onNodeWithTag("meal-item-edit-0").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("meal-item-editor").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("meal-item-grams").performTextReplacement("200")
        rule.onNodeWithTag("meal-item-save").performClick()
        rule.onNodeWithTag("dirtySaveBar").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            repo.mealItemsFor(meal.id).singleOrNull()?.grams == 200.0
        }

        // Keeping 10.6 g / 56.3 g after doubling the portion would store figures
        // that contradict the row's own grams; missing data is the honest state.
        val item = repo.mealItemsFor(meal.id).single()
        assertNull(item.saturatedFatG)
        assertNull(item.addedSugarG)
    }

    @Test
    fun `an unrelated item edit keeps the label nutrients with no field`() {
        val repo = repo()
        val meal = repo.logMeal(
            NutritionRepository.MealFields(
                description = "Chocolate",
                mealType = "snack",
                calories = null,
                proteinG = null,
                carbsG = null,
                fatG = null,
                fiberG = null,
                sugarG = null,
                caffeineMg = null,
                items = listOf(
                    MealItemInput(
                        "Chocolate",
                        grams = 100.0,
                        calories = 540.0,
                        saturatedFatG = 10.6,
                        addedSugarG = 56.3,
                    ),
                ),
            ),
            "2026-09-10T12:00:00Z",
            "k1",
        ).meal
        openEditDialog(repo)

        rule.onNodeWithTag("meal-item-menu-0").performScrollTo().performClick()
        rule.onNodeWithTag("meal-item-edit-0").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("meal-item-editor").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("meal-item-name").performTextReplacement("Dark chocolate")
        rule.onNodeWithTag("meal-item-save").performClick()
        rule.onNodeWithTag("dirtySaveBar").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            repo.mealItemsFor(meal.id).singleOrNull()?.name == "Dark chocolate"
        }

        val item = repo.mealItemsFor(meal.id).single()
        assertEquals(10.6, item.saturatedFatG!!, 0.001)
        assertEquals(56.3, item.addedSugarG!!, 0.001)
    }

    @Test
    fun `the row menu delete action removes the draft and undo puts it back`() {
        openEditDialog(repoWithItems())

        rule.onNodeWithTag("meal-item-menu-0").performScrollTo().performClick()
        rule.onNodeWithTag("meal-item-remove-0").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText("Item removed").fetchSemanticsNodes().isNotEmpty()
        }
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("meal-item-draft-1", useUnmergedTree = true)
                .fetchSemanticsNodes().isEmpty()
        }
        // The surviving row slid into index 0.
        rule.onNodeWithTag("meal-item-draft-0").assertExists()

        rule.onNodeWithText("Undo").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("meal-item-draft-1", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("meal-item-draft-0").assertExists()
    }

    @Test
    fun `notes typed in the add dialog are logged with the meal`() {
        val repo = repo()
        openAddDialog(repo)

        rule.onNodeWithTag("mealDescription").performTextInput("Oatmeal")
        rule.onNodeWithTag("mealNotes").performScrollTo().performTextInput("With blueberries")
        rule.onNodeWithTag("dirtySaveBar").assertIsDisplayed().performClick()
        rule.waitUntil(timeoutMillis = 5_000) { repo.meals.value.size == 1 }

        assertEquals("With blueberries", repo.meals.value.single().notes)
    }

    @Test
    fun `the selected meal type is the type that gets logged`() {
        val repo = repo()
        openAddDialog(repo)

        rule.onNodeWithTag("mealDescription").performTextInput("Oatmeal")
        // The four types sit behind the field's menu.
        rule.onNodeWithTag("mealTypeField").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("mealType-lunch").performClick()
        rule.onNodeWithTag("dirtySaveBar").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { repo.meals.value.size == 1 }

        assertEquals("lunch", repo.meals.value.single().mealType)
    }
}
