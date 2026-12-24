package app.frank.visual

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import app.frank.connections.ConnectionRegistry
import app.frank.connections.ConnectionValidator
import app.frank.connections.ObfuscatedKeyVault
import app.frank.connections.ProviderStore
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.health.ActivityLevel
import app.frank.health.GoalDirection
import app.frank.health.HealthProfileRepository
import app.frank.health.Sex
import app.frank.householdui.RecipeEditorDialog
import app.frank.models.ModelSelection
import app.frank.nutritionui.MealDialog
import app.frank.nutritionui.WaterDialog
import app.frank.nutritionui.FoodSearchScreen
import app.frank.onboarding.OnboardingScreen
import app.frank.providers.AddProviderViewModel
import app.frank.providers.ProvidersScreenDeps
import app.frank.todayNoonIso
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The walked critical paths, captured at each step: the onboarding wizard from
 * identity to the done screen, the meal and water write dialogs, and the recipe
 * editor in valid and invalid states. The meal dialog's empty and filled forms
 * both matter: the filled one carries the macro row and estimate affordances.
 *
 * The food search surface is captured in its initial state only: its results
 * arrive from the live Open Food Facts endpoint (rate-limited, submit-only by
 * design), so a seeded results list would be fiction.
 *
 * Opt-in like the rest of the pack (see [VisualReviewGate]).
 */
@RunWith(VisualReviewGate::class)
@Config(sdk = [34], qualifiers = "w412dp-h892dp")
class FlowsVisualReview {

    @get:Rule
    val rule = createComposeRule()

    private fun awaitTag(tag: String) {
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun awaitNoTag(tag: String) {
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty()
        }
    }

    // Onboarding wizard

    @Test
    fun `onboarding walked through every step`() {
        val repo = nutritionRepo()
        val profiles = profileRepo()
        // The same profile seed OnboardingScreenTest uses, so the goals step has a
        // BMI-suggested direction and targets.
        profiles.update {
            it.copy(
                name = "Alex",
                birthDateIso = LocalDate.now().minusYears(30).toString(),
                sex = Sex.MALE,
                heightCm = 175f,
                goalDirection = GoalDirection.MAINTAIN,
                activityLevel = ActivityLevel.SEDENTARY,
            )
        }
        repo.logWeight(80_000.0, todayNoonIso())
        val registry = ConnectionRegistry(
            ProviderStore(reviewContext(), fileName = "visual_flows_onboarding_${System.nanoTime()}"),
            ObfuscatedKeyVault(reviewContext()),
            ConnectionValidator(),
            CoroutineScope(SupervisorJob() + Dispatchers.Default),
        )
        val modelSelection = ModelSelection(reviewContext())
        val deps = onboardingScreenDeps(
            repo = repo,
            profiles = profiles,
            registry = registry,
            modelSelection = modelSelection,
        )
        val providerVm = AddProviderViewModel(ProvidersScreenDeps(registry, modelSelection))
        rule.setContent {
            ReviewChrome { OnboardingScreen(onDone = {}, deps = deps, providerVm = providerVm) }
        }

        awaitTag("profileAvatarMenu")
        rule.snap("onboarding_you")
        rule.onNodeWithTag("wizard-next").performClick()
        awaitTag("onb-weight-unit")
        rule.snap("onboarding_body")
        rule.onNodeWithTag("wizard-next").performClick()
        awaitTag("profileListField")
        rule.snap("onboarding_food_preferences")
        rule.onNodeWithTag("wizard-next").performClick()
        awaitTag("goal-field-calories")
        rule.snap("onboarding_goals")
        rule.onNodeWithTag("wizard-next").performClick()
        awaitTag("wizard-ai-toggle")
        rule.snap("onboarding_provider")
        rule.onNodeWithTag("wizard-skip-step").performClick()
        awaitTag("onb-theme-row")
        rule.snap("onboarding_appearance")
        rule.onNodeWithTag("wizard-next").performClick()
        awaitTag("wizard-welcome")
        rule.snap("onboarding_welcome")
    }

    // Meal dialog: the app's primary write path

    @Test
    fun `meal dialog empty`() {
        val repo = nutritionRepo()
        rule.setContent {
            ReviewChrome {
                MealDialog(
                    repo = repo,
                    zone = repo.zone(),
                    date = LocalDate.now(repo.zone()).toString(),
                    existing = null,
                    onDismiss = {},
                )
            }
        }
        rule.snap("meal_dialog")
    }

