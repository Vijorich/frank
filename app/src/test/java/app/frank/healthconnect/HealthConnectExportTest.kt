package app.frank.healthconnect

import app.frank.nutrition.MetricKind
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.TestRepos
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
class HealthConnectExportTest {

    private class FakeSink : HealthConnectSink {
        val weightUpserts = mutableListOf<List<ExportWeight>>()
        val waterUpserts = mutableListOf<List<ExportWater>>()
        val mealUpserts = mutableListOf<List<ExportMeal>>()
        val bodyFatUpserts = mutableListOf<List<ExportBodyFat>>()
        val deletes = mutableListOf<List<String>>()
        var failWeight = false

        /** Non-null simulates the weekly verification read. */
        var ownIds: OwnExportIds? = null

        override suspend fun upsertWeight(records: List<ExportWeight>): Boolean {
            weightUpserts += records
            return !failWeight
        }

        override suspend fun upsertWater(records: List<ExportWater>): Boolean {
            waterUpserts += records
            return true
        }

        override suspend fun upsertMeals(records: List<ExportMeal>): Boolean {
            mealUpserts += records
            return true
        }

        override suspend fun upsertBodyFat(records: List<ExportBodyFat>): Boolean {
            bodyFatUpserts += records
            return true
        }

        override suspend fun delete(clientRecordIds: List<String>): Boolean {
            deletes += clientRecordIds
            return true
        }

        override suspend fun ownExportedIds(): OwnExportIds? = ownIds
    }

    private val nowInstant = Instant.parse("2026-09-08T12:00:00Z")
    private val anHourAgo = "2026-09-08T11:00:00Z"

    private fun repo(): NutritionRepository = TestRepos.nutrition()

    private fun export(sink: FakeSink, prefs: FakePrefs, repo: NutritionRepository) =
        HealthConnectExport(sink, repo, prefs, now = { nowInstant })

    @Test
    fun `new entries export once and stamps land in the ledger`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val weight = repo.logWeight(82_000.0, anHourAgo).entry
        val water = repo.logWater(300, anHourAgo).entry
        val meal = repo.logMeal(
            NutritionRepository.MealFields(
                description = "Oatmeal",
                mealType = "breakfast",
                calories = 350.0,
                proteinG = 12.0,
                carbsG = 55.0,
                fatG = 8.0,
                fiberG = 6.0,
                sugarG = 4.0,
                caffeineMg = 0.0,
            ),
            anHourAgo,
            "meal-key",
        ).meal
        val sink = FakeSink()
        val prefs = FakePrefs()
        val engine = export(sink, prefs, repo)

        assertEquals(3, engine.run(HealthConnectTypes.write, enabled = true).written)
        assertEquals(
            listOf(weight.id),
            sink.weightUpserts.single()
                .map { it.clientRecordId.removePrefix(EXPORT_WEIGHT_PREFIX) })
        assertEquals(82_000.0, sink.weightUpserts.single().single().grams, 0.0)
        assertEquals(
            listOf(water.id),
            sink.waterUpserts.single().map { it.clientRecordId.removePrefix(EXPORT_WATER_PREFIX) })
        assertEquals(
            listOf(meal.id),
            sink.mealUpserts.single().map { it.clientRecordId.removePrefix(EXPORT_MEAL_PREFIX) })
        assertEquals(350.0, sink.mealUpserts.single().single().kcal!!, 0.0)
        assertEquals(3, prefs.ledger.size)

