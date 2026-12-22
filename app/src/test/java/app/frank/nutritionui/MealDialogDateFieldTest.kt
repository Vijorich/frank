package app.frank.nutritionui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.TestRepos
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

/**
 * The meal date is an editable field now, not a caption: the diary day it opens
 * on stays the default, a pick makes the draft dirty straight away, and the meal
 * lands on the picked day. The date also survives state restoration without
 * turning an untouched draft dirty.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h1000dp")
class MealDialogDateFieldTest {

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

    /** The picker labels a day cell with its long date, e.g. "Friday, September 18, 2026". */
    private fun dayLabel(date: LocalDate): String =
        java.text.DateFormat.getDateInstance(java.text.DateFormat.FULL, Locale.US)
            .format(java.util.Date(date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()))

    private fun pickDate(isoDate: String) {
        rule.onNodeWithTag("mealDateField").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNode(hasText(dayLabel(LocalDate.parse(isoDate)), substring = true))
            .performScrollTo()
            .performClick()
        rule.onNodeWithTag("mealDatePickerConfirm").performClick()
        rule.waitForIdle()
    }

    @Test
    fun `the date field opens on the viewed diary day`() {
        openDialog(repo())
        // The day the dialog was opened from is preselected, so an untouched
        // draft saves on that day exactly as the removed caption promised.
        rule.onNodeWithContentDescription("Date: 09/10/26").assertIsDisplayed()
    }

    @Test
    fun `changing the date marks the draft dirty and saves onto the chosen day`() {
        val repo = repo()
        openDialog(repo)

        rule.onNodeWithTag("mealDescription").performTextInput("Oatmeal")
        pickDate("2026-09-18")

        rule.onNodeWithTag("dirtySaveBar").assertIsDisplayed().performClick()
        rule.waitUntil(timeoutMillis = 5_000) { repo.meals.value.size == 1 }
        assertEquals("2026-09-18", repo.meals.value.single().loggedAtIso.substring(0, 10))
    }

    @Test
    fun `a restored draft keeps its chosen date and stays dirty`() {
        val repo = repo()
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

        pickDate("2026-09-18")
        rule.onNodeWithTag("dirtySaveBar").assertExists()

        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()

        // Same draft, same day: the restored baseline is the opened day, not
        // whatever the restore recomputed.
        rule.onNodeWithTag("dirtySaveBar").assertExists()
        // The date field itself: "18" alone also matches "Time: 7:18 PM" when the
        // suite happens to run at 7:18.
        rule.onNodeWithContentDescription("Date: 09/18", substring = true).assertExists()
    }
}
