package app.frank.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.frank.R
import app.frank.nutrition.DailyValue
import app.frank.nutrition.TrendSmoothStrength
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.util.Locale

/**
 * Regression cover for the custom chart family: the pinned token constants, the
 * series palette derivation, and the public composables' structure/semantics with
 * fixed data. The drawing math (domain fitting, sampling) lives in private helpers
 * and is exercised through the rendered hosts.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h2000dp-xhdpi")
class NutritionChartsTest {

    @get:Rule
    val rule = createComposeRule()

    private val epochDay = LocalDate.of(2026, 3, 1).toEpochDay()

    private fun fmt(v: Double): String = String.format(Locale.ROOT, "%.1f", v)

    // Tokens

    @Test
    fun `chart tokens stay pinned`() {
        assertEquals(96, ChartTokens.TrendSamples)
        assertEquals(1, ChartTokens.RecordSeriesIndex)
        assertEquals(0.3f, ChartTokens.AreaFillAlpha, 0f)
        assertEquals(0.5f, ChartTokens.GuidelineAlpha, 0f)
        assertEquals(0.18, ChartTokens.YPadFraction, 0.0)
        assertEquals(3.dp, ChartTokens.LineWidth)
        assertEquals(2.dp, ChartTokens.TargetLineWidth)
        assertEquals(6.dp, ChartTokens.DashLength)
        assertEquals(8.dp, ChartTokens.DotSize)
        assertEquals(11.dp, ChartTokens.LatestDotSize)
        assertEquals(2.dp, ChartTokens.PointStroke)
        assertEquals(8.dp, ChartTokens.PointSpacing)
        assertEquals(1.dp, ChartTokens.GuidelineWidth)
    }

    @Test
    fun `a far reference is excluded from the plot range`() {
        val near = chartDomain(listOf(1.0, 2.0), listOf(2.5))
        assertEquals(true, near.referenceVisible)
        val far = chartDomain(listOf(1.0, 2.0), listOf(10.0))
        assertEquals(false, far.referenceVisible)
        assertEquals(true, far.max < 10.0)
    }

    @Test
    fun `trend direction follows the epsilon`() {
        assertEquals(R.string.chart_desc_direction_up, trendDirectionRes(1.0, 3.0, 0.5))
        assertEquals(R.string.chart_desc_direction_down, trendDirectionRes(3.0, 1.0, 0.5))
        assertEquals(R.string.chart_desc_direction_flat, trendDirectionRes(1.0, 1.2, 0.5))
    }

    // Palette

    @Test
    fun `the series palette maps scheme roles and keeps seed identity`() {
        var light: NutritionSeries? = null
        var dark: NutritionSeries? = null
        rule.setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = Color(0xFF6750A4),
                    tertiary = Color(0xFF7D5260),
                    error = Color(0xFFB3261E),
                ),
            ) { light = nutritionSeries() }
            MaterialTheme(colorScheme = darkColorScheme()) { dark = nutritionSeries() }
            Box(Modifier.size(1.dp))
        }
        rule.waitForIdle()

        val l = light!!
        assertEquals(Color(0xFF7D5260), l.protein)
        assertEquals(Color(0xFFB3261E), l.over)
        // Fixed name-matching seeds render exactly as authored regardless of the
        // scheme's primary, so the warm family can't collapse into shades of red.
        assertEquals(Color(0xFFA34A00), l.calories)
        assertEquals(Color(0xFF8A7000), l.carbs)
        assertEquals(Color(0xFF7B54A6), l.fat)
        assertEquals(Color(0xFF2E7D32), l.fiber)
        assertEquals(Color(0xFFC2185B), l.sugar)
        assertEquals(Color(0xFF6F4E37), l.caffeine)
        assertEquals(Color(0xFF1E6AB8), l.water)
        // Seeds stay opaque and never collide with protein or the over-limit red.
        val seeds = listOf(l.calories, l.carbs, l.fat, l.fiber, l.sugar, l.caffeine, l.water)
        seeds.forEach {
            assertEquals(1f, it.alpha, 0.001f)
            assertNotEquals(l.protein, it)
            assertNotEquals(l.over, it)
        }
        assertEquals(7, seeds.toSet().size)
        // The dark variant re-seeds from the dark palette.
        assertNotEquals(l.carbs, dark!!.carbs)
        assertNotEquals(l.calories, dark.calories)
    }

    // Calorie ring

    @Test
    fun `the calorie ring shows both center texts and the merged description`() {
        rule.setContent {
            MaterialTheme {
                CalorieRing(
                    progress = 0.5f,
                    centerTop = "1200",
                    centerBottom = "of 2400",
                    color = Color.Blue,
                    contentDescription = "Calories, 50 percent of goal",
                )
            }
        }
        rule.onNodeWithContentDescription("Calories, 50 percent of goal")
            .assertExists()
            .assertTextContains("1200")
            .assertTextContains("of 2400")
    }

    @Test
    fun `the calorie ring hides a blank bottom line and survives over-goal progress`() {
        rule.setContent {
            MaterialTheme {
                CalorieRing(
                    progress = 1.4f, // clamped without inferring an error state
                    centerTop = "3000",
                    centerBottom = "",
                    color = Color.Blue,
                    contentDescription = "Calories, over goal",
                )
            }
        }
        rule.onNodeWithContentDescription("Calories, over goal")
            .assertExists()
            .assertTextEquals("3000")
    }

    // Macro bar

    @Test
    fun `the macro bar renders its three lines, state description and click`() {
        var clicks = 0
        rule.setContent {
            MaterialTheme {
                MacroBar(
                    label = "Protein",
                    valueText = "80 g",
                    caption = "of 160 g",
                    progress = 0.5f,
                    color = Color.Magenta,
                    onClick = { clicks++ },
                    onClickLabel = "Show protein detail",
                    stateDescription = "50 percent of goal",
                )
            }
        }
        rule.onNodeWithText("Protein")
            .assertExists()
            .assertTextEquals("Protein", "80 g", "of 160 g")
        rule.onNode(
            SemanticsMatcher.expectValue(
                SemanticsProperties.StateDescription,
                "50 percent of goal"
            )
        )
            .assertExists()
        rule.onNodeWithText("Protein").performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun `the macro bar drops the caption line when blank and renders the wavy track`() {
        rule.setContent {
            MaterialTheme {
                MacroBar(
                    label = "Water",
                    valueText = "1.2 l",
                    caption = "",
                    progress = 0.6f,
                    color = Color.Cyan,
                    wavy = true,
                )
            }
        }
        rule.onNodeWithText("Water")
            .assertExists()
            .assertTextEquals("Water", "1.2 l")
    }

    // Macro cell

    @Test
    fun `the macro cell renders its texts and fires the click`() {
        var clicks = 0
        rule.setContent {
            MaterialTheme {
                MacroCell(
                    label = "Carbs",
                    valueText = "210 g",
                    caption = "of 300 g",
                    progress = 0.7f,
                    color = Color.Yellow,
                    onClick = { clicks++ },
                )
            }
        }
        rule.onNodeWithText("Carbs")
            .assertExists()
            .assertTextEquals("Carbs", "210 g", "of 300 g")
        rule.onNodeWithText("Carbs").performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun `the macro cell without a caption skips the caption and track`() {
        rule.setContent {
            MaterialTheme {
                MacroCell(
                    label = "Fat",
                    valueText = "55 g",
                    caption = "",
                    progress = 0.9f,
                    color = Color.Red,
                )
            }
        }
        rule.onNodeWithText("Fat")
            .assertExists()
            .assertTextEquals("Fat", "55 g")
    }

    // Daily area chart

    @Test
    fun `the daily area chart renders nothing without values`() {
        rule.setContent {
            MaterialTheme {
                DailyAreaChart(
                    values = persistentListOf(),
                    goal = 2000f,
                    color = Color.Blue,
                    contentDescription = "should not render",
                )
            }
        }
        rule.onNodeWithContentDescription("should not render").assertDoesNotExist()
    }

    @Test
    fun `the daily area chart renders the description without axis labels`() {
        rule.setContent {
            MaterialTheme {
                DailyAreaChart(
                    values = listOf(1800f, 2100f, 1950f).toImmutableList(),
                    goal = 2000f,
                    color = Color.Blue,
                    contentDescription = "Daily calories",
                )
            }
        }
        rule.onNodeWithContentDescription("Daily calories").assertExists()
        rule.onNodeWithText("1800").assertDoesNotExist()
        rule.onNodeWithText("2100").assertDoesNotExist()
    }

    @Test
    fun `a single-value area chart renders nothing`() {
        rule.setContent {
            MaterialTheme {
                DailyAreaChart(
                    values = listOf(1800f).toImmutableList(),
                    goal = 2000f,
                    color = Color.Blue,
                    contentDescription = "Single point",
                )
            }
        }
        rule.onNodeWithContentDescription("Single point").assertDoesNotExist()
    }

    // Trend chart

    private val trendValues = listOf(
        DailyValue(epochDay, 72_000.0),
        DailyValue(epochDay + 1, 71_500.0),
        DailyValue(epochDay + 2, 71_000.0),
    ).toImmutableList()

    /** One dot per daily value, mid-day — what `chartRecords` produces for a series
     *  with a single record per day. */
    private fun recordsOf(values: List<DailyValue>): List<RecordPoint> =
        values.map { RecordPoint(it.day + 0.5, it.value) }

    @Test
    fun `the trend chart renders nothing without values`() {
        rule.setContent {
            MaterialTheme {
                TrendChart(
                    values = persistentListOf(),
                    records = emptyList(),
                    strength = TrendSmoothStrength.MEDIUM,
                    toDisplay = { it },
                    formatDisplay = ::fmt,
                    formatDate = { it.toString() },
                    target = null,
                    ramp = null,
                    color = Color.Blue,
                    tag = "trend",
                    contentDescription = "should not render",
                )
            }
        }
        rule.onNodeWithTag("trend-chart").assertDoesNotExist()
        rule.onNodeWithContentDescription("should not render").assertDoesNotExist()
    }

    @Test
    fun `the trend chart has no raw or smoothed toggle`() {
        rule.setContent {
            MaterialTheme {
                TrendChart(
                    values = trendValues,
                    records = recordsOf(trendValues),
                    strength = TrendSmoothStrength.MEDIUM,
                    toDisplay = { it },
                    formatDisplay = ::fmt,
                    formatDate = { it.toString() },
                    target = null,
                    ramp = null,
                    color = Color.Blue,
                    tag = "trend",
                )
            }
        }
        rule.onNodeWithTag("trend-raw-toggle").assertDoesNotExist()
        rule.onNodeWithTag("trend-smooth-toggle").assertDoesNotExist()
    }

    @Test
    fun `the trend chart renders the tagged host with its description`() {
        rule.setContent {
            MaterialTheme {
                TrendChart(
                    values = trendValues,
                    records = recordsOf(trendValues),
                    strength = TrendSmoothStrength.MEDIUM,
                    toDisplay = { it },
                    formatDisplay = ::fmt,
                    formatDate = { it.toString() },
                    target = null,
                    ramp = null,
                    color = Color.Blue,
                    tag = "trend",
                    contentDescription = "Weight trend",
                )
            }
        }
        rule.onNodeWithTag("trend-chart").assertExists()
        rule.onNodeWithContentDescription("Weight trend").assertExists()
    }

    @Test
    fun `the trend chart survives target, ramp and a long history`() {
        // Exercises the domain-fitting, sampling, forecast and ramp-clamping paths.
        rule.setContent {
            MaterialTheme {
                TrendChart(
                    values = trendValues,
                    records = recordsOf(trendValues),
                    strength = TrendSmoothStrength.STRONG,
                    toDisplay = { it / 1000.0 },
                    formatDisplay = ::fmt,
                    formatDate = { it.toString() },
                    target = 69_000.0,
                    ramp = DailyValue(epochDay, 72_000.0) to DailyValue(epochDay + 40, 68_000.0),
                    color = Color.Blue,
                    tag = "ramp",
                    contentDescription = "Ramp trend",
                )
                TrendChart(
                    values = trendValues,
                    records = recordsOf(trendValues),
                    strength = TrendSmoothStrength.NONE,
                    toDisplay = { it },
                    formatDisplay = ::fmt,
                    formatDate = { it.toString() },
                    target = 70_000.0,
                    ramp = null,
                    color = Color.Green,
                    tag = "anchor",
                )
                TrendChart(
                    // A dense history beyond the sampled window (span > TrendSamples):
                    // sampling must stay on integer days — a fractional step (207/96)
                    // used to crash Vico with "x-values are too precise".
                    values = (0..207L).map { DailyValue(epochDay + it, 70_000.0 + it * 10) }
                        .toImmutableList(),
                    records = (0..207L).map {
                        RecordPoint(
                            epochDay + it + 0.5,
                            70_000.0 + it * 10
                        )
                    },
                    strength = TrendSmoothStrength.SOFT,
                    toDisplay = { it },
                    formatDisplay = ::fmt,
                    formatDate = { it.toString() },
                    target = null,
                    ramp = null,
                    color = Color.Red,
                    tag = "long",
                )
            }
        }
        rule.onNodeWithTag("ramp-chart").assertExists()
        rule.onNodeWithContentDescription("Ramp trend").assertExists()
        rule.onNodeWithTag("anchor-chart").assertExists()
        rule.onNodeWithTag("long-chart").assertExists()
    }

    @Test
    fun `a single-record trend chart renders nothing`() {
        val single = listOf(DailyValue(epochDay, 72_000.0))
        rule.setContent {
            MaterialTheme {
                TrendChart(
                    values = single.toImmutableList(),
                    records = recordsOf(single),
                    strength = TrendSmoothStrength.MEDIUM,
                    toDisplay = { it },
                    formatDisplay = ::fmt,
                    formatDate = { it.toString() },
                    target = 70_000.0,
                    ramp = null,
                    color = Color.Blue,
                    tag = "single",
                )
            }
        }
        rule.onNodeWithTag("single-chart").assertDoesNotExist()
    }

    @Test
    fun `same-day records plot as separate fractional-day dots`() {
        val day = epochDay + 10
        rule.setContent {
            MaterialTheme {
                TrendChart(
                    values = listOf(
                        DailyValue(day, 70_500.0),
                        DailyValue(day + 1, 71_200.0)
                    ).toImmutableList(),
                    records = listOf(
                        RecordPoint(day + 0.25, 70_000.0),
                        RecordPoint(day + 0.5, 70_500.0),
                        RecordPoint(day + 0.75, 71_000.0),
                    ),
                    strength = TrendSmoothStrength.MEDIUM,
                    toDisplay = { it },
                    formatDisplay = ::fmt,
                    formatDate = { it.toString() },
                    target = null,
                    ramp = null,
                    color = Color.Blue,
                    tag = "sameday",
                )
            }
        }
        rule.onNodeWithTag("sameday-chart").assertExists()
    }

    @Test
    fun `daily columns keep a zero baseline and pad only the maximum`() {
        val (min, max) = dailyColumnYDomain(listOf(0.0, 1800.0, 2200.0))
        assertEquals(0.0, min, 0.0)
        assertEquals(2420.0, max, 1e-9)
    }
}
