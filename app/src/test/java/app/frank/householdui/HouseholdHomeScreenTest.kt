package app.frank.householdui

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.App
import app.frank.household.HouseholdActor
import app.frank.household.IngredientInput
import app.frank.household.MealSlot
import app.frank.household.RecipeDraft
import app.frank.ui.FrankTheme
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class HouseholdHomeScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private val today: String get() = LocalDate.now().toString()
    private val screen = mutableIntStateOf(0)

    @Before
    fun waitForStores() {
        // dataReady is real IO (DB open + store warm-up): the compose rule's 1s default
        // times out under parallel-fork load, and a loaded fork can take longer still —
        // same app-startup-chain wedge the serial activity tests document.
        rule.waitUntil(timeoutMillis = 30_000) { App.graph.appStartup.dataReady.value }
    }

    private fun setPlanScreen() {
        rule.setContent {
            FrankTheme {
                MenuPlanScreen()
            }
        }
        rule.waitForIdle()
    }

    @Test
    fun `household screens expose title and primary action`() {
        rule.setContent {
            FrankTheme {
                when (screen.intValue) {
                    0 -> MenuPlanScreen()
                    1 -> ShoppingListScreen()
                    else -> RecipesScreen(onOpenRecipe = {})
                }
            }
        }
        rule.waitForIdle()

        rule.onNodeWithText("Menu plan").assertIsDisplayed()
        rule.onNodeWithTag("menuPlanList").assertIsDisplayed()

        screen.intValue = 1
        rule.waitForIdle()
        rule.onNodeWithText("Shopping list").assertIsDisplayed()
        rule.onNodeWithTag("shoppingAddButton").assertIsDisplayed()

        screen.intValue = 2
        rule.waitForIdle()
        rule.onNodeWithText("Recipes").assertIsDisplayed()
        rule.onNodeWithTag("recipeAddButton").assertIsDisplayed()
    }

    @Test
    fun `the plan stock-up action lives in the app bar only while a plan exists`() {
        // The graph's repo (and its in-memory read-model) survives sibling tests in
        // this fork, so start from a known-empty plan instead of a fresh install.
        val repo = App.graph.householdRepo
        repo.menuPlan.value.forEach { repo.clearPlanSlot(it.date, it.slot, HouseholdActor.USER) }
        setPlanScreen()
        rule.onNodeWithTag("planStockUpAction").assertDoesNotExist()

        repo.setPlanSlot(today, MealSlot.LUNCH, productName = "Суп")
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("planStockUpAction").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `tapping the app bar stock-up stocks the shopping list`() {
        val repo = App.graph.householdRepo
        val recipe = repo.createRecipe(
            RecipeDraft(
                title = "Омлет",
                ingredients = listOf(IngredientInput("Яйца", 3.0)),
                steps = listOf("Жарить."),
            ),
        ).recipe
        repo.setPlanSlot(today, MealSlot.BREAKFAST, recipeId = recipe.id)
        setPlanScreen()

        rule.onNodeWithTag("planStockUpAction").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("planStockUpDialog").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("planStockUpConfirm").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            repo.shoppingItems.value.any { !it.isPurchased }
        }
    }
}
