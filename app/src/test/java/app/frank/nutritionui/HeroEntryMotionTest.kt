package app.frank.nutritionui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.nutrition.DayTotals
import app.frank.nutrition.Meal
import app.frank.nutrition.NutritionGoals
import app.frank.ui.FrankTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The diary's energy hero is the Diary end of the shared-element pair. An in-place
 * empty -> first-meal transition fills it from zero, while a composition that opens
 * with existing data (a navigation remount) must start settled so the shared
 * element carries one steady panel instead of replaying its entry.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
class HeroEntryMotionTest {

    @get:Rule
    val rule = createComposeRule()

    private val goals = NutritionGoals(
        dailyCalories = 2000.0,
        dailyProteinG = 100.0,
        dailyCarbsG = 250.0,
        dailyFatG = 70.0,
    )

    private val meal = Meal(
        id = "m1",
        description = "Lunch",
        mealType = "lunch",
        calories = 1000.0,
        proteinG = 50.0,
        carbsG = 120.0,
        fatG = 35.0,
        loggedAtIso = "2026-12-15T12:00:00Z",
    )

    private val totals = DayTotals(
        calories = 1000.0,
        proteinG = 50.0,
        carbsG = 120.0,
        fatG = 35.0,
    )

    @Test
    fun `hero opened with existing data starts committed`() {
        rule.mainClock.autoAdvance = false
        try {
            rule.setContent {
                FrankTheme {
                    DashboardCard(
                        dayMeals = listOf(meal),
                        waterMl = 0,
                        totals = totals,
                        goals = goals,
                        isToday = true,
                        onShowBreakdown = {},
                    )
                }
            }
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
            assertEquals(0.5f, ringProgress(), 0.02f)
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `first meal arriving in place fills the hero from zero`() {
        var meals by mutableStateOf(emptyList<Meal>())
        var dayTotals by mutableStateOf(DayTotals())
        rule.mainClock.autoAdvance = false
        try {
            rule.setContent {
                FrankTheme {
                    DashboardCard(
                        dayMeals = meals,
                        waterMl = 0,
                        totals = dayTotals,
                        goals = goals,
                        isToday = true,
                        onShowBreakdown = {},
                    )
                }
            }
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()

            rule.runOnIdle {
                meals = listOf(meal)
                dayTotals = totals
            }
            var frames = 0
            while (ringNodes().isEmpty() && frames++ < 10) {
                rule.mainClock.advanceTimeByFrame()
            }
            rule.mainClock.advanceTimeBy(40)
            rule.waitForIdle()
            val mid = ringProgress()
            assertTrue("first-meal hero must fill from zero, was $mid", mid > 0f && mid < 0.49f)

            rule.mainClock.advanceTimeBy(2_000)
            rule.waitForIdle()
            assertEquals(0.5f, ringProgress(), 0.02f)
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    private fun ringNodes() =
        rule.onAllNodesWithContentDescription("1000 of 2000 kcal", useUnmergedTree = true)
            .fetchSemanticsNodes()

    private fun ringProgress(): Float {
        val nodes = ringNodes()
        check(nodes.isNotEmpty()) { "calorie ring node not found" }
        val values = nodes.map { node ->
            val range = runCatching {
                node.config[SemanticsProperties.ProgressBarRangeInfo]
            }.getOrNull() ?: node.children.firstNotNullOfOrNull { child ->
                runCatching { child.config[SemanticsProperties.ProgressBarRangeInfo] }.getOrNull()
            } ?: error("ring has no progress semantics")
            range.current
        }
        return values.min()
    }
}