        // Everything is stamped: a second run is a no-op.
        assertEquals(0, engine.run(HealthConnectTypes.write, enabled = true).written)
        assertEquals(1, sink.weightUpserts.size)
        assertTrue(sink.deletes.isEmpty())
    }

    @Test
    fun `a changed entry is re-exported`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val weight = repo.logWeight(82_000.0, anHourAgo).entry
        val sink = FakeSink()
        val prefs = FakePrefs()
        val engine = export(sink, prefs, repo)
        engine.run(HealthConnectTypes.write, enabled = true).written

        repo.updateWeight(weight.id, 81_500.0)
        assertEquals(1, engine.run(HealthConnectTypes.write, enabled = true).written)
        assertEquals(81_500.0, sink.weightUpserts.last().single().grams, 0.0)
    }

    @Test
    fun `body fat exports once, imported fat is not re-exported, deletions propagate`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val fat = repo.logMeasurement(MetricKind.BODY_FAT, 210.0, anHourAgo).entry
        // An imported sample from another app must not round-trip under
        // Frank's data origin.
        repo.logMeasurement(MetricKind.BODY_FAT, 240.0, anHourAgo, "hc:body_fat:ext-1")
        val sink = FakeSink()
        val prefs = FakePrefs()
        val engine = export(sink, prefs, repo)

        assertEquals(1, engine.run(HealthConnectTypes.write, enabled = true).written)
        assertEquals(
            EXPORT_BODY_FAT_PREFIX + fat.id,
            sink.bodyFatUpserts.single().single().clientRecordId
        )
        assertEquals(210.0, sink.bodyFatUpserts.single().single().permille, 0.0)

        // Stamped: a second run is a no-op.
        assertEquals(0, engine.run(HealthConnectTypes.write, enabled = true).written)
        assertEquals(1, sink.bodyFatUpserts.size)

        // Deleting the local measurement removes the Health Connect record.
        repo.deleteMeasurement(fat.id)
        assertEquals(0, engine.run(HealthConnectTypes.write, enabled = true).written)
        assertEquals(listOf(EXPORT_BODY_FAT_PREFIX + fat.id), sink.deletes.single())
        assertFalse(prefs.ledger.containsKey(EXPORT_BODY_FAT_PREFIX + fat.id))
    }

    @Test
    fun `locally deleted entries are removed from Health Connect`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val water = repo.logWater(300, anHourAgo).entry
        val sink = FakeSink()
        val prefs = FakePrefs()
        val engine = export(sink, prefs, repo)
        engine.run(HealthConnectTypes.write, enabled = true).written
        assertTrue(sink.deletes.isEmpty())

        repo.deleteWater(water.id)
        assertEquals(0, engine.run(HealthConnectTypes.write, enabled = true).written)
        assertEquals(listOf(EXPORT_WATER_PREFIX + water.id), sink.deletes.single())
        assertFalse(prefs.ledger.containsKey(EXPORT_WATER_PREFIX + water.id))
    }

    @Test
    fun `entries older than the export window are not pushed`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val old = nowInstant - java.time.Duration.ofDays(HEALTH_CONNECT_EXPORT_DAYS + 10)
        repo.logWeight(82_000.0, old.toString())
        val sink = FakeSink()
        val engine = export(sink, FakePrefs(), repo)

        assertEquals(0, engine.run(HealthConnectTypes.write, enabled = true).written)
        assertTrue(sink.weightUpserts.isEmpty())
    }

    @Test
    fun `nothing exports without the toggle or the write permissions`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        repo.logWeight(82_000.0, anHourAgo)
        val sink = FakeSink()
        val engine = export(sink, FakePrefs(), repo)

        assertEquals(0, engine.run(HealthConnectTypes.write, enabled = false).written)
        assertEquals(
            0,
            engine.run(HealthConnectTypes.write.drop(1).toSet(), enabled = true).written
        )
        assertTrue(sink.weightUpserts.isEmpty())
    }

    @Test
    fun `imported external water and weight are not re-exported to Health Connect`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        repo.logWater(300, anHourAgo) // Frank's own glass
        repo.logWater(900, anHourAgo, "hc:water:2026-09-08") // imported from another app
        repo.logWeight(82_000.0, anHourAgo) // Frank's own weigh-in
        repo.logWeight(155_800.0, anHourAgo, "hc:weight:ext-1") // imported from another app
        val sink = FakeSink()
        val prefs = FakePrefs()
        val engine = export(sink, prefs, repo)

        assertEquals(2, engine.run(HealthConnectTypes.write, enabled = true).written)
        assertEquals(300, sink.waterUpserts.single().single().ml)
        assertEquals(82_000.0, sink.weightUpserts.single().single().grams, 0.0)
        assertEquals(2, prefs.ledger.size)
    }

    @Test
    fun `a failed upsert leaves the ledger unstamped for a retry`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        repo.logWeight(82_000.0, anHourAgo)
        repo.logWater(300, anHourAgo)
        val sink = FakeSink()
        val prefs = FakePrefs()
        val engine = export(sink, prefs, repo)

        sink.failWeight = true
        val failedOutcome = engine.run(HealthConnectTypes.write, enabled = true)
        assertEquals(1, failedOutcome.written)
        // A failed family upsert leaves the pass incomplete — never an empty
        // "everything worked" result.
        assertFalse(failedOutcome.complete)
        assertFalse(prefs.ledger.keys.any { it.startsWith(EXPORT_WEIGHT_PREFIX) })
        assertTrue(prefs.ledger.keys.any { it.startsWith(EXPORT_WATER_PREFIX) })

        sink.failWeight = false
        assertEquals(1, engine.run(HealthConnectTypes.write, enabled = true).written)
        assertTrue(prefs.ledger.keys.any { it.startsWith(EXPORT_WEIGHT_PREFIX) })
    }

    @Test
    fun `a re-exported change carries a strictly higher version`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val weight = repo.logWeight(82_000.0, anHourAgo).entry
        val sink = FakeSink()
        val prefs = FakePrefs()
        val engine = export(sink, prefs, repo)
        engine.run(HealthConnectTypes.write, enabled = true).written
        val firstVersion = sink.weightUpserts.single().single().clientRecordVersion

        // Health Connect upserts on clientRecordId only when the version is
        // higher; with a frozen test clock the retry derives it from the
        // last issued one instead of re-using the same millisecond.
        repo.updateWeight(weight.id, 81_500.0)
        assertEquals(1, engine.run(HealthConnectTypes.write, enabled = true).written)
        val secondVersion = sink.weightUpserts.last().single().clientRecordVersion
        assertTrue("expected $secondVersion > $firstVersion", secondVersion > firstVersion)
    }

    @Test
    fun `a record deleted upstream is re-published by the weekly verification`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val weight = repo.logWeight(82_000.0, anHourAgo).entry
        val sink = FakeSink()
        val prefs = FakePrefs()
        val engine = export(sink, prefs, repo)
        assertEquals(1, engine.run(HealthConnectTypes.write, enabled = true).written)
        val stamp = prefs.ledger.getValue(EXPORT_WEIGHT_PREFIX + weight.id)

        // The Health Connect side lost the record (user-side deletion or a
        // cleared store): the stamps never changed, so only the verification
        // read can notice — the entry re-publishes with a bumped version.
        sink.ownIds = OwnExportIds()
        assertEquals(1, engine.run(HealthConnectTypes.write, enabled = true).written)
        assertEquals(2, sink.weightUpserts.size)
        val republished = sink.weightUpserts.last().single()
        assertEquals(EXPORT_WEIGHT_PREFIX + weight.id, republished.clientRecordId)
        assertEquals(82_000.0, republished.grams, 0.0)
        assertTrue(republished.clientRecordVersion > parseVersionOf(stamp))

        // The re-publish re-stamped the ledger: the next run is a no-op even
        // though the (empty) own-record set still disagrees.
        assertEquals(0, engine.run(HealthConnectTypes.write, enabled = true).written)
        assertEquals(2, sink.weightUpserts.size)
    }

    @Test
    fun `a failed forced re-publish retries on the very next run`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        repo.logWeight(82_000.0, anHourAgo)
        val sink = FakeSink()
        val prefs = FakePrefs()
        val engine = export(sink, prefs, repo)
        assertEquals(1, engine.run(HealthConnectTypes.write, enabled = true).written)

        // The Health Connect side lost the record and the re-publish attempt
        // fails (transient): the verification watermark must NOT advance, or
        // the missing record would wait a full week for the next retry.
        sink.ownIds = OwnExportIds()
        sink.failWeight = true
        val failed = engine.run(HealthConnectTypes.write, enabled = true)
        assertEquals(0, failed.written)
        assertFalse(failed.complete)
        assertEquals("the failed verification must retry next run", null, prefs.lastExportVerifyIso)

        // The very next run re-verifies, re-flags and re-publishes; only then
        // does the watermark advance.
        sink.failWeight = false
        val retried = engine.run(HealthConnectTypes.write, enabled = true)
        assertEquals(1, retried.written)
        assertTrue(retried.complete)
        assertEquals(nowInstant.toString(), prefs.lastExportVerifyIso)
    }

    @Test
    fun `a meal edit to its name or type is re-exported`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val meal = repo.logMeal(
            NutritionRepository.MealFields(
                description = "Oatmeal",
                mealType = "breakfast",
                calories = 350.0,
                proteinG = 12.0,
                carbsG = 55.0,
                fatG = 8.0,
                fiberG = 6.0,
                sugarG = 4.0,
                caffeineMg = 0.0,
            ),
            anHourAgo,
            "meal-key",
        ).meal
        val sink = FakeSink()
        val engine = export(sink, FakePrefs(), repo)
        assertEquals(1, engine.run(HealthConnectTypes.write, enabled = true).written)

        // The stamp must cover every exported field: renaming the meal (or
        // moving it to lunch) re-exports even though the numbers did not move.
        repo.updateMeal(meal.id) { it.copy(description = "Porridge", mealType = "lunch") }
        assertEquals(1, engine.run(HealthConnectTypes.write, enabled = true).written)
        assertEquals("Porridge", sink.mealUpserts.last().single().name)
        assertEquals("lunch", sink.mealUpserts.last().single().mealType)
    }

    /** The version suffix of a ledger value ("stamp|version"). */
    private fun parseVersionOf(ledgerValue: String): Long {
        val sep = ledgerValue.lastIndexOf('|')
        return if (sep < 0) 0L else ledgerValue.substring(sep + 1).toLongOrNull() ?: 0L
    }
}
