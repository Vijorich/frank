package app.frank.nutritionui

import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.nutrition.TestRepos
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.ZoneOffset

/** Adding a food row fills the generated sums, but a number the user typed is
 *  theirs: the refill must leave it alone. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
class MealDialogTypedMacrosTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `an item refill keeps typed macros and fills the untouched ones`() {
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

        rule.onNodeWithTag("mealCaloriesField").performScrollTo().performTextInput("500")
        rule.waitForIdle()

        rule.onNodeWithTag("meal-item-add").performScrollTo().performClick()
        rule.onNodeWithTag("meal-item-name").performTextInput("Banana")
        rule.onNodeWithTag("meal-item-kcal").performScrollTo().performTextInput("105")
        rule.onNodeWithTag("meal-item-protein").performScrollTo().performTextInput("1.3")
        rule.onNodeWithTag("meal-item-save").performClick()
        rule.waitForIdle()

        // The typed kcal survived; the blank protein took the item's value.
        rule.onNodeWithTag("mealCaloriesField").assertTextContains("500")
        rule.onNodeWithTag("mealProteinField").assertTextContains("1.3")
    }
}
