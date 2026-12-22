package app.frank.nutritionui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.nutrition.TestRepos
import app.frank.ui.FrankTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.ZoneOffset

/**
 * The sticky save bar must stay once the draft is dirty, whichever way it got
 * dirty: the reported "Save disappears when I pick a meal type" flow, plus the
 * untouched-dialog case where the type change alone is the first edit.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MealDialogSaveBarTest {

    @get:Rule
    val rule = createComposeRule()

    /** A past date keeps the default type at "snack" (MealTimeFormat), so the
     *  other three chips are always a real change regardless of the test clock. */
    private fun openDialog() {
        rule.setContent {
            FrankTheme {
                var open by remember { mutableStateOf(true) }
                if (open) {
                    MealDialog(
                        repo = TestRepos.nutrition(),
                        zone = ZoneOffset.UTC,
                        date = "2026-09-10",
                        existing = null,
                        onDismiss = { open = false },
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    private fun assertBarShown() {
        rule.onNodeWithTag("dirtySaveBar").assertIsDisplayed()
    }

    /** The four types live behind the field's menu now; opening costs one tap. */
    private fun selectMealType(type: String) {
        rule.onNodeWithTag("mealTypeField").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("mealType-$type").performClick()
        rule.waitForIdle()
    }

    @Test
    fun `save bar stays visible through every meal type selection`() {
        openDialog()
        rule.onNodeWithTag("mealDescription").performTextInput("Oatmeal")
        assertBarShown()

        listOf("breakfast", "lunch", "dinner", "snack").forEach { type ->
            selectMealType(type)
            assertBarShown()
        }
    }

    @Test
    fun `choosing another meal type alone shows the save bar`() {
        openDialog()
        selectMealType("breakfast")
        assertBarShown()

        // Back to the untouched default: the draft is clean again, so the bar
        // leaves (it carries no semantics once the exit settles).
        selectMealType("snack")
        rule.onNodeWithTag("dirtySaveBar").assertDoesNotExist()
    }

    @Test
    fun `a type-only draft keeps the bar but gates Save on the description`() {
        openDialog()
        selectMealType("lunch")

        // The reported "Save disappears on a meal type" is a state report; the
        // state is right (the type is dirty, the bar is up), but a type-only
        // draft has no description yet, so the bar's action renders disabled:
        // a 12% container, the faintest control the app draws. Documented here
        // so a later change cannot silently turn this into a hidden bar.
        rule.onNodeWithTag("dirtySaveBar").assertIsDisplayed().assertIsNotEnabled()

        rule.onNodeWithTag("mealDescription").performTextInput("Oatmeal")
        rule.waitForIdle()
        rule.onNodeWithTag("dirtySaveBar").assertIsEnabled()
    }
}
