package app.frank.nutritionui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.health.HealthProfileRepository
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.TestRepos
import app.frank.ui.ChartTokens
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneOffset

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AnalyticsScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private fun deps(): Pair<NutritionRepository, HealthProfileRepository> {
        return TestRepos.nutrition() to HealthProfileRepository(
            TestStores.health(TestDb.inMemory())
        )
    }

    private fun daysAgoIso(zone: java.time.ZoneId, days: Long): String =
        LocalDate.now(zone).minusDays(days).atTime(12, 0).toInstant(ZoneOffset.UTC).toString()

    private fun averageContains(color: Int): Boolean {
        val bitmap = rule.onNodeWithTag("analytics-average").captureToImage().asAndroidBitmap()
        for (x in 0 until bitmap.width) {
            for (y in 0 until bitmap.height) {
                if (bitmap.getPixel(x, y) == color) return true
            }
        }
        return false
    }

    private fun logMeal(
        repo: NutritionRepository,
        calories: Double,
        protein: Double?,
        carbs: Double?,
        fat: Double?,
        daysAgo: Long = 1,
    ) {
        repo.logMeal(
            NutritionRepository.MealFields(
                description = "Dinner",
                mealType = "dinner",
                calories = calories,
                proteinG = protein,
                carbsG = carbs,
                fatG = fat,
                fiberG = null,
                sugarG = null,
                caffeineMg = null,
                notes = null,
            ),
            daysAgoIso(repo.zone(), daysAgo),
            "",
        )
    }

    /** A meal record without calories: counts toward the two-record gate, adds no
     *  calorie point to the day it lands on. Logged at its own hour so it never
     *  dedups against a meal logged at 12:00 (the log key is the ISO timestamp). */
    private fun logNoCalorieMeal(repo: NutritionRepository, daysAgo: Long = 1) {
        val iso = LocalDate.now(repo.zone()).minusDays(daysAgo)
            .atTime(18, 0).toInstant(ZoneOffset.UTC).toString()
        repo.logMeal(
            NutritionRepository.MealFields(
                description = "Tea",
                mealType = "snack",
                calories = null,
                proteinG = null,
                carbsG = null,
                fatG = null,
                fiberG = null,
                sugarG = null,
                caffeineMg = null,
                notes = null,
            ),
            iso,
            "",
        )
    }

    @Test
    fun `energy plate shows the window hero with goal, chart and macros`() {
        val (repo, profileRepo) = deps()
        repo.setGoals { it.copy(dailyCalories = 2000.0) }
        // Two logged days: the calorie chart needs at least two points to be a trend.
        for (daysAgo in listOf(3L, 1L)) {
            repo.logMeal(
                NutritionRepository.MealFields(
                    description = "Dinner",
                    mealType = "dinner",
                    calories = 1500.0,
                    proteinG = 100.0,
                    carbsG = 150.0,
                    fatG = 50.0,
                    fiberG = null,
                    sugarG = null,
                    caffeineMg = null,
                    notes = null,
                ),
                daysAgoIso(repo.zone(), daysAgo), "",
            )
        }
        rule.setContent {
            AnalyticsScreen(onBack = {}, repo = repo, profileRepo = profileRepo)
        }
        rule.waitForIdle()

        rule.onNodeWithTag("analytics-energy-panel").assertExists()
        rule.onNodeWithTag("analytics-hero").assertExists()
        rule.onNodeWithTag("analytics-average").assertTextEquals("1500")
        rule.onNodeWithText("Average per logged day").assertExists()
        rule.onNodeWithText("500 of 2000 left").assertExists()
        rule.onNodeWithText("Days with calories").assertExists()
        rule.onNodeWithText("Protein").assertExists()
        rule.onNodeWithText("100 g").assertExists()
        rule.onNodeWithContentDescription("Calorie trend", substring = true).assertExists()
        rule.onNodeWithTag("analytics-chart-range").assertExists()
        val chartHeight = rule.onNodeWithTag("analytics-daily-chart").fetchSemanticsNode().boundsInRoot.height
        val expectedHeight = with(rule.density) { ChartTokens.AreaChartHeight.toPx() }
        assertEquals("summary chart inherited detail-plot height", expectedHeight, chartHeight, 0.5f)
    }

    @Test
    fun `calorie average follows the default hard ceiling and an explicit opt out`() {
        val (repo, profileRepo) = deps()
        repo.setGoals { it.copy(dailyCalories = 2000.0) }
        // Two records (the gate) over two days, identical calories: the average
        // the color follows stays 2400 either way.
        logMeal(repo, calories = 2400.0, protein = null, carbs = null, fat = null, daysAgo = 1)
        logMeal(repo, calories = 2400.0, protein = null, carbs = null, fat = null, daysAgo = 0)
        rule.setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    error = Color.Red,
                    onSurface = Color.Black,
                ),
            ) {
                AnalyticsScreen(
                    onBack = {},
                    repo = repo,
                    profileRepo = profileRepo,
                )
            }
        }
        rule.waitUntil(timeoutMillis = 5_000) { averageContains(android.graphics.Color.RED) }

        rule.runOnIdle {
            repo.setGoals { it.copy(hardCeilings = emptyList()) }
        }
        rule.waitUntil(timeoutMillis = 5_000) { !averageContains(android.graphics.Color.RED) }
    }

    @Test
    fun `macro averages exactly at minimum goals count as met`() {
        val (repo, profileRepo) = deps()
        repo.setGoals {
            it.copy(dailyProteinG = 100.0, dailyCarbsG = 150.0, dailyFatG = 50.0)
        }
        // Both logged days sit exactly at the minimums.
        logMeal(repo, calories = 1500.0, protein = 100.0, carbs = 150.0, fat = 50.0, daysAgo = 1)
        logMeal(repo, calories = 1500.0, protein = 100.0, carbs = 150.0, fat = 50.0, daysAgo = 0)
        rule.setContent {
            AnalyticsScreen(onBack = {}, repo = repo, profileRepo = profileRepo)
        }

        rule.onAllNodes(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Goal met")
        ).assertCountEquals(3)
    }

    @Test
    fun `absent macros show their goal and never a zero average`() {
        val (repo, profileRepo) = deps()
        repo.setGoals {
            it.copy(
                dailyCalories = 2000.0,
                dailyProteinG = 120.0,
                dailyCarbsG = 250.0,
                dailyFatG = 60.0,
            )
        }
        repo.logMeal(
            NutritionRepository.MealFields(
                description = "Chicken",
                mealType = "dinner",
                calories = 1500.0,
                proteinG = 100.0,
                carbsG = null,
                fatG = null,
                fiberG = null,
                sugarG = null,
                caffeineMg = null,
                notes = null,
            ),
            daysAgoIso(repo.zone(), 1), "",
        )
        // A second record on a later day keeps the protein days comparable
        // without introducing carbs or fat records.
        logMeal(repo, calories = 1500.0, protein = 100.0, carbs = null, fat = null, daysAgo = 0)
        rule.setContent {
            AnalyticsScreen(onBack = {}, repo = repo, profileRepo = profileRepo)
        }
        rule.waitForIdle()

        // Protein has a record: its average and goal stay numeric.
        rule.onNodeWithText("100 g").assertExists()
        // Carbs and fat have no record: no "0 g" anywhere, only their goals.
        rule.onNodeWithText("0 g").assertDoesNotExist()
        rule.onNodeWithText("Goal 250 g").assertExists()
        rule.onNodeWithText("Goal 60 g").assertExists()
    }

    @Test
    fun `a single logged calorie day shows the hint instead of the chart`() {
        val (repo, profileRepo) = deps()
        repo.setGoals { it.copy(dailyCalories = 2000.0) }
        // Two meal records pass the gate, but only one day carries calories: the
        // chart still refuses to call a single point a trend.
        logMeal(repo, calories = 1500.0, protein = 100.0, carbs = 150.0, fat = 50.0, daysAgo = 0)
        logNoCalorieMeal(repo, daysAgo = 0)
        rule.setContent {
            AnalyticsScreen(onBack = {}, repo = repo, profileRepo = profileRepo)
        }
        rule.waitForIdle()

        rule.onNodeWithTag("analytics-average").assertTextEquals("1500")
        rule.onNodeWithTag("analytics-chart-hint").assertExists()
        rule.onNodeWithText("Log one more day to see the calorie trend").assertExists()
        rule.onNodeWithContentDescription("Calorie trend", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("analytics-chart-range").assertDoesNotExist()
        rule.onNodeWithTag("analytics-chart-goal").assertDoesNotExist()
    }

    @Test
    fun `a water-only window shows the empty state, water is not a meal record`() {
        val (repo, profileRepo) = deps()
        // A water-only day is a logged day only for a tracking user, but the
        // analytics gate counts meals: without two meal records the screen has
        // nothing of its subject to show.
        repo.updateSettings { it.copy(waterTrackingEnabled = true) }
        repo.logWater(1500, daysAgoIso(repo.zone(), 1), "")
        rule.setContent {
            AnalyticsScreen(onBack = {}, repo = repo, profileRepo = profileRepo)
        }
        rule.waitForIdle()

        rule.onNodeWithText("Not enough data yet").assertExists()
        rule.onNodeWithTag("analytics-hero").assertDoesNotExist()
        rule.onNodeWithTag("analytics-energy-panel").assertDoesNotExist()
    }

    @Test
    fun `without data the screen shows only the empty state`() {
        val (repo, profileRepo) = deps()
        rule.setContent {
            AnalyticsScreen(onBack = {}, repo = repo, profileRepo = profileRepo)
        }
        rule.waitForIdle()

        rule.onNodeWithText("Not enough data yet").assertExists()
        rule.onNodeWithText("Log meals and water in the diary to see trends here").assertExists()
        rule.onNodeWithTag("analytics-hero").assertDoesNotExist()
        rule.onNodeWithTag("analytics-energy-panel").assertDoesNotExist()
    }

    @Test
    fun `narrative cards render expanded with no toggle and no panel title`() {
        val (repo, profileRepo) = deps()
        // Two records pass the gate; both land on one day, which is enough for
        // the window's narrative cards.
        logMeal(repo, calories = 1500.0, protein = 100.0, carbs = 150.0, fat = 50.0, daysAgo = 1)
        logMeal(repo, calories = 1500.0, protein = 100.0, carbs = 150.0, fat = 50.0, daysAgo = 0)
        rule.setContent {
            AnalyticsScreen(
                onBack = {},
                repo = repo,
                profileRepo = profileRepo,
            )
        }
        rule.waitForIdle()

        // Always expanded: the cards carry their own titles, the old "What
        // changed" wrapper and its toggle are gone.
        rule.onNodeWithTag("analytics-trends-card").assertExists()
        rule.onNodeWithTag("analytics-patterns-card").assertExists()
        rule.onNodeWithText("What changed").assertDoesNotExist()
        rule.onNodeWithTag("analytics-insights-toggle").assertDoesNotExist()
    }

    @Test
    fun `topbar share offers pdf trends patterns and digest`() {
        val (repo, profileRepo) = deps()
        rule.setContent {
            AnalyticsScreen(onBack = {}, repo = repo, profileRepo = profileRepo)
        }
        rule.waitForIdle()

        rule.onNodeWithTag("analyticsShare").performClick()
        rule.onNodeWithText("Export diary PDF").assertExists()
        rule.onNodeWithText("Trends").assertExists()
        rule.onNodeWithText("Patterns").assertExists()
        rule.onNodeWithText("Weekly digest").assertExists()

        // The PDF path opens the diary export dialog: the picker fields carry
        // bare labels, the canonical selector merges label and value.
        rule.onNodeWithTag("analytics-share-pdf").performClick()
        rule.onNodeWithText("From", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `correlations card is hidden without enough health connect data`() {
        val (repo, profileRepo) = deps()
        rule.setContent {
            AnalyticsScreen(onBack = {}, repo = repo, profileRepo = profileRepo)
        }
        rule.waitForIdle()

        rule.onNodeWithTag("correlationsSection").assertDoesNotExist()
    }

    @Test
    fun `correlations card appears when both series cover enough days`() {
        val (repo, profileRepo) = deps()
        val zone = repo.zone()
        val start = LocalDate.now(zone).minusDays(20)
        for (i in 0 until 20) {
            val day = start.plusDays(i.toLong())
            val iso = day.atTime(12, 0).atZone(zone).toInstant().toString()
            repo.logMeal(
                NutritionRepository.MealFields(
                    description = "Meal $i",
                    mealType = "lunch",
                    calories = (1800 + i * 40).toDouble(),
                    proteinG = null,
                    carbsG = null,
                    fatG = null,
                    fiberG = null,
                    sugarG = null,
                    caffeineMg = null,
                    notes = null,
                ),
                iso, "",
            )
            repo.logMeasurement(
                app.frank.nutrition.MetricKind.SLEEP_MINUTES,
                400.0 + i * 5,
                iso,
            )
        }
        rule.setContent {
            AnalyticsScreen(onBack = {}, repo = repo, profileRepo = profileRepo)
        }
        rule.waitForIdle()

        rule.onNodeWithTag("correlationsSection").assertExists()
        rule.onNodeWithTag("correlationRow-SLEEP_MINUTES").assertExists()
        rule.onNodeWithText("Correlation is not causation.").assertExists()
    }
}
