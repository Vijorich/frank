package app.frank.visual

import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.frank.household.IngredientInput
import app.frank.household.RecipeDraft
import app.frank.householdui.MenuPlanScreen
import app.frank.householdui.MenuPlanScreenDeps
import app.frank.householdui.RecipeDetailScreen
import app.frank.householdui.RecipeDetailScreenDeps
import app.frank.householdui.RecipesScreen
import app.frank.householdui.RecipesScreenDeps
import app.frank.householdui.ShoppingListScreen
import app.frank.householdui.ShoppingListScreenDeps
import app.frank.settings.ThemeMode
import org.junit.Rule
import org.junit.runner.RunWith
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * The household surfaces at the review default size: the seeded menu plan, the
 * recipe list in both themes, the shopping list and one recipe's detail.
 *
 * Opt-in: the [VisualReviewGate] runner fires zero test events unless
 * VISUAL_REVIEW is set (see [ReviewDevice] for the matrix classes).
 */
@RunWith(VisualReviewGate::class)
@Config(sdk = [34], qualifiers = "w412dp-h892dp")
class HouseholdVisualReview {

    @get:Rule
    val rule = createComposeRule()

    private fun planRepo() = householdRepo().also { seedHousehold(it) }

    @Test
    fun `household plan`() {
        rule.setContent {
            ReviewChrome { MenuPlanScreen(onBack = {}, deps = MenuPlanScreenDeps(planRepo())) }
        }
        rule.snap("household_plan")
    }

    @Test
    fun `household recipes`() {
        rule.setContent {
            ReviewChrome { RecipesScreen(onOpenRecipe = {}, deps = RecipesScreenDeps(planRepo())) }
        }
        rule.snap("household_recipes")
    }

    @Test
    fun `household recipes dark`() {
        rule.setContent {
            ReviewChrome(mode = ThemeMode.DARK) {
                RecipesScreen(onOpenRecipe = {}, deps = RecipesScreenDeps(planRepo()))
            }
        }
        rule.snap("household_recipes_dark")
    }

    @Test
    fun `household shopping`() {
        rule.setContent {
            ReviewChrome { ShoppingListScreen(onBack = {}, deps = ShoppingListScreenDeps(planRepo())) }
        }
        rule.snap("household_shopping")
    }

    @Test
    fun `recipe detail`() {
        val repo = householdRepo()
        val added = repo.createRecipe(
            RecipeDraft(
                title = "Chicken noodle soup",
                ingredients = listOf(
                    IngredientInput("Chicken breast", 400.0, "g"),
                    IngredientInput("Egg noodles", 200.0, "g"),
                    IngredientInput("Carrot", 2.0, "pcs"),
                    IngredientInput("Onion", 1.0, "pcs"),
                    IngredientInput("Chicken stock", 1.5, "l"),
                ),
                steps = listOf(
                    "Sear the chicken, then set aside.",
                    "Soften onion and carrot in the same pot.",
                    "Add stock and noodles, simmer 12 minutes.",
                    "Shred the chicken, return to the pot and season.",
                ),
                servings = 4.0,
                timeMinutes = 40,
                notes = "Freezes well — portion before refrigerating.",
                caloriesKcal = 320.0,
                proteinG = 28.0,
            ),
        )
        rule.setContent {
            ReviewChrome {
                RecipeDetailScreen(
                    recipeId = added.recipe.id,
                    onBack = {},
                    deps = RecipeDetailScreenDeps(repo),
                )
            }
        }
        rule.snap("recipe_detail")
    }
}