    @Test
    fun `meal dialog filled`() {
        val repo = nutritionRepo()
        rule.setContent {
            ReviewChrome {
                MealDialog(
                    repo = repo,
                    zone = repo.zone(),
                    date = LocalDate.now(repo.zone()).toString(),
                    existing = null,
                    onDismiss = {},
                )
            }
        }
        // The description field carries the tag (NutritionScreenTest's idiom).
        // This repo has no history, so no frequent-meals block and no matches.
        rule.onNodeWithTag("mealDescription").performTextInput("Greek yogurt bowl with berries")
        rule.waitForIdle()
        rule.snap("meal_dialog_filled")
    }

    @Test
    fun `meal dialog with frequent meals`() {
        val repo = nutritionRepo()
        val zone = repo.zone()
        // Counts descend 7..1, so the block's order is the frequency order, not
        // the recency order; the two lowest ones sit outside the top-five shelf and
        // are reachable only through the query.
        val names = listOf(
            "Oatmeal with blueberries", "Chicken pesto pasta", "Chicken soup",
            "Turkey sandwich", "Greek yogurt bowl", "Pasta bolognese", "Pasta salad",
        )
        names.forEachIndexed { i, name ->
            repeat(names.size - i) {
                repo.logMeal(
                    meal(
                        name,
                        if (i % 2 == 0) "lunch" else "dinner",
                        620.0 - i * 30,
                        30.0,
                        60.0,
                        20.0,
                    ),
                    daysAgoIso(zone, i.toLong()),
                    "",
                )
            }
        }
        rule.setContent {
            ReviewChrome {
                MealDialog(
                    repo = repo,
                    zone = zone,
                    date = LocalDate.now(zone).toString(),
                    existing = null,
                    onDismiss = {},
                )
            }
        }
        rule.waitForIdle()
        // The form now opens on the frequent-meals block.
        rule.snap("meal_dialog_frequent")
        rule.onNodeWithTag("mealDescription").performScrollTo().performTextInput("pasta")
        rule.waitForIdle()
        // The shelf stays put; only past meals it does not already show appear
        // under the field.
        rule.snap("meal_dialog_matches")
    }

    @Test
    fun `time picker dial and text entry`() {
        val repo = nutritionRepo()
        rule.setContent {
            ReviewChrome {
                MealDialog(
                    repo = repo,
                    zone = repo.zone(),
                    date = LocalDate.now(repo.zone()).toString(),
                    existing = null,
                    onDismiss = {},
                )
            }
        }
        rule.onNodeWithTag("mealTimeField").performScrollTo().performClick()
        rule.snap("time_picker_dial")
        rule.onNodeWithTag("timePickerModeToggle").performClick()
        rule.snap("time_picker_input")
    }

    @Test
    fun `water dialog`() {
        val repo = nutritionRepo()
        rule.setContent {
            ReviewChrome {
                WaterDialog(
                    repo = repo,
                    zone = repo.zone(),
                    date = LocalDate.now(repo.zone()).toString(),
                    dayWaterMl = 1200,
                    goalMl = 2500,
                    onDismiss = {},
                )
            }
        }
        rule.snap("water_dialog")
    }

    @Test
    fun `recipe editor`() {
        rule.setContent {
            ReviewChrome { RecipeEditorDialog(onConfirm = {}, onDismiss = {}) }
        }
        rule.snap("recipe_editor")
        rule.onNodeWithTag("recipeNotesField").performScrollTo()
        rule.snap("recipe_editor_nutrition")
        rule.onNodeWithTag("recipeServingsField").performScrollTo()
        rule.onNodeWithTag("recipeServingsField").performTextInput("0.5")
        rule.snap("recipe_editor_error")
    }

    @Test
    fun `food search surface initial`() {
        rule.setContent {
            ReviewChrome {
                // The sheet is a dialog window: field as the header (leading back,
                // trailing submit) and the results list under it, so this capture
                // shows the empty, focused surface.
                FoodSearchScreen(onDismiss = {}, onPick = { _, _, _ -> })
            }
        }
        rule.snap("food_search_surface")
    }
}
