package app.frank.chatwidgets

import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.widgetpayload.TrendsDay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The calorie-trends card: range switch, average head, chart and gap handling. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TrendsWidgetTest : BundledWidgetHarness() {

    @Test
    fun `trends water-only range renders the empty state instead of zero tiles`() {
        val waterOnlyTrends = """
            {"default_range": 7,
             "days": [
               {"date": "2026-07-10", "calories": null, "water_ml": 500},
               {"date": "2026-07-11", "calories": null, "water_ml": 750}
             ]}
        """.trimIndent()
        setWidget(BundledWidgetUris.TRENDS_WIDGET_URI, waterOnlyTrends)
        rule.onNodeWithText("No meals logged in this range yet").assertExists()
    }

    @Test
    fun `trends renders toggle chart and all-days averages`() {
        setWidget(BundledWidgetUris.TRENDS_WIDGET_URI, trendsJson(defaultRange = 14))
        rule.onNodeWithText("Trends").assertExists()
        rule.onNodeWithText("Calories per day").assertExists()
        rule.onNodeWithTag("widget-trends-daily-chart", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("14-day average (logged days)").assertExists()
        rule.onNodeWithText("14 of 14 days logged").assertExists()
        rule.onNodeWithText("7 d").assertExists()
        rule.onNodeWithText("30 d").assertExists()
    }

    @Test
    fun `trends toggle slices the series client-side`() {
        setWidget(BundledWidgetUris.TRENDS_WIDGET_URI, trendsJson(defaultRange = 14))
        rule.onNodeWithText("14-day average (logged days)").assertExists()
        rule.onNodeWithText("7 d").performClick()
        rule.onNodeWithText("7-day average (logged days)").assertExists()
        rule.onNodeWithText("7 of 7 days logged").assertExists()
    }

    @Test
    fun `trends without any logged day renders the empty state`() {
        setWidget(
            BundledWidgetUris.TRENDS_WIDGET_URI,
            trendsJson(defaultRange = 14, loggedDays = 0)
        )
        rule.onNodeWithText("No meals logged in this range yet").assertExists()
    }

    @Test
    fun `trends with a single logged day keeps the averages but drops the chart`() {
        setWidget(
            BundledWidgetUris.TRENDS_WIDGET_URI,
            trendsJson(defaultRange = 14, loggedDays = 1)
        )
        rule.onNodeWithText("1 of 14 days logged").assertExists()
        rule.onNodeWithText("14-day average (logged days)").assertExists()
        rule.onNodeWithContentDescription("Calories per day over the last 14 days")
            .assertDoesNotExist()
    }

    @Test
    fun `trends sparse calorie days chart a gap instead of zeros`() {
        val days = listOf(
            TrendsDay(date = "2026-07-10", calories = 2000.0, proteinG = 150.0),
            TrendsDay(date = "2026-07-11", waterMl = 500),
            TrendsDay(date = "2026-07-12", calories = 1800.0, proteinG = 120.0),
        )
        val chart = calorieChartData(days)!!
        assertEquals(2, chart.points.size)
        assertEquals(2000.0, chart.points.first().value, 0.0)
        assertEquals(1800.0, chart.points.last().value, 0.0)
        assertEquals(2L, chart.points.last().day - chart.points.first().day)
        assertTrue(chart.points.none { it.value == 0.0 })
    }

    @Test
    fun `trends with one calorie day and other logged days drops the chart`() {
        val json = """
            {"default_range": 7,
             "days": [
               {"date": "2026-07-10", "calories": null, "protein_g": 100},
               {"date": "2026-07-11", "calories": 1800, "protein_g": 120},
               {"date": "2026-07-12", "calories": null, "water_ml": 500}
             ]}
        """.trimIndent()
        setWidget(BundledWidgetUris.TRENDS_WIDGET_URI, json)
        // The meta still counts every logged day...
        rule.onNodeWithText("3 of 3 days logged").assertExists()
        // ...but one calorie record is a point, not a trend, so no chart.
        rule.onNodeWithContentDescription("Calories per day", substring = true)
            .assertDoesNotExist()
    }
}
