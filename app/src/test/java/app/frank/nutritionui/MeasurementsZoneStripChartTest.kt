package app.frank.nutritionui

import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.awaitTag
import app.frank.awaitText
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.health.HealthProfileRepository
import app.frank.health.Sex
import app.frank.nutrition.MetricKind
import app.frank.nutrition.TestRepos
import app.frank.openMetricPane
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h2000dp-xhdpi")
class MeasurementsZoneStripChartTest {

    @get:Rule
    val rule = createComposeRule()

    private class Fixture {
        val repo = TestRepos.nutrition()
        val profileRepo = HealthProfileRepository(TestStores.health(TestDb.inMemory()))
        val deps = MeasurementsScreenDeps(repo, profileRepo)

        init {
            repo.updateSettings { it.copy(lengthUnit = "cm") }
        }

        fun iso(daysAgo: Int): String =
            LocalDate.now(repo.zone()).minusDays(daysAgo.toLong())
                .atTime(12, 0).atZone(repo.zone()).toInstant().toString()
    }

    @Test
    fun `a waist zone strip appears once a height is known`() {
        val f = Fixture()
        f.repo.logMeasurement(MetricKind.WAIST, 840.0, f.iso(1))
        f.repo.setMetricEnabled(MetricKind.WAIST, true)
        f.profileRepo.update { it.copy(heightCm = 175f) }
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }
        rule.openMetricPane("metric-chip-WAIST")

