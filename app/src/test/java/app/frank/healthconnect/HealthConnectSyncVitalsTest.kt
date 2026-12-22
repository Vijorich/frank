package app.frank.healthconnect

import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.health.HealthProfileRepository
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
import java.time.LocalDate
import java.time.ZoneId

/** Hydration import, cycle tracking and the extended day-metric set. */
@RunWith(RobolectricTestRunner::class)
class HealthConnectSyncVitalsTest {

    private val zone: ZoneId = ZoneId.of("UTC")
    private val nowInstant = Instant.parse("2026-09-08T12:00:00Z")
    private val today: LocalDate = LocalDate.of(2026, 9, 8)

    private fun repo(): NutritionRepository =
        // Hydration import is a water-tracking surface: keep it on under test.
        TestRepos.nutrition()
            .apply { updateSettings { it.copy(waterTrackingEnabled = true) } }

    private fun engine(
        source: FakeSource,
        repo: NutritionRepository,
        cycle: CycleTrackingPort = FakeCycle(),
    ) = HealthConnectSync(
        source,
        repo,
        HealthProfileRepository(TestStores.health(TestDb.inMemory())),
        FakePrefs(),
        cycle,
        now = { nowInstant },
    )

    @Test
    fun `external hydration lands as one water entry per day and refreshes in place`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val source = FakeSource(
            hydration = mapOf(today.toString() to 900L, today.minusDays(1).toString() to 500L),
        )
        val sync = engine(source, repo)
        val result = sync.sync()

        assertEquals(2, result.imported)
        val entries = repo.water.value.filter { it.idempotencyKey.startsWith("hc:water:") }
        assertEquals(2, entries.size)
        assertEquals(900, repo.waterOn(today.toString()).sumOf { it.amountMl })

