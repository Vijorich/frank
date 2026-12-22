package app.frank.nutritionui

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.TestRepos
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.ZoneOffset

/**
 * A meal can vanish under an open edit dialog (the coach deletes it, a backup
 * restore replaces the tables). Saving must not silently close the dialog and bin
 * the typed values: the miss is reported and the dialog stays up.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
class MealDialogMissingTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `saving an edit to a meal deleted in the background keeps the dialog open`() {
        val repo = TestRepos.nutrition()
        val meal = repo.logMeal(
            NutritionRepository.MealFields(
                description = "Porridge", mealType = "breakfast", calories = 300.0,
                proteinG = null, carbsG = null, fatG = null, fiberG = null, sugarG = null,
                caffeineMg = null, notes = null,
            ),
            "2026-09-10T08:00:00Z", "k1",
        ).meal
        var dismissed = false
        rule.setContent {
            MealDialog(
                repo = repo,
                zone = ZoneOffset.UTC,
                date = "2026-09-10",
                existing = meal,
                onDismiss = { dismissed = true },
            )
        }
        rule.waitForIdle()

        rule.onNodeWithTag("mealDescription").performTextReplacement("Porridge updated")
        repo.deleteMeal(meal.id)
        rule.onNodeWithTag("dirtySaveBar").performClick()
        rule.waitForIdle()

        assertFalse(dismissed)
        rule.onNodeWithText("Edit meal").assertExists()
        assertTrue(repo.meals.value.isEmpty())
    }
}
