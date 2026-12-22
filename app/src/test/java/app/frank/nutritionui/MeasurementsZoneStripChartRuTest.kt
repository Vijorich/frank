package app.frank.nutritionui

import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.awaitTag
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.health.HealthProfileRepository
import app.frank.nutrition.MetricKind
import app.frank.nutrition.TestRepos
import app.frank.openMetricPane
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "ru-rRU-w360dp-h640dp-xhdpi")
class MeasurementsZoneStripChartRuTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `zone strip composes in Russian at 360x640`() {
        val repo = TestRepos.nutrition()
        repo.updateSettings { it.copy(lengthUnit = "cm") }
        repo.logWeight(75_500.0, "2026-08-20T08:00:00Z")
        repo.logMeasurement(MetricKind.WAIST, 900.0, "2026-08-20T08:00:00Z")
        repo.setMetricEnabled(MetricKind.WAIST, true)
        val profileRepo = HealthProfileRepository(TestStores.health(TestDb.inMemory()))
        profileRepo.update { it.copy(heightCm = 175f) }
        rule.setContent {
            MeasurementsScreen(onBack = {}, deps = MeasurementsScreenDeps(repo, profileRepo))
        }
        rule.waitForIdle()

        rule.openMetricPane("metric-chip-WAIST")
        rule.awaitTag("zone-strip-WAIST")
        rule.onNodeWithTag("zone-strip-WAIST").assertExists()
        rule.onNodeWithTag("zone-status-WAIST").assertTextEquals("Талия/рост выше нормы")
    }

    @Test
    fun `the sleep strip reads the norm in Russian`() {
        val repo = TestRepos.nutrition()
        repo.logMeasurement(MetricKind.SLEEP_MINUTES, 450.0, "2026-08-20T08:00:00Z")
        repo.setMetricEnabled(MetricKind.SLEEP_MINUTES, true)
        val profileRepo = HealthProfileRepository(TestStores.health(TestDb.inMemory()))
        rule.setContent {
            MeasurementsScreen(onBack = {}, deps = MeasurementsScreenDeps(repo, profileRepo))
        }
        rule.waitForIdle()

        rule.openMetricPane("metric-chip-SLEEP_MINUTES")
        rule.awaitTag("zone-strip-SLEEP_MINUTES")
        rule.onNodeWithTag("zone-value-SLEEP_MINUTES").assertTextEquals("Норма: 7–9 ч")
        rule.onNodeWithTag("zone-status-SLEEP_MINUTES").assertTextEquals("В норме")
    }
}
