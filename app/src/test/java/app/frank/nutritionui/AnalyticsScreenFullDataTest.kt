package app.frank.nutritionui

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.health.HealthProfileRepository
import app.frank.health.Sex
import app.frank.nutrition.MetricKind
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.TestRepos
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Full-data render of the analytics screen. Regression guard: macro captions with a
 * protein goal used to pass a pre-formatted percent string into a `%2$d` placeholder
 * (IllegalFormatConversionException — the on-device analytics crash). Runs in the ru
 * locale so the localized format strings are exercised too.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "ru-rRU-w360dp-h800dp-xhdpi")
class AnalyticsScreenFullDataTest {

    @get:Rule
    val rule = createComposeRule()

    private fun daysAgoIso(zone: java.time.ZoneId, days: Long): String =
        LocalDate.now(zone).minusDays(days).atTime(12, 0).toInstant(ZoneOffset.UTC).toString()

    @Test
    fun `macro captions with goals render without crashing`() {
        val repo = TestRepos.nutrition()
        val profileRepo = HealthProfileRepository(TestStores.health(TestDb.inMemory()))
        val zone = repo.zone()
        repo.setGoals {
            it.copy(
                dailyCalories = 2000.0,
                dailyProteinG = 120.0,
                dailyCarbsG = 250.0,
                dailyFatG = 60.0
            )
        }
        for (d in 0 until 30) {
            val iso = daysAgoIso(zone, d.toLong())
            repo.logMeal(
                NutritionRepository.MealFields(
                    description = "Приём $d",
                    mealType = if (d % 2 == 0) "lunch" else "dinner",
                    calories = 1500.0 + d,
                    proteinG = 90.0,
                    carbsG = 150.0,
                    fatG = 50.0,
                    fiberG = 20.0,
                    sugarG = 10.0,
                    caffeineMg = 80.0,
                    notes = null,
                ),
                iso, "",
            )
            repo.logWater(800, iso)
            repo.logWeight(160000.0 - d * 100.0, iso)
            repo.logMeasurement(MetricKind.WAIST, 900.0 + d, iso)
            repo.logMeasurement(MetricKind.HIP, 1000.0 + d, iso)
            repo.logMeasurement(MetricKind.BODY_FAT, 200.0 + d, iso)
            repo.logMeasurement(MetricKind.SLEEP_MINUTES, 420.0 + d, iso)
            repo.logMeasurement(MetricKind.STEPS, 8000.0 + d * 10, iso)
        }
        profileRepo.update { it.copy(heightCm = 180f, sex = Sex.MALE) }

        rule.setContent {
            AnalyticsScreen(onBack = {}, repo = repo, profileRepo = profileRepo)
        }
        rule.waitForIdle()
        rule.waitForIdle()

        rule.onNodeWithTag("analytics-energy-panel").assertExists()
        rule.onNodeWithTag("analytics-average").assertExists()
        rule.onNodeWithText("Белки").assertExists()
    }
}
