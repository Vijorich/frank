package app.frank.nutritionui

import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.nutrition.Meal
import app.frank.nutrition.MealHit
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.TestRepos
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneOffset

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
class DiarySearchScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private fun newRepo(): NutritionRepository =
        TestRepos.nutrition()

    private fun daysAgoIso(zone: java.time.ZoneId, days: Long): String =
        LocalDate.now(zone).minusDays(days).atTime(12, 0).atZone(zone).toInstant().toString()

    private fun seed(repo: NutritionRepository) {
        val zone = repo.zone()
        repo.logMeal(
            NutritionRepository.MealFields(
                description = "Oatmeal with banana", mealType = "breakfast",
                calories = 300.0, proteinG = null, carbsG = null, fatG = null,
                fiberG = null, sugarG = null, caffeineMg = null, notes = null,
            ),
            daysAgoIso(zone, 0), "",
        )
        repo.logMeal(
            NutritionRepository.MealFields(
                description = "Chicken salad", mealType = "lunch",
                calories = 450.0, proteinG = null, carbsG = null, fatG = null,
                fiberG = null, sugarG = null, caffeineMg = null, notes = "with olive oil",
            ),
            daysAgoIso(zone, 10), "",
        )
    }

    private fun setContent(repo: NutritionRepository, onOpenDate: (String) -> Unit = {}) {
        rule.setContent {
            DiarySearchScreen(
                onBack = {},
                onOpenDate = onOpenDate,
                deps = DiarySearchScreenDeps(repo)
            )
        }
        rule.waitForIdle()
    }

    @Test
    fun `search drill down uses a compact app bar and keeps back`() {
        val repo = newRepo()
        var expectedHeight = 0f
        rule.setContent {
            expectedHeight = with(LocalDensity.current) {
                TopAppBarDefaults.TopAppBarExpandedHeight.toPx() +
                    TopAppBarDefaults.windowInsets.getTop(this)
            }
            DiarySearchScreen(onBack = {}, onOpenDate = {}, deps = DiarySearchScreenDeps(repo))
        }

        val appBar = rule.onNodeWithTag("diarySearchTopAppBar").fetchSemanticsNode()
        assertEquals(expectedHeight, appBar.boundsInRoot.height, 1f)
        rule.onNodeWithContentDescription("Back").assertExists()
    }

    @Test
    fun `results are grouped by day descending with a tap opening the day`() {
        val repo = newRepo()
        seed(repo)
        val opened = mutableListOf<String>()
        setContent(repo, onOpenDate = { opened.add(it) })

        rule.onNodeWithTag("diarySearchBar").performTextInput("olive")
        rule.waitForIdle()

        rule.onNodeWithText("Chicken salad").assertExists()
        rule.onNodeWithText("Oatmeal with banana").assertDoesNotExist()

        rule.onNodeWithText("Chicken salad").performClick()
        rule.waitForIdle()
        val zone = repo.zone()
        assertEquals(listOf(LocalDate.now(zone).minusDays(10).toString()), opened)
    }

    @Test
    fun `meal type chip filters the results`() {
        val repo = newRepo()
        seed(repo)
        setContent(repo)

        rule.onNodeWithTag("diarySearchType-lunch").performClick()
        rule.waitForIdle()

        rule.onNodeWithText("Chicken salad").assertExists()
        rule.onNodeWithText("Oatmeal with banana").assertDoesNotExist()
    }

    @Test
    fun `period chip excludes older meals`() {
        val repo = newRepo()
        seed(repo)
        setContent(repo)

        rule.onNodeWithText("Chicken salad").assertExists()

        rule.onNodeWithTag("diarySearchPeriod-7").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Chicken salad").assertDoesNotExist()
        rule.onNodeWithText("Oatmeal with banana").assertExists()
    }

    @Test
    fun `no matches shows the empty state`() {
        val repo = newRepo()
        seed(repo)
        setContent(repo)

        rule.onNodeWithTag("diarySearchBar").performTextInput("sushi")
        rule.waitForIdle()

        rule.onNodeWithTag("diarySearchEmpty").assertExists()
        rule.onNodeWithText("Nothing found").assertExists()
    }

    @Test
    fun `all meals are shown for the default filter`() {
        val repo = newRepo()
        seed(repo)
        setContent(repo)

        rule.onNodeWithText("Oatmeal with banana").assertExists()
        rule.onNodeWithText("Chicken salad").assertExists()
        rule.onNodeWithTag("diarySearchEmpty").assertDoesNotExist()
        rule.onNodeWithTag("diarySearchCount").assertDoesNotExist()
    }

    @Test
    fun `truncated results keep the shown count in its container`() {
        val meal = Meal(
            id = "m1",
            description = "Oatmeal",
            mealType = "breakfast",
            calories = 300.0,
            loggedAtIso = "2026-11-08T09:00:00Z",
        )
        rule.setContent {
            DiarySearchContent(
                state = DiarySearchUiState(
                    zone = ZoneOffset.UTC,
                    hits = listOf(MealHit(meal, "2026-11-08")),
                    total = 7,
                ),
                onBack = {},
                onOpenDate = {},
                onQuery = {},
                onMealType = {},
                onPeriod = {},
            )
        }
        rule.waitForIdle()

        rule.onNodeWithTag("diarySearchCount").assertExists()
        rule.onNodeWithText("Showing 1 of 7").assertExists()
    }
}
