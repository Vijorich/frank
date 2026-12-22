package app.frank.nutritionui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.TestRepos
import app.frank.ui.FrankTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MealDialogDiscardTest {

    @get:Rule
    val rule = createComposeRule()

    private fun repo() = TestRepos.nutrition()

    private fun setDialog(repo: NutritionRepository) {
        rule.setContent {
            FrankTheme {
                var open by remember { mutableStateOf(true) }
                if (open) {
                    MealDialog(
                        repo = repo,
                        zone = repo.zone(),
                        date = LocalDate.now(repo.zone()).toString(),
                        existing = null,
                        onDismiss = { open = false },
                    )
                }
            }
        }
    }

    @Test
    fun `closing a dirty meal form asks before discarding`() {
        setDialog(repo())
        rule.onNodeWithTag("mealDescription").performTextInput("Oatmeal")
        rule.onNodeWithContentDescription("Close").performClick()

        rule.onNodeWithText("Discard changes?").assertIsDisplayed()
        rule.onNodeWithText("Keep editing").performClick()
        rule.onNodeWithTag("mealDescription").assertIsDisplayed()

        rule.onNodeWithContentDescription("Close").performClick()
        rule.onNodeWithText("Discard").performClick()
        rule.onNodeWithTag("mealDescription").assertDoesNotExist()
    }

    @Test
    fun `closing an untouched meal form does not ask`() {
        setDialog(repo())
        rule.onNodeWithContentDescription("Close").performClick()
        rule.onNodeWithText("Discard changes?").assertDoesNotExist()
        rule.onNodeWithTag("mealDescription").assertDoesNotExist()
    }

    @Test
    fun `closing a dirty item editor asks before discarding`() {
        setDialog(repo())
        rule.onNodeWithTag("meal-item-add").performScrollTo().performClick()
        rule.onNodeWithTag("meal-item-name").performTextInput("Banana")
        rule.onNodeWithText("Cancel").performClick()

        rule.onNodeWithText("Discard changes?").assertIsDisplayed()
        rule.onNodeWithText("Keep editing").performClick()
        rule.onNodeWithTag("meal-item-editor").assertIsDisplayed()

        rule.onNodeWithText("Cancel").performClick()
        rule.onNodeWithText("Discard").performClick()
        rule.onNodeWithTag("meal-item-editor").assertDoesNotExist()
    }
}
