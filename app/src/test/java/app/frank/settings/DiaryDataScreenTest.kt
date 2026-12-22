package app.frank.settings

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.TestRepos
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DiaryDataScreenTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `renders diary settings with the pdf export row`() {
        rule.setContent { DiaryDataScreen(deps = testDiaryDataDeps()) }
        rule.onNodeWithText("Diary settings").assertExists()
        rule.onNodeWithTag("diary-pdf-export").assertExists()
        // Transfers and destructive actions left this screen for the root's App
        // group and the Danger zone screen.
        rule.onNodeWithTag("diary-backup-link").assertDoesNotExist()
        rule.onNodeWithTag("diary-reminders-link").assertDoesNotExist()
        rule.onNodeWithTag("diary-wipe-action").assertDoesNotExist()
        rule.onNodeWithTag("diary-delete-chats-action").assertDoesNotExist()
        rule.onNodeWithText("Danger zone").assertDoesNotExist()
        // Chat-only settings live in Coach, not in Diary settings.
        rule.onNodeWithText("In-chat widgets").assertDoesNotExist()
    }

    @Test
    fun `renders the diary settings section with a timezone row`() {
        val repo = TestRepos.nutrition()
        rule.setContent {
            DiaryDataScreen(deps = testDiaryDataDeps(nutritionRepo = repo))
        }
        rule.onNodeWithTag("timezone-row").assertExists()

        rule.onNodeWithTag("timezone-row").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("tz-auto").assertExists()
        rule.onNodeWithText("Automatic (device)").assertExists()
    }

    @Test
    fun `picking automatic clears the explicit timezone`() {
        val repo = TestRepos.nutrition()
        repo.updateSettings { it.copy(timezone = "Europe/Kyiv") }
        rule.setContent {
            DiaryDataScreen(deps = testDiaryDataDeps(nutritionRepo = repo))
        }
        rule.onNodeWithTag("timezone-row").performScrollTo().performClick()
        rule.waitForIdle()

        rule.onNodeWithTag("tz-auto").performClick()
        rule.waitForIdle()

        assertNull(repo.settings.value.timezone)
    }

    @Test
    fun `pdf export row opens the export dialog`() {
        val repo = TestRepos.nutrition()
        rule.setContent {
            DiaryDataScreen(deps = testDiaryDataDeps(nutritionRepo = repo))
        }

        rule.onNodeWithTag("diary-pdf-export").performScrollTo().performClick()

        rule.onNodeWithText("Export and share").assertExists()
    }

    @Test
    fun `wipe nutrition clears meal items too`() {
        val repo = TestRepos.nutrition()
        repo.logMeal(
            NutritionRepository.MealFields(
                description = "Bowl",
                mealType = "lunch",
                calories = 400.0,
                proteinG = null,
                carbsG = null,
                fatG = null,
                fiberG = null,
                sugarG = null,
                caffeineMg = null,
                items = listOf(app.frank.nutrition.MealItemInput("Rice", calories = 200.0)),
            ),
            "2026-08-20T12:00:00Z",
            "",
        )
        val vm = DiaryDataViewModel(testDiaryDataDeps(nutritionRepo = repo))

        vm.wipeNutrition()

        org.junit.Assert.assertTrue(repo.meals.value.isEmpty())
        org.junit.Assert.assertTrue(repo.mealItems.value.isEmpty())
    }
}
