package app.frank.nutritionui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.nutrition.GoalLimit
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.TrendSmoothStrength
import app.frank.nutrition.TestRepos
import app.frank.settings.DiarySettingsSection
import app.frank.ui.FrankTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w400dp-h1200dp")
class NutritionSettingsScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private fun repo(): NutritionRepository {
        return TestRepos.nutrition()
    }

    private fun setScreen(repo: NutritionRepository) {
        rule.setContent {
            FrankTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    DiarySettingsSection(repo = repo)
                }
            }
        }
    }

    @Test
    fun `water tracking defaults off and the toggle persists it`() {
        val repo = repo()
        setScreen(repo)

        rule.onNodeWithTag("water-tracking-row").assertExists()
        rule.onNodeWithText("Water tracking").assertExists()
        assertEquals(false, repo.settings.value.waterTrackingEnabled)

        rule.onNodeWithTag("water-tracking-row").performScrollTo()
        rule.onNodeWithTag("water-tracking-row").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { repo.settings.value.waterTrackingEnabled }
        assertEquals(true, repo.settings.value.waterTrackingEnabled)
    }

    @Test
    fun `trend smoothing defaults to medium and updates from the dropdown`() {
        val repo = repo()
        setScreen(repo)

        rule.onNodeWithTag("trend-smoothing-row").assertExists()
        rule.onNodeWithText("Chart smoothing").assertExists()
        rule.onNodeWithText("Medium").assertExists()

        rule.onNodeWithTag("trend-smoothing-row").performScrollTo()
        rule.onNodeWithTag("trend-smoothing-row").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText("Strong").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Strong").performClick()

        assertEquals("strong", repo.settings.value.trendSmoothing)
        assertEquals(
            TrendSmoothStrength.STRONG,
            TrendSmoothStrength.fromSetting(repo.settings.value.trendSmoothing)
        )
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText("Strong").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `trend smoothing none stores the none key`() {
        val repo = repo()
        setScreen(repo)
        rule.onNodeWithTag("trend-smoothing-row").performScrollTo()
        rule.onNodeWithTag("trend-smoothing-row").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText("None").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("None").performClick()
        assertEquals("none", repo.settings.value.trendSmoothing)
    }

    @Test
    fun `weight precision defaults to coarse and updates from the dropdown`() {
        val repo = repo()
        setScreen(repo)

        rule.onNodeWithTag("weight-precision-row").assertExists()
        rule.onNodeWithText("Weight precision").assertExists()
        rule.onNodeWithText("1 decimal place").assertExists()

        rule.onNodeWithTag("weight-precision-row").performScrollTo()
        rule.onNodeWithTag("weight-precision-row").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText("0.05").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("0.05").performClick()

        assertEquals(0.05, repo.settings.value.weightPrecision!!, 0.0)
    }

    @Test
    fun `weight precision coarse stores null as the default`() {
        val repo = repo()
        repo.updateSettings { it.copy(weightPrecision = 0.05) }
        setScreen(repo)

        rule.onNodeWithTag("weight-precision-row").performScrollTo()
        rule.onNodeWithTag("weight-precision-row").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText("0.1").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("0.1").performClick()

        assertEquals(null, repo.settings.value.weightPrecision)
    }

    @Test
    fun `weight unit defaults to kilograms and updates from the dropdown`() {
        val repo = repo()
        setScreen(repo)

        rule.onNodeWithTag("weight-unit-row").assertExists()
        rule.onNodeWithText("Weight unit").assertExists()
        rule.onNodeWithText("Kilograms").assertExists()

        rule.onNodeWithTag("weight-unit-row").performScrollTo()
        rule.onNodeWithTag("weight-unit-row").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText("Pounds").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Pounds").performClick()

        assertEquals("lb", repo.settings.value.weightUnit)
    }

    @Test
    fun `height precision defaults to whole and updates from the dropdown`() {
        val repo = repo()
        setScreen(repo)

        rule.onNodeWithTag("height-precision-row").assertExists()
        rule.onNodeWithText("Height precision").assertExists()
        rule.onNodeWithText("Whole number").assertExists()
        assertEquals(null, repo.settings.value.heightPrecision)

        rule.onNodeWithTag("height-precision-row").performScrollTo()
        rule.onNodeWithTag("height-precision-row").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText("0.5").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("0.5").performClick()

        assertEquals(0.5, repo.settings.value.heightPrecision!!, 0.0)
    }

    @Test
    fun `height precision whole stores null as the default`() {
        val repo = repo()
        repo.updateSettings { it.copy(heightPrecision = 0.5) }
        setScreen(repo)

        rule.onNodeWithTag("height-precision-row").performScrollTo()
        rule.onNodeWithTag("height-precision-row").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText("1").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("1").performClick()

        assertEquals(null, repo.settings.value.heightPrecision)
    }

    @Test
    fun `calculation method settings are not shown`() {
        setScreen(repo())

        rule.onNodeWithText("Calculation method").assertDoesNotExist()
        rule.onNodeWithTag("calc-bmr-method").assertDoesNotExist()
        rule.onNodeWithTag("calc-protein-basis").assertDoesNotExist()
        rule.onNodeWithTag("calc-water-formula").assertDoesNotExist()
    }

    @Test
    fun `calories are a hard ceiling by default`() {
        val repo = repo()
        repo.setGoals { it.copy(dailyCalories = 2_000.0) }
        setScreen(repo)

        rule.onNodeWithTag("hard-ceiling-CALORIES").performScrollTo().assertIsOn()
    }

    @Test
    fun `hard ceiling toggles persist to goals`() {
        val repo = repo()
        repo.setGoals { it.copy(dailySugarG = 25.0) }
        setScreen(repo)

        rule.onNodeWithTag("hard-ceiling-SUGAR").performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            GoalLimit.SUGAR in repo.goals.value.hardCeilings
        }

        rule.onNodeWithTag("hard-ceiling-SUGAR").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            GoalLimit.SUGAR !in repo.goals.value.hardCeilings
        }
    }

    @Test
    fun `a ceiling without a stored limit stays disabled`() {
        val repo = repo()
        setScreen(repo)

        rule.onNodeWithTag("hard-ceiling-CALORIES").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithTag("hard-ceiling-SODIUM").assertIsNotEnabled()
    }
}
