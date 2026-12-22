package app.frank.nutrition

import androidx.test.core.app.ApplicationProvider
import app.frank.backup.FullBackupSources
import app.frank.backup.local
import app.frank.db.TestDb
import app.frank.db.TestStores
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
class NutritionRepositoryTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun repo(): NutritionRepository = TestRepos.nutrition()

    private fun localSources(): FullBackupSources {
        val dir = File.createTempFile("nrestore", "test").apply { delete(); mkdirs() }
        return FullBackupSources.local(context, dir)
    }

    @Test
    fun `logWeight dedups identical replays`() {
        val r = repo()
        val first = r.logWeight(75000.0, "2026-06-20T14:30:00Z")
        val second = r.logWeight(75000.0, "2026-06-20T14:30:00Z")
        assertFalse(first.deduplicated)
        assertTrue(second.deduplicated)
        assertEquals(first.entry.id, second.entry.id)
        assertEquals(1, r.weight.value.size)
    }

    @Test
    fun `logWater dedups identical replays`() {
        val r = repo()
        val first = r.logWater(500, "2026-06-20T14:30:00Z")
        val second = r.logWater(500, "2026-06-20T14:30:00Z")
        assertFalse(first.deduplicated)
        assertTrue(second.deduplicated)
        assertEquals(first.entry.id, second.entry.id)
        assertEquals(1, r.water.value.size)
    }

    @Test
    fun `clearX empties the tables`() {
        val r = repo()
        r.logWeight(75000.0, "2026-06-20T14:30:00Z")
        r.logWater(500, "2026-06-20T14:30:00Z")
        r.logMeal(
            NutritionRepository.MealFields(
                "porridge",
                "breakfast",
                300.0,
                null,
                null,
                null,
                null,
                null,
                null,
                null
            ),
            "2026-06-20T14:30:00Z",
            "",
        )
        assertEquals(3, r.clearMeals() + r.clearWater() + r.clearMeasurements())
        assertEquals(0, r.meals.value.size)
        assertEquals(0, r.water.value.size)
        assertEquals(0, r.weight.value.size)
    }

    @Test
    fun `restore replaces all tables`() {
        val sources = localSources()
        val r = sources.nutritionRepo
        r.logWeight(70000.0, "2026-06-20T14:30:00Z")
        r.logWater(300, "2026-06-20T14:30:00Z")

        val backup = NutritionBackup(
            meals = listOf(
                Meal(
                    id = "m1",
                    description = "restored",
                    mealType = "lunch",
                    loggedAtIso = "2026-06-20T14:30:00Z"
                )
            ),
            water = listOf(WaterEntry("w9", 999, "2026-06-20T14:30:00Z")),
            goals = NutritionGoals(dailyCalories = 1800.0),
        )
        runBlocking { restoreNutritionBackup(sources, backup) }
        assertEquals(1, r.meals.value.size)
        assertEquals(1, r.water.value.size)
        assertEquals(0, r.weight.value.size)
        assertEquals(1800.0, r.goals.value.dailyCalories!!, 0.0)
        sources.close()
    }

    @Test
    fun `addMemory normalizes text and rejects blank or oversized facts`() {
        val r = repo()
        val saved = r.addMemory("  likes   oats  ")
        assertEquals("likes oats", saved.entry.text)

        var thrown = false
        try {
            r.addMemory("   ")
        } catch (e: IllegalArgumentException) {
            thrown = true
        }
        assertTrue(thrown)

        thrown = false
        try {
            r.addMemory("x".repeat(NutritionRepository.MAX_MEMORY_TEXT_LEN + 1))
        } catch (e: IllegalArgumentException) {
            thrown = true
        }
        assertTrue(thrown)
        assertEquals(1, r.memory.value.size)
    }

    @Test
    fun `addMemory dedups normalized duplicates`() {
        val r = repo()
        val first = r.addMemory("Likes Oats")
        val second = r.addMemory("likes oats")
        assertFalse(first.duplicated)
        assertTrue(second.duplicated)
        assertEquals(first.entry.id, second.entry.id)
        assertEquals(1, r.memory.value.size)
    }

    @Test
    fun `addMemory keeps newest first order`() {
        val r = repo()
        val a = r.addMemory("older").entry
        val b = r.addMemory("newer").entry
        assertEquals(listOf(b.id, a.id), r.memory.value.map { it.id })
    }

    @Test
    fun `addMemory orders by parsed instant, not the raw ISO string`() {
        val store = TestStores.nutrition(TestDb.inMemory())
        val r = NutritionRepository(store)
        // Instant.now() writes fractional seconds; a truncated timestamp has none, and
        // as raw strings "…T10:00:30Z" sorts AFTER "…T10:00:30.500Z" although it is earlier.
        store.updateMemory {
            listOf(
                MemoryEntry("whole", "whole-second fact", "2026-07-01T10:00:30Z"),
                MemoryEntry("fractional", "fractional-second fact", "2026-07-01T10:00:30.500Z"),
            )
        }

        r.addMemory("another fact")

        val ids = r.memory.value.map { it.id }
        assertTrue(ids.indexOf("fractional") < ids.indexOf("whole"))
    }

    @Test
    fun `updateMemoryText replaces text stamps updatedAt and dedups against others`() {
        val r = repo()
        val a = r.addMemory("likes oats").entry
        val updated = r.updateMemoryText(a.id, "loves  oatmeal")!!
        assertFalse(updated.duplicated)
        assertEquals("loves oatmeal", updated.entry.text)
        assertEquals(a.id, updated.entry.id)
        assertEquals(a.createdAtIso, updated.entry.createdAtIso)
        assertTrue(updated.entry.updatedAtIso != null)

        val b = r.addMemory("prefers tea").entry
        val ontoDuplicate = r.updateMemoryText(a.id, "prefers tea")!!
        assertTrue(ontoDuplicate.duplicated)
        assertEquals(b.id, ontoDuplicate.entry.id)
        assertEquals("loves oatmeal", r.memory.value.first { it.id == a.id }.text)
    }

    @Test
    fun `updateMemoryText returns null for unknown id`() {
        val r = repo()
        assertEquals(null, r.updateMemoryText("nope", "whatever"))
    }

    @Test
    fun `clearMemory removes everything`() {
        val r = repo()
        r.addMemory("a")
        r.addMemory("b")
        assertEquals(2, r.clearMemory())
        assertEquals(0, r.memory.value.size)
    }

    @Test
    fun `resolveMemoryId matches full id then any unique id prefix`() {
        val r = repo()
        val entry = r.addMemory("likes oats").entry
        assertEquals(entry.id, r.resolveMemoryId(entry.id)?.id)
        assertEquals(entry.id, r.resolveMemoryId(entry.shortId)?.id)
        // A unique prefix shorter than the bracketed short id resolves too.
        assertEquals(entry.id, r.resolveMemoryId(entry.shortId.take(4))?.id)
        assertEquals(null, r.resolveMemoryId("zzzz"))
        assertFalse(r.memoryNotFound(entry.shortId.take(4)).contains("matches several entries"))
    }

    @Test
    fun `resolveMemoryId reports ambiguity when several entries share a prefix`() {
        val sources = localSources()
        val backup = NutritionBackup(
            memory = listOf(
                MemoryEntry("fact-alpha-1", "first fact", "2026-06-20T14:30:00Z"),
                MemoryEntry("fact-beta-2", "second fact", "2026-06-20T14:31:00Z"),
            ),
        )
        runBlocking { restoreNutritionBackup(sources, backup) }
        val r = sources.nutritionRepo
        // The shared prefix resolves to neither entry…
        assertEquals(null, r.resolveMemoryId("fact"))
        assertTrue(r.memoryNotFound("fact").contains("matches several entries"))
        assertTrue(r.memoryNotFound("fact").contains("matches several entries"))
        // …while a longer unique prefix and the full ids still resolve.
        assertEquals("fact-alpha-1", r.resolveMemoryId("fact-a")?.id)
        assertEquals("fact-beta-2", r.resolveMemoryId("fact-b")?.id)
        assertEquals("fact-alpha-1", r.resolveMemoryId("fact-alpha-1")?.id)
        assertEquals(null, r.resolveMemoryId("nope"))
        assertFalse(r.memoryNotFound("nope").contains("matches several entries"))
        assertEquals("Memory entry not found: nope", r.memoryNotFound("nope"))
        sources.close()
    }

    @Test
    fun `restore skips oversized memory entries and caps text`() {
        val sources = localSources()
        val backup = NutritionBackup(
            memory = listOf(
                MemoryEntry("m-ok", "  padded   fact  ", "2026-06-20T14:30:00Z"),
                MemoryEntry("m-big", "z".repeat(10_000), "2026-06-20T14:31:00Z"),
                MemoryEntry("m-blank", "   ", "2026-06-20T14:32:00Z"),
            ),
        )
        runBlocking { restoreNutritionBackup(sources, backup) }
        assertEquals(listOf("padded fact"), sources.nutritionRepo.memory.value.map { it.text })
        sources.close()
    }

    @Test
    fun `logMeasurements writes the batch and dedups a replayed row`() {
        val r = repo()
        val logged = r.logMeasurements(
            listOf(
                MeasurementInput(MetricKind.STEPS, 8_000.0, "2026-06-20T23:59:00Z", "hc:steps:a"),
                MeasurementInput(MetricKind.STEPS, 9_000.0, "2026-06-21T23:59:00Z", "hc:steps:b"),
            ),
        )
        assertEquals(listOf(false, false), logged.map { it.deduplicated })
        assertEquals(2, r.measurements.value.size)

        // A replayed pass resolves against the read-model and reports the
        // existing rows instead of stacking a second copy.
        val replay = r.logMeasurements(
            listOf(MeasurementInput(MetricKind.STEPS, 8_000.0, "2026-06-20T23:59:00Z", "hc:steps:a")),
        )
        assertTrue(replay.single().deduplicated)
        assertEquals(logged.first().entry.id, replay.single().entry.id)
        assertEquals(2, r.measurements.value.size)
    }

    @Test
    fun `bulk deletes remove a whole batch in one call`() {
        val r = repo()
        val first = r.logMeasurement(MetricKind.NECK, 380.0, "2026-06-20T08:00:00Z", "hc:neck:1").entry
        val second = r.logMeasurement(MetricKind.NECK, 390.0, "2026-06-21T08:00:00Z", "hc:neck:2").entry
        r.logMeasurement(MetricKind.WAIST, 810.0, "2026-06-20T08:00:00Z", "manual")
        assertEquals(2, r.deleteMeasurements(listOf(first.id, second.id)))

        val weight = r.logWeight(80_000.0, "2026-06-20T07:00:00Z", "hc:weight:1").entry
        assertEquals(1, r.deleteWeights(listOf(weight.id)))
        assertTrue(r.weight.value.isEmpty())
        assertEquals(1, r.measurements.value.size)
    }

    @Test
    fun `removeEntriesWhere clears measurements water and the weight projection at once`() {
        val r = repo()
        r.logMeasurement(MetricKind.STEPS, 8_000.0, "2026-06-20T23:59:00Z", "hc:steps:a")
        r.logMeasurement(MetricKind.WAIST, 810.0, "2026-06-20T08:00:00Z", "manual")
        r.logWeight(80_000.0, "2026-06-20T07:00:00Z", "hc:weight:1")
        r.logWeight(81_000.0, "2026-06-21T07:00:00Z", "manual")
        r.logWater(700, "2026-06-20T23:59:00Z", "hc:water:a")
        r.logWater(250, "2026-06-20T10:00:00Z", "manual")

        assertEquals(3, r.removeEntriesWhere { it.startsWith("hc:") })
        // The manual waist and the manual weight survive together: the weight
        // rows live in the measurements table, so both tables are one removal.
        assertEquals(
            setOf(MetricKind.WAIST, MetricKind.WEIGHT),
            r.measurements.value.map { it.metric }.toSet(),
        )
        assertEquals(listOf("manual"), r.weight.value.map { it.idempotencyKey })
        assertEquals(listOf("manual"), r.water.value.map { it.idempotencyKey })
    }
}