        // A mid-day update of today's external total replaces, not stacks.
        source.hydration = mapOf(today.toString() to 1_200L, today.minusDays(1).toString() to 500L)
        sync.sync()
        assertEquals(1_200, repo.waterOn(today.toString()).sumOf { it.amountMl })
        assertEquals(500, repo.waterOn(today.minusDays(1).toString()).sumOf { it.amountMl })
    }

    @Test
    fun `days whose external sources disappear lose their imported water`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val source = FakeSource(hydration = mapOf(today.toString() to 700L))
        val sync = engine(source, repo)
        sync.sync()
        assertEquals(700, repo.waterOn(today.toString()).sumOf { it.amountMl })

        source.hydration = emptyMap()
        val result = sync.sync()
        assertTrue(repo.water.value.none { it.idempotencyKey.startsWith("hc:water:") })
        assertEquals(1, result.removed)
    }

    @Test
    fun `a failed hydration read keeps the imported entries`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val source = FakeSource(hydration = mapOf(today.toString() to 700L))
        val sync = engine(source, repo)
        sync.sync()

        source.hydration = null // read failed — not "sources disappeared"
        sync.sync()
        assertEquals(700, repo.waterOn(today.toString()).sumOf { it.amountMl })
    }

    @Test
    fun `a refreshed hydration total counts as updated`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val source = FakeSource(hydration = mapOf(today.toString() to 700L))
        val sync = engine(source, repo)
        sync.sync()

        source.hydration = mapOf(today.toString() to 900L)
        val result = sync.sync()
        assertEquals(900, repo.waterOn(today.toString()).sumOf { it.amountMl })
        assertEquals(1, result.updated)
    }

    @Test
    fun `manual water and imported hydration coexist`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        // Pinned to the fake "today": logWaterNow would stamp the real clock.
        repo.logWater(250, today.atTime(10, 0).atZone(zone).toInstant().toString())
        val source = FakeSource(hydration = mapOf(today.toString() to 400L))
        engine(source, repo).sync()

        assertEquals(650, repo.waterOn(today.toString()).sumOf { it.amountMl })
    }

    @Test
    fun `turning water tracking back on forces the full hydration re-read`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val source = FakeSource(hydration = mapOf(today.toString() to 700L))
        val sync = engine(source, repo)
        sync.sync()
        assertEquals(700, repo.waterOn(today.toString()).sumOf { it.amountMl })

        // Tracking off: the hydration group is deliberately skipped (its
        // token advances) while external water keeps accumulating upstream.
        repo.updateSettings { it.copy(waterTrackingEnabled = false) }
        source.hydration = mapOf(today.toString() to 1_200L)
        sync.sync()

        // Tracking back on: the pass scope signature changed (it carries the
        // tracking flag), so the next pass is a full authoritative read —
        // the skipped accumulation is recovered, not lost to the fast path.
        repo.updateSettings { it.copy(waterTrackingEnabled = true) }
        val result = sync.sync()
        assertEquals(1_200, repo.waterOn(today.toString()).sumOf { it.amountMl })
        assertTrue(result.complete)
    }

    @Test
    fun `the extended day metrics import with hc keys`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        repo.setMetricEnabled(MetricKind.STRENGTH_MINUTES, true)
        repo.setMetricEnabled(MetricKind.TOTAL_CALORIES, true)
        repo.setMetricEnabled(MetricKind.VO2_MAX, true)
        repo.setMetricEnabled(MetricKind.HRV_RMSSD, true)
        val source = FakeSource(
            activity = mapOf(
                today.toString() to DayActivity(
                    strengthMinutes = 45,
                    totalCalories = 2_760.0,
                    vo2Max = 43.5,
                    hrvRmssd = 58.0,
                ),
            ),
        )
        engine(source, repo).sync()

        assertEquals(45.0, repo.measurementsOf(MetricKind.STRENGTH_MINUTES).single().value, 0.0)
        assertEquals(2_760.0, repo.measurementsOf(MetricKind.TOTAL_CALORIES).single().value, 0.0)
        assertEquals(43.5, repo.measurementsOf(MetricKind.VO2_MAX).single().value, 0.0)
        assertEquals(58.0, repo.measurementsOf(MetricKind.HRV_RMSSD).single().value, 0.0)
        assertTrue(
            repo.measurementsOf(MetricKind.TOTAL_CALORIES).single()
                .idempotencyKey.startsWith("hc:total_calories:")
        )
    }

    @Test
    fun `cycle tracking reads periods only when the opt-in is on`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val source = FakeSource(periodStarts = listOf("2026-08-01", "2026-08-29", "2026-09-05"))
        val cycle = FakeCycle()
        val sync = engine(source, repo, cycle)

        sync.sync()
        assertTrue(cycle.periodStartsIso.isEmpty())

        cycle.enabled = true
        sync.sync()
        assertEquals(listOf("2026-08-01", "2026-08-29", "2026-09-05"), cycle.periodStartsIso)
    }

    @Test
    fun `a failed period read keeps the stored starts`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val source = FakeSource(periodStarts = listOf("2026-08-01", "2026-08-29"))
        val cycle = FakeCycle()
        val sync = engine(source, repo, cycle)

        cycle.enabled = true
        sync.sync()
        assertEquals(listOf("2026-08-01", "2026-08-29"), cycle.periodStartsIso)

        source.periodStarts = null // read failed — the stored history survives
        sync.sync()
        assertEquals(listOf("2026-08-01", "2026-08-29"), cycle.periodStartsIso)
    }

    @Test
    fun `menstruation permission gates the cycle read`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val source = FakeSource(periodStarts = listOf("2026-08-01"))
        val cycle = FakeCycle()
        val sync = engine(source, repo, cycle)

        // A granted read imports the dates.
        cycle.enabled = true
        sync.sync(grantedRead = HealthConnectTypes.allRead)
        assertEquals(listOf("2026-08-01"), cycle.periodStartsIso)

        // A revoked menstruation permission opts the feature out: the stored
        // starts are erased and the toggle turns off.
        cycle.enabled = true
        cycle.periodStartsIso = listOf("2026-08-01")
        sync.sync(grantedRead = HealthConnectTypes.read) // sheet set: no menstruation
        assertTrue(cycle.periodStartsIso.isEmpty())
        assertFalse(cycle.enabled)

        // Re-enabling after a re-grant imports the dates back.
        cycle.enabled = true
        sync.sync(grantedRead = HealthConnectTypes.allRead)
        assertEquals(listOf("2026-08-01"), cycle.periodStartsIso)
    }

    @Test
    fun `a male profile disables and clears the cycle context without reading`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val profiles = HealthProfileRepository(
            TestStores.health(TestDb.inMemory()),
            FakeCycle(),
        ).apply { update { it.copy(sex = app.frank.health.Sex.MALE) } }
        val cycle = FakeCycle().apply {
            enabled = true
            periodStartsIso = listOf("2026-08-01")
            flowLogIso = listOf("2026-08-01|medium")
        }
        val source = FakeSource(periodStarts = listOf("2026-09-01"))
        val sync = HealthConnectSync(source, repo, profiles, FakePrefs(), cycle, now = { nowInstant })

        sync.sync(grantedRead = HealthConnectTypes.allRead)

        assertFalse(cycle.enabled)
        assertTrue(cycle.periodStartsIso.isEmpty())
        assertTrue(cycle.flowLogIso.isEmpty())
        assertEquals(0, source.periodReadCalls)
    }

    @Test
    fun `overlapping strength sessions count their union once`() {
        val t0 = Instant.parse("2026-10-01T17:00:00Z")
        fun at(minutes: Long) = t0.plusSeconds(minutes * 60)
        // A watch writing both a generic and a strength-typed session for the
        // same workout must not double-count the overlap.
        assertEquals(
            90L + 30L,
            mergedStrengthMinutes(
                listOf(
                    at(0) to at(60),
                    at(30) to at(90), // overlaps the first
                    at(200) to at(230), // disjoint block
                )
            ),
        )
        // A fully contained duplicate adds nothing.
        assertEquals(60L, mergedStrengthMinutes(listOf(at(0) to at(60), at(10) to at(20))))
        assertEquals(0L, mergedStrengthMinutes(emptyList()))
    }
}