        rule.awaitTag("zone-strip-WAIST")
        rule.onNodeWithTag("zone-strip-WAIST").assertExists()
        rule.onNodeWithTag("zone-value-WAIST").assertTextEquals("WHtR 0.48")
        rule.onNodeWithTag("zone-status-WAIST").assertTextEquals("Waist-to-height in range")
        rule.onNodeWithTag("zone-low-WAIST").assertTextEquals("70 cm")
        rule.onNodeWithTag("zone-high-WAIST").assertTextEquals("87.5 cm")
    }

    @Test
    fun `without a height the waist strip stays hidden`() {
        val f = Fixture()
        f.repo.logMeasurement(MetricKind.WAIST, 840.0, f.iso(1))
        f.repo.setMetricEnabled(MetricKind.WAIST, true)
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }
        rule.openMetricPane("metric-chip-WAIST")
        // The pane switch rides the pager: it settles a VM round-trip and a page
        // animation later, so poll instead of asserting on the very next frame.
        rule.awaitTag("metric-summary-WAIST")
        rule.onNodeWithTag("metric-summary-WAIST").assertExists()
        rule.onNodeWithTag("zone-strip-WAIST").assertDoesNotExist()
    }

    @Test
    fun `the body-fat strip names the ACE band and flags the obesity one`() {
        val f = Fixture()
        f.repo.logMeasurement(MetricKind.BODY_FAT, 260.0, f.iso(1))
        f.repo.setMetricEnabled(MetricKind.BODY_FAT, true)
        f.profileRepo.update { it.copy(sex = Sex.MALE) }
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }
        rule.openMetricPane("metric-chip-BODY_FAT")

        rule.awaitTag("zone-strip-BODY_FAT")
        rule.onNodeWithTag("zone-strip-BODY_FAT").assertExists()
        rule.onNodeWithTag("zone-status-BODY_FAT").assertTextEquals("Obesity")
    }

    @Test
    fun `the hip strip needs a waist reading and a stated sex`() {
        val f = Fixture()
        f.repo.logMeasurement(MetricKind.HIP, 950.0, f.iso(1))
        f.repo.setMetricEnabled(MetricKind.HIP, true)
        f.profileRepo.update { it.copy(sex = Sex.MALE) }
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }
        rule.openMetricPane("metric-chip-HIP")
        rule.onNodeWithTag("zone-strip-HIP").assertDoesNotExist()

        f.repo.logMeasurement(MetricKind.WAIST, 900.0, f.iso(1))
        // Waist is logged but not enabled yet: the HIP strip cannot exist here
        // regardless of recomposition timing.
        rule.onNodeWithTag("zone-strip-HIP").assertDoesNotExist()
        f.repo.setMetricEnabled(MetricKind.WAIST, true)
        rule.awaitTag("zone-strip-HIP")
        rule.onNodeWithTag("zone-strip-HIP").assertExists()
        rule.onNodeWithTag("zone-status-HIP").assertTextEquals("Waist-to-hip below range")
        // WHR is one-sided: the lower boundary is the health threshold, the
        // upper edge is only the axis end.
        rule.onNodeWithTag("zone-low-HIP").assertTextEquals("100 cm")
        rule.onNodeWithTag("zone-high-HIP").assertDoesNotExist()
    }

    @Test
    fun `the weight strip reads the BMI zone for the profile height`() {
        val f = Fixture()
        f.repo.logWeight(90_000.0, f.iso(1))
        f.profileRepo.update { it.copy(heightCm = 175f) }
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }

        rule.awaitTag("zone-strip-WEIGHT")
        rule.onNodeWithTag("zone-strip-WEIGHT").assertExists()
        rule.onNodeWithTag("zone-status-WEIGHT").assertTextEquals("Above normal")
    }

    @Test
    fun `one weigh-in shows the BMI strip and hint but no chart`() {
        val f = Fixture()
        f.repo.logWeight(90_000.0, f.iso(1))
        f.profileRepo.update { it.copy(heightCm = 175f) }
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }

        rule.awaitTag("zone-strip-WEIGHT")
        // The hint settles with the same recomposition that drops the chart.
        rule.awaitText("Log one more entry to see the trend")
        rule.onNodeWithTag("weight-chart").assertDoesNotExist()
    }

    @Test
    fun `one weigh-in centres the BMI strip and keeps the hint gap`() {
        val f = Fixture()
        f.repo.logWeight(90_000.0, f.iso(1))
        f.profileRepo.update { it.copy(heightCm = 175f) }
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }

        rule.awaitTag("zone-strip-WEIGHT")
        rule.awaitText("Log one more entry to see the trend")
        val panel = rule.onNodeWithTag("zone-panel-WEIGHT").fetchSemanticsNode().boundsInRoot
        val strip = rule.onNodeWithTag("zone-strip-WEIGHT").fetchSemanticsNode().boundsInRoot
        val hint = rule.onNodeWithTag("chart-needs-more-hint").fetchSemanticsNode().boundsInRoot
        val density = rule.density.density
        // The strip-only card has the DataPanel's 24dp padding on both sides:
        // no phantom slot above the strip where the chart would have been.
        assertEquals(24f * density, strip.top - panel.top, 1f)
        assertEquals(panel.bottom - strip.bottom, strip.top - panel.top, 1f)
        // The callout's trailing gap is real layout, not a Spacer stacked under
        // the callout inside the Crossfade's Box.
        assertEquals(16f * density, panel.top - hint.bottom, 1f)
    }

    @Test
    fun `two weigh-ins bring the chart back`() {
        val f = Fixture()
        f.repo.logWeight(90_000.0, f.iso(3))
        f.repo.logWeight(89_000.0, f.iso(1))
        f.profileRepo.update { it.copy(heightCm = 175f) }
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }

        rule.awaitTag("zone-strip-WEIGHT")
        rule.awaitTag("weight-chart")
        rule.onNodeWithText("Log one more entry to see the trend").assertDoesNotExist()
    }

    @Test
    fun `tapping the zone strip opens the zone analysis sheet`() {
        val f = Fixture()
        f.repo.logMeasurement(MetricKind.WAIST, 840.0, f.iso(1))
        f.repo.setMetricEnabled(MetricKind.WAIST, true)
        f.profileRepo.update { it.copy(heightCm = 175f) }
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }
        rule.openMetricPane("metric-chip-WAIST")

        rule.awaitTag("zone-strip-tap-WAIST")
        rule.onNodeWithTag("zone-strip-tap-WAIST").performClick()
        rule.awaitTag("zone-analysis-sheet-WAIST")
        rule.onNodeWithTag("zone-analysis-sheet-WAIST").assertExists()
        rule.onNodeWithText("Current status").assertExists()
    }

    @Test
    fun `the info icon stays the static reference, separate from the strip tap`() {
        val f = Fixture()
        f.repo.logMeasurement(MetricKind.WAIST, 840.0, f.iso(1))
        f.repo.setMetricEnabled(MetricKind.WAIST, true)
        f.profileRepo.update { it.copy(heightCm = 175f) }
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }
        rule.openMetricPane("metric-chip-WAIST")

        rule.awaitTag("metric-info-WAIST")
        rule.onNodeWithTag("metric-info-WAIST").performClick()
        rule.awaitTag("metric-info-sheet-WAIST")
        rule.onNodeWithTag("zone-analysis-sheet-WAIST").assertDoesNotExist()
    }

    @Test
    fun `the sleep strip shows the fixed 7-9 h norm and the night's status`() {
        val f = Fixture()
        f.repo.logMeasurement(MetricKind.SLEEP_MINUTES, 390.0, f.iso(1))
        f.repo.setMetricEnabled(MetricKind.SLEEP_MINUTES, true)
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }
        rule.openMetricPane("metric-chip-SLEEP_MINUTES")

        rule.awaitTag("zone-strip-SLEEP_MINUTES")
        rule.onNodeWithTag("zone-strip-SLEEP_MINUTES").assertExists()
        rule.onNodeWithTag("zone-value-SLEEP_MINUTES").assertTextEquals("Norm: 7–9 h")
        rule.onNodeWithTag("zone-status-SLEEP_MINUTES").assertTextEquals("Short sleep")
        rule.onNodeWithTag("zone-low-SLEEP_MINUTES").assertTextEquals("7 h 0 min")
        rule.onNodeWithTag("zone-high-SLEEP_MINUTES").assertTextEquals("9 h 0 min")
    }

    @Test
    fun `tapping the sleep strip opens the analysis, the info icon the guide`() {
        val f = Fixture()
        f.repo.logMeasurement(MetricKind.SLEEP_MINUTES, 450.0, f.iso(1))
        f.repo.setMetricEnabled(MetricKind.SLEEP_MINUTES, true)
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }
        rule.openMetricPane("metric-chip-SLEEP_MINUTES")

        rule.awaitTag("zone-strip-tap-SLEEP_MINUTES")
        rule.onNodeWithTag("zone-strip-tap-SLEEP_MINUTES").performClick()
        rule.awaitTag("zone-analysis-sheet-SLEEP_MINUTES")
        rule.onNodeWithText("Last 7 nights").assertExists()
        rule.onNodeWithText("When to see a doctor").assertDoesNotExist()
    }

    @Test
    fun `the sleep info icon opens the guide sheet`() {
        val f = Fixture()
        f.repo.logMeasurement(MetricKind.SLEEP_MINUTES, 450.0, f.iso(1))
        f.repo.setMetricEnabled(MetricKind.SLEEP_MINUTES, true)
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }
        rule.openMetricPane("metric-chip-SLEEP_MINUTES")

        rule.awaitTag("metric-info-SLEEP_MINUTES")
        rule.onNodeWithTag("metric-info-SLEEP_MINUTES").performClick()
        rule.awaitTag("sleep-info-sheet")
        rule.onNodeWithText("When to see a doctor").assertExists()
    }

    @Test
    fun `a zone-less metric opens its info sheet from the summary icon`() {
        val f = Fixture()
        f.repo.logMeasurement(MetricKind.MUSCLE_MASS, 30_000.0, f.iso(1))
        f.repo.setMetricEnabled(MetricKind.MUSCLE_MASS, true)
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }
        rule.openMetricPane("metric-chip-MUSCLE_MASS")

        rule.awaitTag("metric-info-MUSCLE_MASS")
        rule.onNodeWithTag("metric-info-MUSCLE_MASS").performClick()
        rule.onNodeWithTag("metric-info-sheet-MUSCLE_MASS").assertExists()
    }
}
