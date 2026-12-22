package app.frank.ui

import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.chat.EmptyChatState
import app.frank.health.HealthContent
import app.frank.health.HealthUiState
import app.frank.nutrition.DayTotals
import app.frank.nutrition.NutritionGoals
import app.frank.nutrition.NutritionSettings
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Android allows font scale up to 200%. These screens are the ones where a
 *  keyboard, a long form and one-line rows compete for height. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
@OptIn(ExperimentalTestApi::class)
class LargeFontUiTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `health home keeps the water row reachable at 200 percent`() {
        rule.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(2f)) {
                FrankTheme {
                    HealthContent(
                        state = HealthUiState(
                            goals = NutritionGoals(dailyCalories = 2200.0, dailyWaterMl = 2000),
                            settings = NutritionSettings(waterTrackingEnabled = true),
                            todayTotals = DayTotals(calories = 1450.0),
                            todayMealCount = 3,
                            todayWaterMl = 1200,
                        ),
                        onOpenProfile = {},
                        onOpenGoals = {},
                        onOpenMeasurements = {},
                        onOpenNutrition = {},
                        onOpenAnalytics = {},
                    )
                }
            }
        }
        rule.onNodeWithTag("healthWaterRow").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `health dashboard tiles remain reachable at 200 percent`() {
        rule.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(2f)) {
                FrankTheme {
                    HealthContent(
                        state = HealthUiState(
                            goals = NutritionGoals(dailyCalories = 2200.0),
                            todayTotals = DayTotals(calories = 1450.0),
                            todayMealCount = 3,
                        ),
                        onOpenProfile = {},
                        onOpenGoals = {},
                        onOpenMeasurements = {},
                        onOpenNutrition = {},
                        onOpenAnalytics = {},
                    )
                }
            }
        }
        rule.onNodeWithTag("health-profile-row").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("health-measurements-row").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("health-menu-plan-row").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `empty chat suggestions remain reachable at 200 percent`() {
        rule.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(2f)) {
                FrankTheme {
                    EmptyChatState(onSuggestion = {}, onPickPhoto = {})
                }
            }
        }
        rule.onNodeWithTag("suggestionButton2").performScrollTo().assertIsDisplayed()
    }
}
