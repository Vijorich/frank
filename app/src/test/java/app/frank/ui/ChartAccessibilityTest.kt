package app.frank.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.nutrition.DailyValue
import app.frank.settings.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChartAccessibilityTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `column chart exposes previous and next actions over records hidden by the cap`() {
        val points = (0L until 25L).map { day ->
            DailyValue(day = day, value = day.toDouble() + 1.0)
        }
        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                DailyColumnsChart(
                    points = points,
                    color = androidx.compose.ui.graphics.Color.Black,
                    formatValue = { it.toString() },
                    formatDate = { "day-$it" },
                    tag = "a11y",
                    maxDays = 10,
                )
            }
        }

        fun node() = rule.onNodeWithTag("a11y-chart").fetchSemanticsNode()
        val first = node()
        val actions = first.config[SemanticsActions.CustomActions]
        assertEquals(2, actions.size)
        assertTrue(first.config[SemanticsProperties.StateDescription].contains("day-24"))

        actions.first().action.invoke()
        rule.waitForIdle()
        assertTrue(node().config[SemanticsProperties.StateDescription].contains("day-23"))

        repeat(24) {
            node().config[SemanticsActions.CustomActions].first().action.invoke()
            rule.waitForIdle()
        }
        val earliest = node().config[SemanticsProperties.StateDescription]
        assertTrue(earliest.contains("day-0"))
        assertNotEquals(first.config[SemanticsProperties.StateDescription], earliest)
    }
}
