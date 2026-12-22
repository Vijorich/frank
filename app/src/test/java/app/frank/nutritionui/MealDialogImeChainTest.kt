package app.frank.nutritionui

import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.TestRepos
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.ZoneOffset

/** Enter inside the meal dialog's nutrient groups moves focus in diary order,
 *  and the last field closes the keyboard without ever saving: the former
 *  Done-to-save on Fat committed a half-filled draft past the Save bar's
 *  validation gate. All eight nutrients are on screen now, so the two groups
 *  form one continuous Enter chain. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
class MealDialogImeChainTest {

    @get:Rule
    val rule = createComposeRule()

    private fun setContent(): NutritionRepository {
        val repo = TestRepos.nutrition()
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
        return repo
    }

    @Test
    fun `enter walks the headline group into the secondary group without saving`() {
        val repo = setContent()

        rule.onNodeWithTag("mealCaloriesField").performScrollTo().performClick()
        rule.onNodeWithTag("mealCaloriesField").performImeAction()
        rule.onNodeWithTag("mealProteinField").assertIsFocused()

        rule.onNodeWithTag("mealProteinField").performImeAction()
        rule.onNodeWithTag("mealCarbsField").assertIsFocused()

        rule.onNodeWithTag("mealCarbsField").performImeAction()
        rule.onNodeWithTag("mealFatField").assertIsFocused()

        // Fat no longer ends the chain: the secondary group is always on screen,
        // so Enter continues into it.
        rule.onNodeWithTag("mealFatField").performImeAction()
        rule.onNodeWithTag("mealFiberField").assertIsFocused()

        assertTrue(repo.meals.value.isEmpty())
    }

    @Test
    fun `the secondary group follows the diary order and ends on caffeine`() {
        val repo = setContent()

        rule.onNodeWithTag("mealFiberField").performScrollTo().performClick()
        rule.onNodeWithTag("mealFiberField").performImeAction()
        rule.onNodeWithTag("mealSugarField").assertIsFocused()

        rule.onNodeWithTag("mealSugarField").performImeAction()
        rule.onNodeWithTag("mealSodiumField").assertIsFocused()

        rule.onNodeWithTag("mealSodiumField").performImeAction()
        rule.onNodeWithTag("mealCaffeineField").assertIsFocused()

        rule.onNodeWithTag("mealCaffeineField").performImeAction()
        rule.onNodeWithTag("mealCaffeineField").assertIsNotFocused()
        assertTrue(repo.meals.value.isEmpty())
    }

    @Test
    fun `the item editor walks its groups and enter never saves the item`() {
        val repo = setContent()

        rule.onNodeWithTag("meal-item-add").performScrollTo().performClick()
        rule.onNodeWithTag("meal-item-sodium").performScrollTo().performClick()
        rule.onNodeWithTag("meal-item-sodium").performImeAction()
        rule.onNodeWithTag("meal-item-caffeine").assertIsFocused()

        rule.onNodeWithTag("meal-item-caffeine").performImeAction()

        // The old wiring saved the item from Enter on the last field; the editor
        // must stay open with the draft untouched.
        rule.onNodeWithTag("meal-item-editor").assertExists()
        rule.onNodeWithTag("meal-item-name").assertExists()
        assertTrue(repo.meals.value.isEmpty())
    }
}
