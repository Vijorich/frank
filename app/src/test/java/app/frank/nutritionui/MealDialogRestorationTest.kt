package app.frank.nutritionui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.input.ImeAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.nutrition.Meal
import app.frank.nutrition.TestRepos
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.time.ZoneOffset

/** The full-screen meal draft must survive an Activity recreation. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
class MealDialogRestorationTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `typed description survives state restoration`() {
        val repo = TestRepos.nutrition()
        @Suppress("DEPRECATION") // StateRestorationTester has no v2 counterpart yet.
        val tester = StateRestorationTester(rule)
        tester.setContent {
            MealDialog(
                repo = repo,
                zone = ZoneOffset.UTC,
                date = "2026-09-10",
                existing = null,
                onDismiss = {},
            )
        }
        rule.waitForIdle()

        rule.onNodeWithTag("dirtySaveBar").assertDoesNotExist()
        rule.onNodeWithTag("mealDescription").performTextInput("Overnight oats")
        rule.onNodeWithTag("dirtySaveBar").assertExists()
        rule.waitForIdle()
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()

        rule.onNodeWithTag("mealDescription").assertTextContains("Overnight oats")
        rule.onNodeWithTag("dirtySaveBar").assertExists()
    }

    @Test
    fun `a restored untouched draft is not dirty`() {
        val repo = TestRepos.nutrition()
        @Suppress("DEPRECATION") // StateRestorationTester has no v2 counterpart yet.
        val tester = StateRestorationTester(rule)
        tester.setContent {
            MealDialog(
                repo = repo,
                zone = ZoneOffset.UTC,
                date = "2026-09-10",
                existing = null,
                onDismiss = {},
            )
        }
        rule.waitForIdle()
        rule.onNodeWithTag("dirtySaveBar").assertDoesNotExist()

        // The default time is "now" when the dialog opens. Move the clock so a
        // baseline recomputed on restore would differ from the restored time and
        // turn the untouched draft dirty.
        ShadowSystemClock.advanceBy(Duration.ofMinutes(5))
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()

        rule.onNodeWithTag("dirtySaveBar").assertDoesNotExist()
    }

    @Test
    fun `an editing draft is scoped to its meal`() {
        val repo = TestRepos.nutrition()
        val mealA = Meal(
            id = "meal-a",
            description = "Oats A",
            mealType = "breakfast",
            loggedAtIso = "2026-09-10T08:00:00Z",
        )
        val mealB = mealA.copy(id = "meal-b", description = "Eggs B")
        var current by mutableStateOf(mealA)

        @Suppress("DEPRECATION") // StateRestorationTester has no v2 counterpart yet.
        val tester = StateRestorationTester(rule)
        tester.setContent {
            key(current.id) {
                MealDialog(
                    repo = repo,
                    zone = ZoneOffset.UTC,
                    date = "2026-09-10",
                    existing = current,
                    onDismiss = {},
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag("mealDescription").performTextReplacement("Draft A")
        rule.waitForIdle()
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()

        // A different subject must seed from its own meal, not consume A's draft.
        rule.runOnIdle { current = mealB }
        rule.waitForIdle()
        rule.onNodeWithTag("mealDescription").assertTextContains("Eggs B")
    }

    @Test
    fun `the item editor keeps its fields across state restoration`() {
        val repo = TestRepos.nutrition()
        val tester = StateRestorationTester(rule)
        tester.setContent {
            MealDialog(
                repo = repo,
                zone = ZoneOffset.UTC,
                date = "2026-09-10",
                existing = null,
                onDismiss = {},
            )
        }
        rule.waitForIdle()

        rule.onNodeWithTag("meal-item-add").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("meal-item-name").performTextInput("Banana")
        rule.waitForIdle()

        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()

        // The dialog itself and the typed item name both come back.
        rule.onNodeWithTag("meal-item-editor").assertExists()
        rule.onNodeWithTag("meal-item-name").assertTextContains("Banana")
    }

    @Test
    fun `meal notes accept newlines without saving from the keyboard`() {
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

        val notes = rule.onNodeWithTag("mealNotes").performScrollTo()
        notes.performTextInput("line1\nline2")
        notes.assertTextContains("line1\nline2")
        notes.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Default))
        assertTrue(repo.meals.value.isEmpty())
    }
}
