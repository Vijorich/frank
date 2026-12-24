package app.frank.nutritionui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextEquals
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
import app.frank.awaitTag
import app.frank.awaitText
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.health.HealthProfileRepository
import app.frank.nutrition.TestRepos
import app.frank.ui.FrankTheme
import kotlinx.collections.immutable.toImmutableList
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h2000dp-xhdpi")
class WeightStatsScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private class Fixture {
        val repo = TestRepos.nutrition()
        val profileRepo = HealthProfileRepository(TestStores.health(TestDb.inMemory()))
        val deps = MeasurementsScreenDeps(repo, profileRepo)
    }

    private fun seedDescendingMonth(f: Fixture) {
        val zone = f.repo.zone()
        for (offset in 0..38) {
            val iso = LocalDate.now(zone).minusDays(offset.toLong())
                .atTime(12, 0).atZone(zone).toInstant().toString()
            f.repo.logWeight(76_200.0 + offset * 100.0, iso)
        }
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
    fun `a single weigh-in hides statistics and the redundant 7-day average`() {
        val f = Fixture()
        f.profileRepo.update { it.copy(heightCm = 175f) }
        f.repo.setGoals { it.copy(targetWeightG = 75_000.0) }
        val zone = f.repo.zone()
        val todayIso = LocalDate.now(zone).atTime(8, 0).atZone(zone).toInstant().toString()
        f.repo.logWeight(90_000.0, todayIso)
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }

        rule.awaitTag("weight-summary")
        rule.awaitTag("zone-strip-WEIGHT")
        rule.awaitText("Log one more entry to see the trend")
        rule.onNodeWithText("7-day average").assertDoesNotExist()
        rule.onNodeWithText("Statistics").assertDoesNotExist()
        rule.onNodeWithTag("stats-tile-median").assertDoesNotExist()
        rule.onNodeWithText("Target", substring = true).assertExists()
    }

    @Test
    fun `two weigh-ins keep only the statistics a second day supports`() {
        val f = Fixture()
        f.profileRepo.update { it.copy(heightCm = 175f) }
        f.repo.setGoals { it.copy(targetWeightG = 75_000.0) }
        val zone = f.repo.zone()
        val today = LocalDate.now(zone)
        f.repo.logWeight(92_000.0, today.minusDays(10).atTime(8, 0).atZone(zone).toInstant().toString())
        f.repo.logWeight(90_000.0, today.atTime(8, 0).atZone(zone).toInstant().toString())
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }

        rule.awaitTag("weight-stats")
        expandStats("weight-stats")
        // Two logged days have no median, no 30-day window past 14 days and no
        // month projection yet; the supported tiles are present.
        rule.onNodeWithTag("stats-tile-median").assertDoesNotExist()
        rule.onNodeWithTag("stats-tile-avg_30").assertDoesNotExist()
        rule.onNodeWithTag("stats-tile-forecast_month").assertDoesNotExist()
        rule.onNodeWithTag("stats-tile-avg_14").assertExists()
        rule.onNodeWithTag("stats-tile-min").assertExists()
        rule.onNodeWithTag("stats-tile-max").assertExists()
        rule.onNodeWithTag("stats-tile-left_to_target").assertExists()
        rule.onNodeWithTag("stats-tile-forecast_week").assertExists()
        assertTile("streak", "1 day")
        rule.onNodeWithTag("stats-tile-streak").onChildren()
            .filter(hasText("Best", substring = true))
            .assertCountEquals(0)
    }

    @Test
    fun `sub-step drift keeps min, max, pace and forecasts off the grid`() {
        val f = Fixture()
        val zone = f.repo.zone()
        val today = LocalDate.now(zone)
        fun iso(daysAgo: Long) =
            today.minusDays(daysAgo).atTime(8, 0).atZone(zone).toInstant().toString()
        f.repo.logWeight(89_950.0, iso(8))
        f.repo.logWeight(90_000.0, iso(0))
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }

        rule.awaitTag("weight-stats")
        // 50 g over 8 days: both extremes print "90 kg", so Min/Max are suppressed.
        rule.onNodeWithTag("stats-tile-min").assertDoesNotExist()
        rule.onNodeWithTag("stats-tile-max").assertDoesNotExist()
        // Weekly drift below one display step would print "0.0 kg / week" and a
        // forecast equal to the hero; pace, calories and forecasts stay hidden.
        rule.onNodeWithTag("stats-tile-pace").assertDoesNotExist()
        rule.onNodeWithTag("stats-tile-calorie").assertDoesNotExist()
        rule.onNodeWithTag("stats-tile-forecast_week").assertDoesNotExist()
        rule.onNodeWithTag("stats-tile-forecast_month").assertDoesNotExist()
        // The remaining three tiles fit without the Show all expander.
        rule.onNodeWithTag("stats-tile-delta_week").assertExists()
        rule.onNodeWithTag("stats-tile-avg_14").assertExists()
        rule.onNodeWithTag("stats-tile-streak").assertExists()
        rule.onNodeWithTag("weight-stats-stats-toggle").assertDoesNotExist()
    }

    @Test
    fun `tiles show extremes, averages, forecast, pace, calorie equivalent, goal gap and streaks`() {
        val f = Fixture()
        seedDescendingMonth(f)
        f.profileRepo.update { it.copy(heightCm = 175f) }
        f.repo.setGoals { it.copy(targetWeightG = 70_000.0) }
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }
        rule.waitForIdle()
        expandStats("weight-stats")

        rule.onNodeWithText("Statistics").assertExists()
        rule.onNodeWithTag("stats-tile-latest").assertDoesNotExist()
        rule.onNodeWithTag("weight-value").assertTextEquals("76.2 kg")
        assertTile("min", "76.2 kg")
        assertTile("max", "80 kg")
        assertTile("median", "78.1 kg")
        assertTile("avg_14", "76.8 kg")
        assertTile("avg_30", "77.6 kg")
        assertTile("delta_week", "\u22120.7 kg")
        assertTile("delta_month", "\u22123.0 kg")
        rule.onNodeWithTag("stats-tile-delta_year").assertDoesNotExist()
        assertTile("forecast_week", "75.5 kg")
        assertTile("forecast_month", "73.2 kg")
        assertTile("pace", "\u22120.7 kg / week")
        assertTile("left_to_target", "6.2 kg")
        assertTile("left_to_target", "9 weeks")
        assertTile("calorie", "\u2212770 kcal/day")
        assertTile("streak", "39 days")
        // The best run equals the current run, so the caption adds nothing.
        rule.onNodeWithTag("stats-tile-streak").onChildren()
            .filter(hasText("Best", substring = true))
            .assertCountEquals(0)
    }

    @Test
    fun `a target the trend already sits on reads as at target`() {
        val f = Fixture()
        seedDescendingMonth(f)
        f.repo.setGoals { it.copy(targetWeightG = 76_200.0) }
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }
        rule.waitForIdle()
        expandStats("weight-stats")
        assertTile("left_to_target", "At target")
    }

    @Test
    fun `target tile stays hidden without a goal`() {
        val f = Fixture()
        seedDescendingMonth(f)
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }
        rule.waitForIdle()
        expandStats("weight-stats")

        rule.onNodeWithTag("stats-tile-left_to_target").assertDoesNotExist()
        rule.onNodeWithTag("stats-tile-calorie").assertExists()
        rule.onNodeWithTag("stats-tile-median").assertExists()
    }

    private fun sampleTop(tag: String, frames: Int = 40): List<Float> {
        val tops = mutableListOf<Float>()
        repeat(frames) {
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
            rule.onAllNodesWithTag(tag).fetchSemanticsNodes().firstOrNull()?.let {
                tops.add(it.boundsInRoot.top)
            }
        }
        return tops
    }

    @Test
    fun `the statistics disclosure grows through an intermediate frame`() {
        val tiles = (1..8).map {
            StatsTileSpec("k$it", "Label $it", "Value $it")
        }.toImmutableList()
        rule.setContent {
            FrankTheme {
                Column {
                    StatsGrid(tiles = tiles, title = "Stats", tag = "motion")
                    Spacer(Modifier.height(8.dp))
                    Text("tail", Modifier.testTag("tail"))
                }
            }
        }
        rule.waitForIdle()
        val collapsedTop = rule.onNodeWithTag("tail").fetchSemanticsNode().boundsInRoot.top

        rule.mainClock.autoAdvance = false
        val tops = try {
            rule.onNodeWithTag("motion-stats-toggle").performClick()
            sampleTop("tail")
        } finally {
            rule.mainClock.autoAdvance = true
        }
        val settled = tops.last()
        assertTrue(
            "the extra tile rows must open the panel (collapsed=$collapsedTop settled=$settled)",
            settled > collapsedTop + 1f,
        )
        assertTrue(
            "the disclosure must pass through an intermediate height (samples=$tops)",
            tops.any { it > collapsedTop + 0.5f && it < settled - 0.5f },
        )
        rule.onNodeWithTag("stats-tile-k5").assertExists()
        rule.onNodeWithTag("stats-tile-k6").assertExists()
    }
}
