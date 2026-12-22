package app.frank.nutritionui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.awaitTag
import app.frank.awaitText
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.health.HealthProfileRepository
import app.frank.nutrition.MetricKind
import app.frank.nutrition.enabledMetricKinds
import app.frank.nutrition.TestRepos
import app.frank.openMetricPane
import app.frank.progressphotos.ProgressPhotoStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.IOException
import java.nio.file.Files
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h2000dp-xhdpi")
class MeasurementsScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private class Fixture(val deps: MeasurementsScreenDeps) {
        val repo get() = deps.repo
    }

    private fun fixture(faultInjector: (() -> Unit)? = null): Fixture {
        val dir = Files.createTempDirectory("measurements").toFile()
        return Fixture(
            MeasurementsScreenDeps(
                TestRepos.nutrition(faultInjector = faultInjector),
                HealthProfileRepository(TestStores.health(TestDb.inMemory())),
                ProgressPhotoStore(dir),
            )
        )
    }

    @Test
    fun `weight is the only default metric and stays selected`() {
        val f = fixture()
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }

        rule.onNodeWithTag("metric-selector").assertExists()
        rule.onNodeWithTag("metric-selector").performClick()
        rule.onNodeWithTag("metric-chip-WEIGHT").assertExists()
        rule.onNodeWithTag("metric-chip-WEIGHT").assertIsSelected()
        rule.onNodeWithTag("metric-chip-WAIST").assertDoesNotExist()
    }

    @Test
    fun `empty weight with a target hides the target and shows the empty state`() {
        val f = fixture()
        f.repo.setGoals { it.copy(targetWeightG = 75_000.0) }
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }

        rule.awaitText("No weight entries yet")
        rule.onNodeWithText("Log your first weight").assertExists()
        rule.onNodeWithTag("weight-summary").assertDoesNotExist()
        rule.onNodeWithText("Target", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("measurement-add-fab").assertExists()
    }

    @Test
    fun `weight with a target shows the target and deleting the last record hides it`() {
        val f = fixture()
        f.repo.setGoals { it.copy(targetWeightG = 75_000.0) }
        val logged = f.repo.logWeight(80_000.0, "2026-09-08T07:00:00Z")
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }

        rule.awaitTag("weight-summary")
        assertTrue(rule.onAllNodesWithText("Target", substring = true).fetchSemanticsNodes().isNotEmpty())

        rule.runOnIdle { f.repo.deleteWeight(logged.entry.id) }

        rule.awaitText("No weight entries yet")
        rule.onNodeWithTag("weight-summary").assertDoesNotExist()
        rule.onNodeWithText("Target", substring = true).assertDoesNotExist()
    }

    @Test
    fun `empty weight without a target keeps the empty state`() {
        val f = fixture()
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }

        rule.awaitText("No weight entries yet")
        rule.onNodeWithText("Log your first weight").assertExists()
    }

    @Test
    fun `weight editor owns the optional photo strip and the page has no bottom photo section`() {
        val f = fixture()
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }

        rule.onNodeWithTag("progress-photos-section").assertDoesNotExist()
        rule.onNodeWithTag("weight-photos").assertDoesNotExist()
        rule.onNodeWithTag("measurement-add-fab").performClick()
        rule.onNodeWithTag("weight-photos").assertExists()
        rule.onNodeWithTag("weight-photo-add").assertExists()
    }

    @Test
    fun `attached weight photos show in the edit dialog and removing one persists on save`() {
        val f = fixture()
        val photo = f.deps.photoStore.add(byteArrayOf(1, 2, 3))!!
        val logged = f.repo.logWeight(
            72_000.0,
            "2026-08-01T08:00:00Z",
            photoIds = listOf(photo.id),
        ).entry
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }

        rule.awaitTag("weight-row-${logged.id}")
        rule.onNodeWithTag("weight-row-${logged.id}").performClick()
        rule.awaitTag("weight-photo-remove-${photo.id}")
        rule.onNodeWithTag("weight-photo-remove-${photo.id}").assertExists()
        rule.onNodeWithTag("weight-photo-remove-${photo.id}").performClick()
        rule.onNodeWithTag("weight-photo-remove-${photo.id}").assertDoesNotExist()

        rule.onNodeWithText("Save").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            f.repo.weight.value.singleOrNull()?.photoIds == emptyList<String>()
        }
        rule.waitUntil(timeoutMillis = 5_000) { !photo.file.exists() }
    }

    @Test
    fun `a deep link to a disabled metric enables it and selects it`() {
        val f = fixture()
        rule.setContent {
            MeasurementsScreen(onBack = {}, initialMetric = MetricKind.WRIST, deps = f.deps)
        }

        // A route argument navigates here; arriving with that intent
        // enables the metric instead of silently falling back to Weight.
        rule.waitUntil(timeoutMillis = 5_000) {
            MetricKind.WRIST in f.repo.settings.value.enabledMetricKinds()
        }
        rule.onNodeWithTag("metric-selector").performClick()
        rule.onNodeWithTag("metric-chip-WRIST").assertExists()
        rule.onNodeWithTag("metric-chip-WRIST").assertIsSelected()
    }

    @Test
    fun `the picker lists the catalog and enabling a metric adds its menu option`() {
        val f = fixture()
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }

        rule.onNodeWithTag("metric-add").performClick()
        rule.onNodeWithTag("metric-toggle-WAIST").assertExists()
        rule.onNodeWithTag("metric-toggle-HIP").performClick()
        rule.onNodeWithText("Done").performClick()

        assertEquals(
            setOf(MetricKind.WEIGHT, MetricKind.HIP),
            f.repo.settings.value.enabledMetricKinds()
        )
        rule.openMetricPane("metric-chip-HIP")
        assertMetricMenuSelection("metric-chip-HIP")
        rule.onNodeWithTag("metric-summary-HIP").assertDoesNotExist()
        rule.onNodeWithText("No entries yet").assertExists()
        rule.onNodeWithText("Log your first measurement").assertExists()
    }

    @Test
    fun `health connect category switches the compact metric grid`() {
        val f = fixture()
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }
        rule.onNodeWithTag("metric-add").performClick()
        rule.onNodeWithTag("metrics-category-health-connect").performClick()

        rule.onNodeWithTag("metrics-health-connect-section").assertExists()
        rule.onNodeWithTag("metric-toggle-STEPS").assertExists()
        rule.onNodeWithTag("metric-toggle-WAIST").assertDoesNotExist()

        rule.onNodeWithTag("metrics-category-body").performClick()
        rule.onNodeWithTag("metric-toggle-WAIST").assertExists()
        rule.onNodeWithTag("metric-toggle-STEPS").assertDoesNotExist()
    }

    @Test
    fun `disabling a metric hides it but keeps its journal data`() {
        val f = fixture()
        val logged = f.repo.logMeasurement(MetricKind.WAIST, 820.0, "2026-08-01T08:00:00Z").entry
        f.repo.setMetricEnabled(MetricKind.WAIST, true)
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }

        rule.openMetricPane("metric-chip-WAIST")
        rule.awaitTag("measurement-row-${logged.id}")
        rule.onNodeWithTag("measurement-row-${logged.id}").assertExists()

        rule.onNodeWithTag("metric-add").performClick()
        rule.onNodeWithTag("metric-toggle-WAIST").performClick()
        rule.onNodeWithText("Done").performClick()
        rule.onNodeWithTag("metric-selector").performClick()
        rule.onNodeWithTag("metric-chip-WAIST").assertDoesNotExist()
        rule.onNodeWithTag("metric-chip-WEIGHT").assertIsSelected()
        rule.onNodeWithTag("metric-chip-WEIGHT").performClick()
        assertEquals(listOf(logged), f.repo.measurementsOf(MetricKind.WAIST))

        rule.onNodeWithTag("metric-add").performClick()
        rule.onNodeWithTag("metric-toggle-WAIST").performClick()
        rule.onNodeWithText("Done").performClick()
        rule.openMetricPane("metric-chip-WAIST")
        rule.awaitTag("measurement-row-${logged.id}")
        rule.onNodeWithTag("measurement-row-${logged.id}").assertExists()
        assertEquals(820.0, f.repo.measurementsOf(MetricKind.WAIST).single().value, 0.0)
    }

    @Test
    fun `the catalog dialog adds a measurement stepped and bounded by the spec`() {
        val f = fixture()
        f.repo.updateSettings { it.copy(lengthUnit = "cm") }
        f.repo.setMetricEnabled(MetricKind.WAIST, true)
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }

        rule.openMetricPane("metric-chip-WAIST")
        rule.onNodeWithTag("measurement-add-fab").performClick()
        rule.awaitTag("measurement-ruler-WAIST-value")
        rule.onNodeWithTag("measurement-ruler-WAIST-value").assertTextEquals("145")
        rule.onNodeWithTag("measurement-ruler-WAIST-plus").performClick()
        rule.onNodeWithTag("measurement-ruler-WAIST-value").assertTextEquals("145.5")

        rule.onNodeWithText("Save").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            f.repo.measurementsOf(MetricKind.WAIST).isNotEmpty()
        }
        val saved = f.repo.measurementsOf(MetricKind.WAIST).single()
        assertEquals(1_455.0, saved.value, 0.0)
        rule.awaitTag("measurement-row-${saved.id}")
        rule.onNodeWithTag("measurement-row-${saved.id}").assertExists()
    }

    @Test
    fun `circumference rows follow the effective length unit (locale default inches in en-US)`() {
        val f = fixture()
        val logged = f.repo.logMeasurement(MetricKind.WAIST, 820.0, "2026-08-01T08:00:00Z").entry
        f.repo.setMetricEnabled(MetricKind.WAIST, true)
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }

        rule.openMetricPane("metric-chip-WAIST")
        rule.awaitTag("measurement-row-${logged.id}")
        rule.onNodeWithTag("measurement-row-${logged.id}").assertTextContains("32.28 in")
    }

    @Test
    fun `body metric editor has only save and cancel actions`() {
        val f = fixture()
        val logged = f.repo.logMeasurement(MetricKind.NECK, 380.0, "2026-08-01T08:00:00Z").entry
        f.repo.setMetricEnabled(MetricKind.NECK, true)
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }

        rule.openMetricPane("metric-chip-NECK")
        rule.awaitTag("measurement-row-${logged.id}")
        rule.onNodeWithTag("measurement-row-${logged.id}").performClick()

        assertEditorHasTwoActions()
    }

    @Test
    fun `weight editor has only save and cancel actions`() {
        val f = fixture()
        val logged = f.repo.logWeight(72_000.0, "2026-08-01T08:00:00Z").entry
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }

        rule.awaitTag("weight-row-${logged.id}")
        rule.onNodeWithTag("weight-row-${logged.id}").performClick()

        assertEditorHasTwoActions()
    }

    @Test
    fun `editing a body metric row changes the stored value`() {
        val f = fixture()
        f.repo.updateSettings { it.copy(lengthUnit = "cm") }
        val logged = f.repo.logMeasurement(MetricKind.WAIST, 820.0, "2026-08-01T08:00:00Z").entry
        f.repo.setMetricEnabled(MetricKind.WAIST, true)
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }

        rule.openMetricPane("metric-chip-WAIST")
        rule.awaitTag("measurement-row-${logged.id}")
        rule.onNodeWithTag("measurement-row-${logged.id}").performClick()
        rule.awaitTag("measurement-ruler-WAIST-value")
        rule.onNodeWithTag("measurement-ruler-WAIST-value").assertTextEquals("82")
        repeat(2) { rule.onNodeWithTag("measurement-ruler-WAIST-plus").performClick() }
        rule.onNodeWithText("Save").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            f.repo.measurementsOf(MetricKind.WAIST).single().value == 830.0
        }
        assertEquals(
            logged.id,
            f.repo.measurements.value.filter { it.metric == MetricKind.WAIST }.single().id
        )
    }

    @Test
    fun `the body fat dialog steps by a tenth of a percent and logs permille`() {
        val f = fixture()
        f.repo.setMetricEnabled(MetricKind.BODY_FAT, true)
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }

        rule.openMetricPane("metric-chip-BODY_FAT")
        rule.onNodeWithTag("measurement-add-fab").performClick()
        rule.awaitTag("measurement-ruler-BODY_FAT-value")
        rule.onNodeWithTag("measurement-ruler-BODY_FAT-value").assertTextEquals("36")
        rule.onNodeWithTag("measurement-ruler-BODY_FAT-plus").performClick()
        rule.onNodeWithText("Save").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            f.repo.measurementsOf(MetricKind.BODY_FAT).isNotEmpty()
        }

        val saved = f.repo.measurementsOf(MetricKind.BODY_FAT).single()
        assertEquals(361.0, saved.value, 0.001)
        rule.onNodeWithTag("measurement-row-${saved.id}").assertTextContains("36.1 %")
    }

    @Test
    fun `the picker offers phase 3 metrics and the visceral level logs whole counts`() {
        val f = fixture()
        f.repo.updateSettings { it.copy(lengthUnit = "cm") }
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }

        rule.onNodeWithTag("metric-add").performClick()
        rule.onNodeWithTag("metric-toggle-BODY_WATER").assertExists()
        rule.onNodeWithTag("metric-toggle-CHEST").assertExists()
        rule.onNodeWithTag("metric-toggle-ARM").assertExists()
        rule.onNodeWithTag("metric-toggle-THIGH").assertExists()
        rule.onNodeWithTag("metric-toggle-VISCERAL_LEVEL").performClick()
        rule.onNodeWithText("Done").performClick()

        rule.openMetricPane("metric-chip-VISCERAL_LEVEL")
        rule.onNodeWithTag("measurement-add-fab").performClick()
        rule.awaitTag("measurement-ruler-VISCERAL_LEVEL-value")
        rule.onNodeWithTag("measurement-ruler-VISCERAL_LEVEL-value").assertTextEquals("30")
        repeat(2) { rule.onNodeWithTag("measurement-ruler-VISCERAL_LEVEL-plus").performClick() }
        rule.onNodeWithText("Save").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            f.repo.measurementsOf(MetricKind.VISCERAL_LEVEL).isNotEmpty()
        }

        val saved = f.repo.measurementsOf(MetricKind.VISCERAL_LEVEL).single()
        assertEquals(32.0, saved.value, 0.0)
        rule.onNodeWithTag("measurement-row-${saved.id}").assertTextContains("32")
    }

    @Test
    fun `phase 3 masses log in tenths of a kilo`() {
        val f = fixture()
        f.repo.updateSettings { it.copy(lengthUnit = "cm") }
        f.repo.setMetricEnabled(MetricKind.MUSCLE_MASS, true)
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }

        rule.openMetricPane("metric-chip-MUSCLE_MASS")
        rule.onNodeWithTag("measurement-add-fab").performClick()
        rule.awaitTag("measurement-ruler-MUSCLE_MASS-value")
        rule.onNodeWithTag("measurement-ruler-MUSCLE_MASS-value").assertTextEquals("55")
        rule.onNodeWithTag("measurement-ruler-MUSCLE_MASS-plus").performClick()
        rule.onNodeWithText("Save").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { f.repo.measurementsOf(MetricKind.MUSCLE_MASS).size == 1 }

        val saved = f.repo.measurementsOf(MetricKind.MUSCLE_MASS).single()
        assertEquals(55_100.0, saved.value, 0.0)
        rule.onNodeWithTag("measurement-row-${saved.id}").assertTextContains("55.1 kg")
    }

    @Test
    fun `the picker offers the wrist and the pane starts empty like any body metric`() {
        val f = fixture()
        f.repo.updateSettings { it.copy(lengthUnit = "cm") }
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }

        rule.onNodeWithTag("metric-add").performClick()
        rule.onNodeWithTag("metric-toggle-WRIST").performClick()
        rule.onNodeWithText("Done").performClick()

        rule.openMetricPane("metric-chip-WRIST")
        assertMetricMenuSelection("metric-chip-WRIST")
        rule.onNodeWithText("No entries yet").assertExists()
    }

    @Test
    fun `the wrist logs a bounded ruler value into the journal`() {
        val f = fixture()
        f.repo.updateSettings { it.copy(lengthUnit = "cm") }
        f.repo.setMetricEnabled(MetricKind.WRIST, true)
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }

        rule.openMetricPane("metric-chip-WRIST")
        rule.onNodeWithTag("measurement-add-fab").performClick()
        rule.awaitTag("measurement-ruler-WRIST-value")
        rule.onNodeWithTag("measurement-ruler-WRIST-value").assertTextEquals("20")
        rule.onNodeWithTag("measurement-ruler-WRIST-plus").performClick()
        rule.onNodeWithText("Save").performClick()

        rule.waitUntil(timeoutMillis = 5_000) {
            f.repo.measurementsOf(MetricKind.WRIST).isNotEmpty()
        }
        val saved = f.repo.measurementsOf(MetricKind.WRIST).single()
        assertEquals(205.0, saved.value, 0.0)
        rule.awaitTag("measurement-row-" + saved.id)
        rule.onNodeWithTag("measurement-row-" + saved.id).assertTextContains("20.5 cm")
    }

    @Test
    fun `re-measuring the wrist adds a second journal entry instead of replacing`() {
        val f = fixture()
        f.repo.updateSettings { it.copy(lengthUnit = "cm", dateFormat = "iso") }
        f.repo.logMeasurement(MetricKind.WRIST, 165.0, "2026-08-01T08:00:00Z")
        f.repo.setMetricEnabled(MetricKind.WRIST, true)
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }

        rule.openMetricPane("metric-chip-WRIST")
        rule.awaitText("16.5 cm")

        rule.onNodeWithTag("measurement-add-fab").performClick()
        rule.awaitTag("measurement-ruler-WRIST-value")
        rule.onNodeWithTag("measurement-ruler-WRIST-value").assertTextEquals("16.5")
        repeat(7) { rule.onNodeWithTag("measurement-ruler-WRIST-plus").performClick() }
        rule.onNodeWithText("Save").performClick()

        rule.waitUntil(timeoutMillis = 5_000) {
            f.repo.measurementsOf(MetricKind.WRIST).size == 2
        }
        // The journal keeps both readings; the pane shows the latest.
        assertEquals(
            listOf(165.0, 200.0),
            f.repo.measurementsOf(MetricKind.WRIST).map { it.value },
        )
        rule.awaitText("20 cm")
    }

    @Test
    fun `the wrist value follows the effective length unit`() {
        val f = fixture()
        f.repo.logMeasurement(MetricKind.WRIST, 165.0, "2026-08-01T08:00:00Z")
        f.repo.setMetricEnabled(MetricKind.WRIST, true)
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }

        rule.openMetricPane("metric-chip-WRIST")
        rule.awaitText("6.5 in")
    }

    @Test
    fun `a failed measurement write shows a banner and retry flushes it`() {
        val armed = AtomicBoolean(false)
        val f = fixture { if (armed.get()) throw IOException("disk full (injected)") }
        armed.set(true)
        f.repo.logWeight(72_000.0, "2026-08-01T08:00:00Z")
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }

        rule.waitUntil(timeoutMillis = 5_000) { f.repo.lastWriteFailed.value }
        rule.onNodeWithTag("settings-write-failed").assertIsDisplayed()

        armed.set(false)
        rule.onNodeWithText("Retry").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { !f.repo.lastWriteFailed.value }
        rule.onNodeWithTag("settings-write-failed").assertDoesNotExist()
    }

    private fun assertMetricMenuSelection(tag: String) {
        rule.onNodeWithTag("metric-selector").performClick()
        rule.onNodeWithTag(tag).assertIsSelected()
        rule.onNodeWithTag(tag).performClick()
        rule.waitForIdle()
    }

    private fun assertEditorHasTwoActions() {
        rule.onNodeWithText("Save").assertExists()
        rule.onNodeWithText("Cancel").assertExists()
        rule.onNodeWithText("Delete").assertDoesNotExist()
        val actionCount = listOf("Save", "Cancel", "Delete").sumOf { label ->
            rule.onAllNodesWithText(label).fetchSemanticsNodes().size
        }
        assertEquals(2, actionCount)
    }

    private fun isoDaysAgo(f: Fixture, daysAgo: Long): String {
        val zone = f.repo.zone()
        return ZonedDateTime.of(LocalDate.now(zone).minusDays(daysAgo), LocalTime.NOON, zone)
            .toInstant().toString()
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
    fun `show all expands the history through keyed rows`() {
        val f = fixture()
        (7L downTo 1L).forEach { d -> f.repo.logWeight(80_000.0 + d * 100, isoDaysAgo(f, d)) }
        rule.setContent { MeasurementsScreen(onBack = {}, deps = f.deps) }
        rule.waitForIdle()
        rule.onNodeWithTag("history-expand-toggle").performScrollTo()
        val collapsedTop =
            rule.onNodeWithTag("history-expand-toggle").fetchSemanticsNode().boundsInRoot.top

        rule.mainClock.autoAdvance = false
        val tops = try {
            rule.onNodeWithTag("history-expand-toggle").performClick()
            sampleTop("history-expand-toggle")
        } finally {
            rule.mainClock.autoAdvance = true
        }
        val settled = tops.last()
        assertTrue(
            "the expander must be pushed down by the revealed rows " +
                "(collapsed=$collapsedTop settled=$settled)",
            settled > collapsedTop + 1f,
        )
        assertTrue(
            "the revealed rows must shift the expander through intermediate positions " +
                "(samples=$tops)",
            tops.any { it > collapsedTop + 0.5f && it < settled - 0.5f },
        )
        rule.onNodeWithText("Show less").assertExists()
    }

    @Test
    fun `seventh consecutive logging day celebrates the milestone`() {
        val f = fixture()
        (6L downTo 1L).forEach { d -> f.repo.logWeight(80_000.0, isoDaysAgo(f, d)) }
        rule.setContent { MeasurementsScreen(onBack = {}, autoAdd = true, deps = f.deps) }

        rule.onNodeWithText("Save").performClick()
        rule.waitUntil(5_000) {
            rule.onAllNodesWithText("7-day logging streak").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `eighth day does not re-celebrate the milestone`() {
        val f = fixture()
        (7L downTo 1L).forEach { d -> f.repo.logWeight(80_000.0, isoDaysAgo(f, d)) }
        rule.setContent { MeasurementsScreen(onBack = {}, autoAdd = true, deps = f.deps) }

        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText("7-day logging streak").assertCountEquals(0)
    }
}
