package app.frank.nutritionui

import android.provider.Settings
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.assertMetricPaneReachable
import app.frank.awaitTag
import app.frank.awaitText
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.health.HealthProfileRepository
import app.frank.nutrition.MeasurementCatalog
import app.frank.nutrition.MetricKind
import app.frank.nutrition.TestRepos
import app.frank.openMetricPane
import app.frank.settings.ThemeMode
import app.frank.ui.FrankTheme
import kotlin.math.abs
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableSet
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class MeasurementsScreenCompactTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `screen composes at 360x640 with weight, a body metric and the wrist`() {
        val repo = TestRepos.nutrition()
        repo.updateSettings { it.copy(lengthUnit = "cm") }
        repo.logWeight(75_500.0, "2026-08-20T08:00:00Z")
        repo.logMeasurement(MetricKind.WAIST, 820.0, "2026-08-20T08:00:00Z")
        repo.setMetricEnabled(MetricKind.WAIST, true)
        repo.setMetricEnabled(MetricKind.WRIST, true)
        val profileRepo = HealthProfileRepository(TestStores.health(TestDb.inMemory()))
        val deps = MeasurementsScreenDeps(repo, profileRepo)
        rule.setContent { MeasurementsScreen(onBack = {}, deps = deps) }

        rule.waitForIdle()
        rule.onNodeWithTag("metric-selector").assertExists()
        rule.onNodeWithTag("metric-selector").performClick()
        rule.onNodeWithTag("metric-chip-WEIGHT").assertExists()
        rule.onNodeWithTag("metric-chip-WAIST").assertExists()
        rule.onNodeWithTag("metric-chip-WRIST").assertIsDisplayed()
        rule.onNodeWithTag("metric-chip-WEIGHT").performClick()
        rule.onNodeWithTag("metric-add").assertExists()
        rule.onNodeWithTag("measurement-add-fab").assertExists()
        rule.onNodeWithTag("metric-add").performClick()
        rule.onNodeWithTag("metric-toggle-THIGH").assertIsDisplayed().performClick()
        rule.onNodeWithTag("metrics-category-health-connect").performClick()
        rule.onNodeWithTag("metric-toggle-HRV_RMSSD").assertIsDisplayed()
        rule.onNodeWithTag("metrics-category-body").performClick()
        rule.onNodeWithText("Done").performClick()
        rule.waitForIdle()
        rule.openMetricPane("metric-chip-WAIST")
        // The pane switch rides the pager (VM round-trip + page animation), so
        // every pane assertion polls instead of asserting on the next frame.
        rule.awaitTag("metric-summary-WAIST")
        rule.openMetricPane("metric-chip-WRIST")
        // No wrist data in this fixture: the pane's current-page signal is its
        // empty state (neighbor panes publish no semantics).
        rule.awaitText("No entries yet")
        rule.assertMetricPaneReachable("metric-chip-THIGH")
    }

    @Test
    @Config(sdk = [34], qualifiers = "ru-rRU-w360dp-h800dp-mdpi", fontScale = 2f)
    fun `Russian metric tiles remain readable and reachable at 200 percent in dark theme`() {
        var toggled: MetricKind? = null
        rule.setContent {
            FrankTheme(mode = ThemeMode.DARK) {
                MetricPickerDialog(
                    enabled = setOf(MetricKind.WEIGHT).toImmutableSet(),
                    kinds = MeasurementCatalog.trackableKinds.toImmutableList(),
                    onToggle = { kind, on -> if (on) toggled = kind },
                    onDismiss = {},
                )
            }
        }

        rule.onNodeWithTag("metric-toggle-ARM").performScrollTo().performClick()
        assertTrue(toggled == MetricKind.ARM)
        rule.onNodeWithTag("metrics-category-health-connect").performClick()
        rule.onNodeWithTag("metric-toggle-HRV_RMSSD").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `menu selection under reduced motion never slides the current pane`() {
        setAnimatorScale(0f)
        try {
            val repo = TestRepos.nutrition()
            repo.updateSettings { it.copy(lengthUnit = "cm") }
            repo.logWeight(75_500.0, "2026-08-20T08:00:00Z")
            repo.setMetricEnabled(MetricKind.WAIST, true)
            repo.setMetricEnabled(MetricKind.WRIST, true)
            val profileRepo = HealthProfileRepository(TestStores.health(TestDb.inMemory()))
            val deps = MeasurementsScreenDeps(repo, profileRepo)
            rule.setContent { MeasurementsScreen(onBack = {}, deps = deps) }

            rule.waitForIdle()
            rule.onNodeWithTag("metric-selector").performClick()
            rule.onNodeWithTag("metric-chip-WRIST").assertExists()
            val initialLeft = rule.onNodeWithTag("weight-summary").getBoundsInRoot().left

            rule.mainClock.autoAdvance = false
            try {
                rule.onNodeWithTag("metric-chip-WRIST").performClick()
                // Frame-step with the clock paused: reduced motion may hold the
                // pane still and then drop it (jumped two pages away), but it
                // must never slide — a moved position means a spring ran.
                var movedAway = false
                repeat(120) {
                    rule.mainClock.advanceTimeByFrame()
                    val left = try {
                        rule.onNodeWithTag("weight-summary").getBoundsInRoot().left
                    } catch (e: AssertionError) {
                        movedAway = true
                        return@repeat
                    }
                    assertTrue(
                        "weight pane slid to $left under reduced motion",
                        abs((left - initialLeft).value) < 1f,
                    )
                }
                assertTrue("pager never left the weight pane", movedAway)
            } finally {
                rule.mainClock.autoAdvance = true
            }
            rule.waitForIdle()
            // No wrist data in this fixture: the landed pane signals its
            // current-page status through the empty state.
            rule.awaitText("No entries yet")
        } finally {
            setAnimatorScale(1f)
        }
    }

    private fun setAnimatorScale(scale: Float) {
        Settings.Global.putFloat(
            ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            scale,
        )
    }
}
