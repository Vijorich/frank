package app.frank.chatwidgets

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The goal-progress card: meta strip, weight track, tiles and empty states. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class GoalProgressWidgetTest : BundledWidgetHarness() {

    @Test
    fun `goal progress renders meta strip and the weight track row`() {
        setWidget(BundledWidgetUris.GOAL_PROGRESS_WIDGET_URI, GOAL_PROGRESS_JSON)
        rule.onNodeWithText("Goal progress").assertExists()
        rule.onNodeWithText("5 meals", substring = true).assertExists()
        rule.onNodeWithText("6 water entries", substring = true).assertExists()
        rule.onNodeWithText("1,980 2,200").assertExists()
        rule.onNodeWithText("61.3").assertExists()
        rule.onNodeWithText("470").assertExists()
        // The "of limit" captions were cut with the caption layer.
        rule.onNodeWithText("of 45 g").assertDoesNotExist()
        rule.onNodeWithText("of 400 mg").assertDoesNotExist()
        rule.onNodeWithText("78.4 75.0 kg").assertExists()
        // The derived "to lose · last logged" caption was cut: the track markers
        // and the value line already carry current vs target.
        rule.onNodeWithText("3.4 kg to lose · last logged 09.07.2026").assertDoesNotExist()
    }

    @Test
    fun `goal progress without a weight reading names what is missing`() {
        setWidget(BundledWidgetUris.GOAL_PROGRESS_WIDGET_URI, GOAL_PROGRESS_NO_WEIGHT_JSON)
        rule.onNodeWithText(
            "No weight logged yet. Log it in Body to track progress toward your 75.0 kg target.",
        ).assertExists()
    }

    @Test
    fun `goal progress with a reading but no target prompts for the goal`() {
        setWidget(BundledWidgetUris.GOAL_PROGRESS_WIDGET_URI, GOAL_PROGRESS_NO_TARGET_JSON)
        rule.onNodeWithText("Weight 78.4 kg (09.07.2026). No goal set", substring = true)
            .assertExists()
    }

    @Test
    fun `tiles render values without the derived caption layer`() {
        setWidget(BundledWidgetUris.GOAL_PROGRESS_WIDGET_URI, GOAL_PROGRESS_NO_TARGET_JSON)
        // The caption layer was cut (value + bar already say value vs goal), so the
        // unset-goal label and over/under deltas no longer ride under the tiles.
        rule.onNodeWithText("No goal set", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("500 kcal over", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("30 g over", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("2 g over", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `goal progress with nothing logged shows the empty state`() {
        setWidget(BundledWidgetUris.GOAL_PROGRESS_WIDGET_URI, GOAL_PROGRESS_EMPTY_JSON)
        rule.onNodeWithText("Nothing logged yet for 10.07.2026").assertExists()
    }

    @Test
    fun `goal progress water-only day drops the macro strip`() {
        val waterOnlyGoal = """
            {"date": "2026-07-10", "meal_count": 0, "water_entries": 2,
             "goals": {"calories": 2200, "water_ml": 2500},
             "totals": {"calories": 0, "water_ml": 500}, "weight": null}
        """.trimIndent()
        setWidget(BundledWidgetUris.GOAL_PROGRESS_WIDGET_URI, waterOnlyGoal)
        rule.onNodeWithText("Goal progress").assertExists()
        rule.onNodeWithText("Calories today", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `a logged zero in the limit grid renders as a number, not none logged`() {
        val zeroSugar = """
            {"date": "2026-07-10", "meal_count": 1, "water_entries": 0,
             "goals": {"sugar_g": 45, "fiber_g": 30},
             "totals": {"calories": 500, "protein_g": 30, "sugar_g": 0}, "weight": null}
        """.trimIndent()
        setWidget(BundledWidgetUris.GOAL_PROGRESS_WIDGET_URI, zeroSugar)
        // Sugar was recorded as zero, so its tile shows the formatted figure. Fiber
        // was not recorded at all, so only that tile reads "none logged".
        rule.onNodeWithText("0").assertExists()
        rule.onNodeWithText("none logged").assertExists()
    }

    @Test
    fun `a logged zero without a goal renders a formatted zero`() {
        val zeroSugar = """
            {"date": "2026-07-10", "meal_count": 1, "water_entries": 0, "goals": null,
             "totals": {"calories": 500, "sugar_g": 0}, "weight": null}
        """.trimIndent()
        setWidget(BundledWidgetUris.GOAL_PROGRESS_WIDGET_URI, zeroSugar)
        rule.onNodeWithText("0 g").assertExists()
        rule.onNodeWithText("none logged").assertDoesNotExist()
    }

    @Test
    fun `the goal progress ring is empty and still announces the values`() {
        setWidget(BundledWidgetUris.GOAL_PROGRESS_WIDGET_URI, GOAL_PROGRESS_JSON)
        rule.onNodeWithText("1,980", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("kcal", useUnmergedTree = true).assertDoesNotExist()
        rule.onAllNodes(hasText("%", substring = true), useUnmergedTree = true)
            .assertCountEquals(0)
        rule.onNodeWithText("1,980 2,200", useUnmergedTree = true).assertExists()
        rule.onNodeWithContentDescription("1,980 of 2,200 kcal", useUnmergedTree = true)
            .assertExists()
    }
}
