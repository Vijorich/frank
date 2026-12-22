package app.frank.nutritionui

import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.nutrition.DisplayUnits
import app.frank.nutrition.GoalsAdvice
import app.frank.nutrition.MeasurementCatalog
import app.frank.nutrition.MetricKind
import app.frank.nutrition.NutritionGoals
import app.frank.nutrition.TdeeBreakdown
import app.frank.nutrition.TdeeMethod
import app.frank.nutrition.UnitLabels
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.ZoneOffset
import java.util.Locale

/**
 * Signed figures print one sign across the UI: U+2212 for a negative value and no
 * sign at all when the value rounds to the display's own zero. The sign used to be
 * taken from the raw number while the magnitude was rounded, so a delta under the
 * display step read `−0.0 kg` / `−0 cm` / `−0 kg`.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SignedDeltaTextTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `a weight delta that rounds to zero prints an unsigned zero`() {
        var text = ""
        rule.setContent {
            text = formatSignedWeight(grams = -40.0, unit = "kg", locale = Locale.US)
        }
        rule.runOnIdle { assertEquals("0.0 kg", text) }
    }

    @Test
    fun `a measurement change that rounds to zero prints an unsigned zero`() {
        var text = ""
        rule.setContent {
            text = formatSignedMeasurement(
                spec = MeasurementCatalog.spec(MetricKind.WAIST),
                // A sub-millimetre change is under the tenth-of-a-centimetre display.
                canonical = -0.04,
                units = DisplayUnits("cm", "kg"),
                locale = Locale.US,
                labels = UnitLabels.English,
            )
        }
        rule.runOnIdle { assertEquals("0 cm", text) }
    }

    @Test
    fun `a weekly trend that rounds to zero prints an unsigned zero`() {
        val state = AnalyticsUiState(
            zone = ZoneOffset.UTC,
            today = "2026-12-13",
            startDate = "2026-11-14",
            dateFormat = null,
            weekStartPref = null,
            weightUnit = "kg",
            lengthUnitPref = "cm",
            enabledKinds = emptySet(),
            buckets = emptyList(),
            goals = NutritionGoals(),
            calorieGoal = 2000.0,
            calorieDays = 7,
            avgKcal = 1800,
            macroAverages = WindowMacroAverages(0.0, 0.0, 0.0, false, false, false),
            correlations = emptyList(),
            weight = emptyList(),
            measurements = emptyList(),
            hasAnyData = true,
            expenditure = TdeeBreakdown(
                formulaKcal = null,
                adaptiveKcal = 2400.0,
                adaptiveDays = 21,
                // About -0.2 kcal/day: the display value is -0.0 kg/week.
                adaptiveWeeklyChangeKg = -0.03,
                wearableKcal = null,
                wearableDays = 0,
                blendedKcal = 2400.0,
                method = TdeeMethod.ADAPTIVE,
            ),
        )
        rule.setContent {
            AnalyticsContent(
                state = state,
                onShareText = { _, _ -> },
                onShareDigest = {},
                onBack = {},
            )
        }
        rule.onNodeWithTag("exp-weekly").assertTextEquals("Weight trend: 0 kg/week")
    }

    @Test
    fun `the goals advice prints a loss with the typographic minus`() {
        rule.setContent {
            GoalsAdviceCard(
                advice = GoalsAdvice.Recalibrate(weightChangeKg = -2.34, weeksSinceSet = 4),
                weightUnit = "kg",
                onApply = {},
                onDismiss = {},
            )
        }
        rule.onNodeWithText("\u22122.3 kg", substring = true).assertExists()
        rule.onNodeWithText("-2.3 kg", substring = true).assertDoesNotExist()
    }

    @Test
    fun `a goals advice change that rounds to zero prints no sign`() {
        rule.setContent {
            GoalsAdviceCard(
                advice = GoalsAdvice.Recalibrate(weightChangeKg = -0.04, weeksSinceSet = 4),
                weightUnit = "kg",
                onApply = {},
                onDismiss = {},
            )
        }
        rule.onNodeWithText("changed by 0 kg", substring = true).assertExists()
        rule.onNodeWithText("\u22120 kg", substring = true).assertDoesNotExist()
    }
}
