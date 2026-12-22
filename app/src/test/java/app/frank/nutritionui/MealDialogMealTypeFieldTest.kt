package app.frank.nutritionui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.TestRepos
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.ZoneOffset

/**
 * The meal type is one field plus a menu: the field always shows the single
 * selection (including the silent time-of-day default), the menu carries the
 * four tagged options, and the picked option is what the save writes.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h1000dp")
class MealDialogMealTypeFieldTest {

    @get:Rule
    val rule = createComposeRule()

    private fun repo() = TestRepos.nutrition()

    private fun openDialog(repo: NutritionRepository) {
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
    fun `the field shows the preselected type`() {
        openDialog(repo())
        // A past diary day defaults to snack; the guess is just the field's value.
        rule.onNodeWithContentDescription("Meal type: Snack").assertIsDisplayed()
    }

    @Test
    fun `picking a menu option updates the field and the saved type`() {
        val repo = repo()
        openDialog(repo)

        rule.onNodeWithTag("mealTypeField").performClick()
        rule.waitForIdle()
        listOf("breakfast", "lunch", "dinner", "snack").forEach { type ->
            rule.onNodeWithTag("mealType-$type").assertIsDisplayed()
        }
        rule.onNodeWithTag("mealType-dinner").performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Meal type: Dinner").assertIsDisplayed()

        rule.onNodeWithTag("mealDescription").performTextInput("Late pasta")
        rule.onNodeWithTag("dirtySaveBar").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { repo.meals.value.size == 1 }
        assertEquals("dinner", repo.meals.value.single().mealType)
    }
}
