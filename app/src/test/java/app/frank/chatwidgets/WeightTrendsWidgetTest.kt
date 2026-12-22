package app.frank.chatwidgets

import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.nutrition.WeightEntry
import app.frank.widgetpayload.WidgetGoals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The weight-trends card: latest figure, delta footer, chart and empty states. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class WeightTrendsWidgetTest : BundledWidgetHarness() {

    @Test
    fun `weight trends renders latest chart and range footer`() {
        setWidget(BundledWidgetUris.WEIGHT_TRENDS_WIDGET_URI, WEIGHT_TRENDS_JSON)
        rule.onNodeWithText("Weight").assertExists()
        rule.onNodeWithText("Latest").assertExists()
        rule.onNodeWithText("78.5 kg").assertExists()
        rule.onNodeWithText("−1.5 kg since 30.06.2026").assertExists()
        rule.onNodeWithText("3 weigh-ins · 30.06.2026 → 11.07.2026").assertExists()
        // The footer no longer restates "target · to lose": the chart's goal line
        // and the latest block already carry current vs target.
        rule.onNodeWithText("Target 75.0 kg · 3.5 kg to lose").assertDoesNotExist()
        rule.onNodeWithContentDescription(
            "Weight from 30.06.2026 to 11.07.2026, latest 78.5 kg",
        ).assertExists()
    }

    @Test
    fun `weight trends range without weigh-ins offers a wider range`() {
        setWidget(BundledWidgetUris.WEIGHT_TRENDS_WIDGET_URI, WEIGHT_TRENDS_EMPTY_RANGE_JSON)
        rule.onNodeWithText("No weigh-ins in the last 30 days. Try a wider range.").assertExists()
    }

    @Test
    fun `weight trends without any days renders the empty state`() {
        setWidget(
            BundledWidgetUris.WEIGHT_TRENDS_WIDGET_URI,
            """{"end_date":"2026-07-11","unit":"kg","target":75,"default_range":30,"days":[]}"""
        )
        rule.onNodeWithText("No weight logged in this range yet").assertExists()
    }

    @Test
    fun `weight trends with a single weigh-in shows latest and note without chart`() {
        setWidget(
            BundledWidgetUris.WEIGHT_TRENDS_WIDGET_URI,
            """{"end_date":"2026-07-11","unit":"kg","target":75,"default_range":30,"days":[{"date":"2026-07-11","weight":78.5}]}""",
        )
        rule.onNodeWithText("78.5 kg").assertExists()
        rule.onNodeWithText("need 2+ weigh-ins").assertExists()
        rule.onNodeWithContentDescription("Weight from 11.07.2026 to 11.07.2026, latest 78.5 kg")
            .assertDoesNotExist()
    }

    @Test
    fun `weight trends prints the precision the payload carries`() {
        setWidget(
            BundledWidgetUris.WEIGHT_TRENDS_WIDGET_URI,
            """{"end_date":"2026-07-11","unit":"kg","target":75.25,"default_range":30,"precision":0.05,
                "days":[{"date":"2026-07-05","weight":78.9},{"date":"2026-07-11","weight":78.5}]}""",
        )
        // Two decimals at the 0.05 kg setting, trailing zeros kept, and the delta
        // carries the same precision without a pre-rounded 0.1 step.
        rule.onNodeWithText("78.50 kg").assertExists()
        rule.onNodeWithText("−0.40 kg since 05.07.2026").assertExists()
    }

    @Test
    fun `live weight card recomputes the series latest and range`() {
        val live = LiveNutrition(
            meals = emptyList(),
            water = emptyList(),
            goals = WidgetGoals(),
            zone = java.time.ZoneOffset.UTC,
            weights = listOf(
                WeightEntry(id = "w1", weightG = 80_000.0, loggedAtIso = "2026-07-01T08:00:00Z"),
                WeightEntry(id = "w2", weightG = 77_200.0, loggedAtIso = "2026-07-11T08:00:00Z"),
            ),
            weightTargetG = 75_000.0,
            weightUnit = "kg",
        )

        setLiveWidget(BundledWidgetUris.WEIGHT_TRENDS_WIDGET_URI, WEIGHT_TRENDS_JSON, live)

        rule.onNodeWithText("77.2 kg").assertExists()
        rule.onNodeWithText("−2.8 kg since 01.07.2026").assertExists()
        rule.onNodeWithText("2 weigh-ins · 01.07.2026 → 11.07.2026").assertExists()
        // The stale "target · to lose" footer line is gone with the payload snapshot.
        rule.onNodeWithText("Target 75.0 kg · 2.2 kg to lose").assertDoesNotExist()
        // The stale coach-turn snapshot is gone.
        rule.onNodeWithText("78.5 kg").assertDoesNotExist()
        rule.onNodeWithText("3 weigh-ins · 30.06.2026 → 11.07.2026").assertDoesNotExist()
    }
}
