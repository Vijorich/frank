package app.frank.nutrition

import androidx.test.core.app.ApplicationProvider
import app.frank.db.AppDatabase
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.db.closeAndReopen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class MeasurementsStoreTest {

    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()

    private class Ctx(dir: File) {
        val file = File(dir, "frank.db")
        var db: AppDatabase = TestDb.file(dir)
            private set

        fun reopen(): AppDatabase {
            db = db.closeAndReopen(file)
            return db
        }
    }

    private fun freshCtx(): Ctx =
        Ctx(File(context.cacheDir, "mstore-" + System.nanoTime()).apply { mkdirs() })

    @Test
    fun `fresh store has no measurements and persists only to the db`() {
        val ctx = freshCtx()
        val store = TestStores.nutrition(ctx.db)
        assertTrue(store.measurements.value.isEmpty())
        assertTrue(store.weight.value.isEmpty())

        store.updateMeasurements {
            it + MeasurementEntry(
                "m1",
                MetricKind.WAIST,
                810.0,
                "2026-08-01T08:00:00Z"
            )
        }
        runBlocking { store.flush() }

        assertTrue(ctx.file.exists())
    }

    @Test
    fun `weight updates go through the measurements journal`() {
        val ctx = freshCtx()
        val store = TestStores.nutrition(ctx.db)
        store.updateMeasurements {
            it + MeasurementEntry(
                "m1",
                MetricKind.WAIST,
                810.0,
                "2026-08-01T08:00:00Z"
            )
        }
        store.updateWeight { it + WeightEntry("w9", 80_000.0, "2026-06-22T09:00:00Z") }

        assertEquals(2, store.measurements.value.size)
        assertEquals(80_000.0, store.weight.value.single().weightG, 0.0)

        store.updateWeight { list -> list.filterNot { it.id == "w9" } }
        assertTrue(store.weight.value.isEmpty())
        assertEquals(1, store.measurements.value.size)
        assertEquals(MetricKind.WAIST, store.measurements.value.single().metric)

        runBlocking { store.flush() }
        val reloaded = TestStores.nutrition(ctx.reopen())
        assertEquals(MetricKind.WAIST, reloaded.measurements.value.single().metric)
        assertTrue(reloaded.weight.value.isEmpty())
    }

    @Test
    fun `measurements reload sorted by loggedAtIso`() {
        val ctx = freshCtx()
        val store = TestStores.nutrition(ctx.db)
        store.updateMeasurements {
            listOf(
                MeasurementEntry("m2", MetricKind.WAIST, 810.0, "2026-08-02T08:00:00Z"),
                MeasurementEntry("m1", MetricKind.NECK, 380.0, "2026-08-01T08:00:00Z"),
            )
        }
        runBlocking { store.flush() }
        val reloaded = TestStores.nutrition(ctx.reopen())
        assertEquals(listOf("m1", "m2"), reloaded.measurements.value.map { it.id })
    }

    @Test
    fun `measurement updates keep the weight projection in sync`() {
        val store = TestStores.nutrition(TestDb.inMemory())
        store.updateWeight { it + WeightEntry("w1", 80_000.0, "2026-06-22T09:00:00Z") }
        store.updateMeasurements {
            it + MeasurementEntry(
                "m1",
                MetricKind.NECK,
                380.0,
                "2026-06-23T09:00:00Z"
            )
        }
        assertEquals(1, store.weight.value.size)
        assertEquals(2, store.measurements.value.size)
    }

    @Test
    fun `no-op weight updates do not rewrite the journal`() {
        val store = TestStores.nutrition(TestDb.inMemory())
        val entry = WeightEntry("w1", 80_000.0, "2026-06-22T09:00:00Z")
        store.updateWeight { it + entry }
        store.updateWeight { it }
        assertEquals(listOf(entry), store.weight.value)
    }
}
