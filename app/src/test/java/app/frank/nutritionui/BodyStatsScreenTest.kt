package app.frank.nutritionui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.filter
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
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
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h2000dp-xhdpi")
class BodyStatsScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private class Fixture {
        val repo = TestRepos.nutrition()
        val profileRepo = HealthProfileRepository(TestStores.health(TestDb.inMemory()))
        val deps = MeasurementsScreenDeps(repo, profileRepo)
    }

    private fun seedWaistWeek(f: Fixture) {
        val zone = f.repo.zone()
        val today = LocalDate.now(zone)
        f.repo.logMeasurement(
            MetricKind.WAIST, 820.0,
            today.minusDays(7).atTime(12, 0).atZone(zone).toInstant().toString(),
        )
        f.repo.logMeasurement(
            MetricKind.WAIST, 800.0,
            today.atTime(12, 0).atZone(zone).toInstant().toString(),
        )
    }

    private fun assertTile(key: String, text: String) {
        rule.onNodeWithTag("stats-tile-$key").onChildren()
            .filter(hasText(text))
            .assertCountEquals(1)
    }

    /** The grid shows its four headline tiles and keeps the rest behind one
     *  expander; tests that assert on the tail open it first. */
    private fun expandStats(tag: String) {
        if (rule.onAllNodesWithTag("$tag-stats-toggle").fetchSemanticsNodes().isNotEmpty()) {
            rule.onNodeWithTag("$tag-stats-toggle").performScrollTo().performClick()
            rule.waitForIdle()
        }
    }

    @Test
    fun `tiles show the latest reading, deltas, extremes, median and streak`() {
        val f = Fixture()
        f.repo.updateSettings { it.copy(lengthUnit = "cm", trendSmoothing = "none") }
        f.repo.setMetricEnabled(MetricKind.WAIST, true)
        seedWaistWeek(f)
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }
        rule.waitForIdle()

        rule.openMetricPane("metric-chip-WAIST")
        rule.waitForIdle()
        expandStats("body-stats-WAIST")

        rule.onNodeWithText("Statistics").assertExists()
        rule.onNodeWithTag("metric-summary-WAIST").assertExists()
        rule.onNodeWithTag("stats-tile-latest").assertDoesNotExist()
        assertTile("delta_week", "\u22122 cm")
        rule.onNodeWithTag("stats-tile-delta_month").assertDoesNotExist()
        rule.onNodeWithTag("stats-tile-delta_year").assertDoesNotExist()
        assertTile("min", "80 cm")
        assertTile("max", "82 cm")
        assertTile("median", "81 cm")
        assertTile("streak", "1 day")
        assertTile("streak", "Best: 1 day")
    }

    @Test
    fun `metric sections without a zone strip still show their tiles`() {
        val f = Fixture()
        f.repo.updateSettings { it.copy(trendSmoothing = "none") }
        f.repo.setMetricEnabled(MetricKind.BODY_FAT, true)
        val zone = f.repo.zone()
        f.repo.logMeasurement(
            MetricKind.BODY_FAT, 200.0,
            LocalDate.now(zone).atTime(12, 0).atZone(zone).toInstant().toString(),
        )
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }
        rule.waitForIdle()

        rule.openMetricPane("metric-chip-BODY_FAT")
        rule.waitForIdle()

        rule.onNodeWithTag("stats-tile-latest").assertDoesNotExist()
        rule.onNodeWithTag("metric-summary-BODY_FAT").assertExists()
        rule.onNodeWithTag("stats-tile-delta_week").assertDoesNotExist()
        assertTile("median", "20 %")
        assertTile("streak", "1 day")
    }
}
