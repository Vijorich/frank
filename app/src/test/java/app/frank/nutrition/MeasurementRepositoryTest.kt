package app.frank.nutrition

import androidx.test.core.app.ApplicationProvider
import app.frank.backup.FullBackupSources
import app.frank.backup.local
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class MeasurementRepositoryTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun repo(): NutritionRepository = TestRepos.nutrition()

    private fun localSources(): FullBackupSources {
        val dir = File.createTempFile("mrestore", "test").apply { delete(); mkdirs() }
        return FullBackupSources.local(context, dir)
    }

    private fun assertRejected(block: () -> Unit) {
        var thrown = false
        try {
            block()
        } catch (e: IllegalArgumentException) {
            thrown = true
        }
        assertTrue("expected IllegalArgumentException", thrown)
    }

    @Test
    fun `logMeasurement dedups identical replays`() {
        val r = repo()
        val first = r.logMeasurement(MetricKind.WAIST, 810.0, "2026-08-01T08:00:00Z")
        val second = r.logMeasurement(MetricKind.WAIST, 810.0, "2026-08-01T08:00:00Z")
        assertFalse(first.deduplicated)
        assertTrue(second.deduplicated)
        assertEquals(first.entry.id, second.entry.id)
        assertEquals(1, r.measurements.value.size)
    }

    @Test
    fun `same value at different times or different metrics is not a replay`() {
        val r = repo()
        r.logMeasurement(MetricKind.WAIST, 810.0, "2026-08-01T08:00:00Z")
        r.logMeasurement(MetricKind.WAIST, 810.0, "2026-08-02T08:00:00Z")
        r.logMeasurement(MetricKind.HIP, 810.0, "2026-08-01T08:00:00Z")
        assertEquals(3, r.measurements.value.size)
    }

    @Test
    fun `logMeasurement rejects values outside the plausible range`() {
        val r = repo()
        assertRejected { r.logMeasurement(MetricKind.WAIST, 300.0, "2026-08-01T08:00:00Z") }
        assertRejected { r.logMeasurement(MetricKind.WAIST, 2_600.0, "2026-08-01T08:00:00Z") }
        assertRejected { r.logMeasurement(MetricKind.WEIGHT, 10_000.0, "2026-08-01T08:00:00Z") }
        assertRejected { r.logMeasurement(MetricKind.VISCERAL_LEVEL, 7.5, "2026-08-01T08:00:00Z") }
        assertRejected { r.logMeasurement(MetricKind.BODY_FAT, Double.NaN, "2026-08-01T08:00:00Z") }
        assertTrue(r.measurements.value.isEmpty())
    }

    @Test
    fun `logMeasurement accepts the wrist like any other body metric`() {
        val r = repo()
        val logged = r.logMeasurement(MetricKind.WRIST, 165.0, "2026-08-01T08:00:00Z").entry
        assertEquals(listOf(logged), r.measurementsOf(MetricKind.WRIST))
    }

    @Test
    fun `restore keeps wrist rows like every other journal entry`() {
        val sources = localSources()
        val backup = NutritionBackup(
            measurements = listOf(
                MeasurementEntry("m1", MetricKind.WAIST, 820.0, "2026-08-01T08:00:00Z"),
                MeasurementEntry("m2", MetricKind.WRIST, 165.0, "2026-08-01T08:00:00Z"),
            ),
        )
        runBlocking { restoreNutritionBackup(sources, backup) }
        assertEquals(
            listOf("m1", "m2"),
            sources.nutritionRepo.measurements.value.map { it.id },
        )
        sources.close()
    }

    @Test
    fun `updateMeasurement changes value and timestamp`() {
        val r = repo()
        val entry = r.logMeasurement(MetricKind.NECK, 380.0, "2026-08-01T08:00:00Z").entry
        val updated = r.updateMeasurement(entry.id, 385.0, "2026-08-02T09:00:00Z")!!
        assertEquals(385.0, updated.value, 0.0)
        assertEquals("2026-08-02T09:00:00Z", updated.loggedAtIso)
        assertEquals(MetricKind.NECK, updated.metric)

        assertRejected { r.updateMeasurement(entry.id, 900.0) }
        assertNull(r.updateMeasurement("no-such-id", 385.0))
    }

    @Test
    fun `deleteMeasurement and restoreMeasurement round-trip the original entry`() {
        val r = repo()
        val entry = r.logMeasurement(MetricKind.BODY_FAT, 180.0, "2026-08-01T08:00:00Z").entry
        assertTrue(r.deleteMeasurement(entry.id))
        assertTrue(r.measurements.value.isEmpty())
        assertFalse(r.deleteMeasurement(entry.id))

        r.restoreMeasurement(entry)
        assertEquals(entry, r.measurements.value.single())
        r.restoreMeasurement(entry)
        assertEquals(1, r.measurements.value.size)
    }

    @Test
    fun `measurementsOf and latestMeasurement filter by metric`() {
        val r = repo()
        r.logMeasurement(MetricKind.WAIST, 820.0, "2026-08-01T08:00:00Z")
        r.logMeasurement(MetricKind.WAIST, 815.0, "2026-08-03T08:00:00Z")
        r.logMeasurement(MetricKind.HIP, 990.0, "2026-08-02T08:00:00Z")

        assertEquals(2, r.measurementsOf(MetricKind.WAIST).size)
        assertEquals(815.0, r.latestMeasurement(MetricKind.WAIST)!!.value, 0.0)
        assertEquals(990.0, r.latestMeasurement(MetricKind.HIP)!!.value, 0.0)
        assertNull(r.latestMeasurement(MetricKind.NECK))
    }

    @Test
    fun `clearMeasurements empties every metric`() {
        val r = repo()
        r.logMeasurement(MetricKind.WAIST, 820.0, "2026-08-01T08:00:00Z")
        r.logWeight(75_000.0, "2026-08-01T08:00:00Z")
        assertEquals(2, r.clearMeasurements())
        assertTrue(r.measurements.value.isEmpty())
        assertTrue(r.weight.value.isEmpty())
    }

    @Test
    fun `setMetricEnabled toggles settings and keeps the journal untouched`() {
        val r = repo()
        val waist = r.logMeasurement(MetricKind.WAIST, 820.0, "2026-08-01T08:00:00Z").entry
        assertEquals(setOf(MetricKind.WEIGHT), r.settings.value.enabledMetricKinds())

        r.setMetricEnabled(MetricKind.WAIST, true)
        assertEquals(listOf("WAIST"), r.settings.value.enabledMetrics)
        assertEquals(
            setOf(MetricKind.WEIGHT, MetricKind.WAIST),
            r.settings.value.enabledMetricKinds()
        )
        r.setMetricEnabled(MetricKind.WAIST, true)
        assertEquals(listOf("WAIST"), r.settings.value.enabledMetrics)

        r.setMetricEnabled(MetricKind.WAIST, false)
        assertEquals(emptyList<String>(), r.settings.value.enabledMetrics)
        assertEquals(setOf(MetricKind.WEIGHT), r.settings.value.enabledMetricKinds())
        assertEquals(listOf(waist), r.measurementsOf(MetricKind.WAIST))
    }

    @Test
    fun `setMetricEnabled keeps the enabled list in catalog order`() {
        val r = repo()
        r.setMetricEnabled(MetricKind.NECK, true)
        r.setMetricEnabled(MetricKind.WAIST, true)
        assertEquals(listOf("WAIST", "NECK"), r.settings.value.enabledMetrics)
    }

    @Test
    fun `setMetricEnabled preserves keys from a future catalog instead of dropping them`() {
        val r = repo()
        r.updateSettings { it.copy(enabledMetrics = listOf("CALVES", "WAIST")) }
        r.setMetricEnabled(MetricKind.HIP, true)
        assertEquals(listOf("WAIST", "HIP", "CALVES"), r.settings.value.enabledMetrics)
    }

    @Test
    fun `setMetricEnabled tracks the wrist between body fat and neck`() {
        val r = repo()
        r.setMetricEnabled(MetricKind.WRIST, true)
        assertEquals(listOf("WRIST"), r.settings.value.enabledMetrics)
        r.setMetricEnabled(MetricKind.NECK, true)
        r.setMetricEnabled(MetricKind.BODY_FAT, true)
        assertEquals(listOf("BODY_FAT", "WRIST", "NECK"), r.settings.value.enabledMetrics)
        r.setMetricEnabled(MetricKind.WRIST, false)
        assertEquals(listOf("BODY_FAT", "NECK"), r.settings.value.enabledMetrics)
    }

    @Test
    fun `setMetricEnabled only rejects weight`() {
        val r = repo()
        assertRejected { r.setMetricEnabled(MetricKind.WEIGHT, true) }
        assertRejected { r.setMetricEnabled(MetricKind.WEIGHT, false) }
        assertNull(r.settings.value.enabledMetrics)

        for (kind in MeasurementCatalog.trackableKinds) {
            r.setMetricEnabled(kind, true)
        }
        assertEquals(
            MeasurementCatalog.trackableKinds.map { it.name },
            r.settings.value.enabledMetrics,
        )

        r.setMetricEnabled(MetricKind.VISCERAL_LEVEL, false)
        assertEquals(
            MeasurementCatalog.trackableKinds.map { it.name } - MetricKind.VISCERAL_LEVEL.name,
            r.settings.value.enabledMetrics,
        )
        r.setMetricEnabled(MetricKind.VISCERAL_LEVEL, true)
        assertEquals(
            MeasurementCatalog.trackableKinds.map { it.name },
            r.settings.value.enabledMetrics,
        )
    }

    @Test
    fun `logWeight lands in the measurements journal as a WEIGHT entry`() {
        val r = repo()
        val logged = r.logWeight(75_000.0, "2026-08-01T08:00:00Z").entry
        val journal = r.measurements.value.single()
        assertEquals(MetricKind.WEIGHT, journal.metric)
        assertEquals(logged.id, journal.id)
        assertEquals(logged.weightG, journal.value, 0.0)
        assertEquals(logged.idempotencyKey, journal.idempotencyKey)
    }

    @Test
    fun `restore replaces the journal from the measurements field`() {
        val sources = localSources()
        val r = sources.nutritionRepo
        r.logMeasurement(MetricKind.WAIST, 820.0, "2026-08-01T08:00:00Z")

        val backup = NutritionBackup(
            measurements = listOf(
                MeasurementEntry("m1", MetricKind.WEIGHT, 74_000.0, "2026-08-01T08:00:00Z"),
                MeasurementEntry("m2", MetricKind.HIP, 990.0, "2026-08-01T08:00:00Z"),
            ),
        )
        runBlocking { restoreNutritionBackup(sources, backup) }
        assertEquals(setOf("m1", "m2"), r.measurements.value.map { it.id }.toSet())
        assertEquals(74_000.0, r.weight.value.single().weightG, 0.0)
        sources.close()
    }
}
