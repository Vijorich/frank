package app.frank.chatwidgets

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.settings.ThemeMode
import app.frank.ui.FrankTheme
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The nutrition-summary card: header, chart, strip, ring contract and empty state. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SummaryWidgetTest : BundledWidgetHarness() {

    @Test
    fun `summary renders header chart and full strip`() {
        setWidget(BundledWidgetUris.SUMMARY_WIDGET_URI, SUMMARY_JSON)
        rule.onNodeWithText("Nutrition summary").assertExists()
        rule.onNodeWithText("Calories per day").assertExists()
        rule.onNodeWithTag("widget-summary-daily-chart", useUnmergedTree = true).assertExists()
        // The window average renders once — in the calorie head below, not also
        // in the chart-head meta.
        rule.onNodeWithText("2 days logged", substring = true).assertExists()
        rule.onNodeWithText("Daily average (logged days)").assertExists()
        rule.onNodeWithText("2,000 2,200").assertExists()
        rule.onNodeWithText("150 160").assertExists()
        rule.onNodeWithText("40").assertExists()
        // The "of goal" captions were cut: the value and the bar carry value vs goal.
        rule.onNodeWithText("of 45 g").assertDoesNotExist()
        rule.onNodeWithText("of 30 g").assertDoesNotExist()
        rule.onNodeWithText("2.1 2.5 L").assertExists()
        rule.onNodeWithText("Alcohol").assertDoesNotExist()
    }

    @Test
    fun `single-day summary shows total label and no chart`() {
        setWidget(BundledWidgetUris.SUMMARY_WIDGET_URI, SINGLE_DAY_SUMMARY_JSON)
        rule.onNodeWithText("Total").assertExists()
        rule.onNodeWithText("Calories per day").assertDoesNotExist()
        rule.onNodeWithText("Daily average (logged days)").assertDoesNotExist()
    }

    @Test
    fun `summary without days renders the empty state`() {
        setWidget(BundledWidgetUris.SUMMARY_WIDGET_URI, EMPTY_SUMMARY_JSON)
        rule.onNodeWithTag("widget-summary").assertExists()
        rule.onNodeWithText("No meals or water logged in this range").assertExists()
    }

    @Test
    fun `the summary meta range follows the date setting`() {
        setWidget(BundledWidgetUris.SUMMARY_WIDGET_URI, SUMMARY_JSON)
        rule.onNodeWithText("10.07.2026 – 11.07.2026 · 2 days logged").assertExists()
    }

    @Test
    fun `the chart description groups the latest calorie figure`() {
        setWidget(BundledWidgetUris.SUMMARY_WIDGET_URI, SUMMARY_JSON)
        // The spoken latest figure is the grouped one the card prints.
        rule.onNodeWithContentDescription("latest 2,200 kcal", substring = true).assertExists()
    }

    /**
     * The unset date setting: no [app.frank.settings.LocalDateFormat] provided, so
     * a card date falls back to the system's zero-padded SHORT date, exactly as the
     * diary does. The locale is pinned to en-US so the expected text does not depend
     * on the machine's default locale.
     */
    @Test
    @Config(qualifiers = "en-rUS")
    fun `an unset date setting renders the locale's padded short date`() {
        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                BundledWidget(BundledWidgetUris.SUMMARY_WIDGET_URI, SUMMARY_JSON)
            }
        }
        rule.onNodeWithText("07/10/26 – 07/11/26 · 2 days logged").assertExists()
    }

    @Test
    fun `the calorie ring is empty and the numbers live beside it`() {
        setWidget(BundledWidgetUris.SUMMARY_WIDGET_URI, SUMMARY_JSON)
        // The ring carries the stroke alone: no value, no unit, no share of the
        // goal inside it.
        rule.onNodeWithText("2,000", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("kcal", useUnmergedTree = true).assertDoesNotExist()
        rule.onAllNodes(hasText("%", substring = true), useUnmergedTree = true)
            .assertCountEquals(0)
        // The value-vs-goal line is the one place the numbers are drawn...
        rule.onNodeWithText("2,000 2,200", useUnmergedTree = true).assertExists()
        // ...and the ring still announces them, so an empty ring is not a
        // silent one.
        rule.onNodeWithContentDescription("2,000 of 2,200 kcal", useUnmergedTree = true)
            .assertExists()
    }
}
