package app.frank.healthconnect

import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.health.HealthProfileRepository
import app.frank.nutrition.MetricKind
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.dayKeyOrNull
import app.frank.nutrition.enabledMetricKinds
import app.frank.nutrition.TestRepos
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
class HealthConnectSyncTest {

    private val zone: ZoneId = ZoneId.of("UTC")
    private val nowInstant = Instant.parse("2026-09-08T12:00:00Z")
    private val today: LocalDate = LocalDate.of(2026, 9, 8)
    private val yesterday: LocalDate = today.minusDays(1)

    private fun repo(): NutritionRepository = TestRepos.nutrition()

    private fun profileRepo(): HealthProfileRepository =
        HealthProfileRepository(TestStores.health(TestDb.inMemory()))

    private fun sync(
        source: FakeSource,
        prefs: FakePrefs = FakePrefs(),
        repo: NutritionRepository = repo(),
        profileRepo: HealthProfileRepository? = profileRepo(),
    ) = HealthConnectSync(source, repo, profileRepo, prefs, now = { nowInstant })

    @Test
    fun `imports per-day metrics, body samples and weights with idempotent keys`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val source = FakeSource(
            activity = mapOf(
                today.toString() to DayActivity(
                    steps = 8_234,
                    activeMinutes = 43,
                    activeCalories = 512.0,
                    restingHeartRate = 58,
                ),
                yesterday.toString() to DayActivity(steps = 9_001),
            ),
            samples = listOf(
                BodySample(MetricKind.WEIGHT, 82_500.0, "2026-09-08T07:00:00Z", "record-1"),
                BodySample(MetricKind.BODY_FAT, 210.0, "2026-09-08T07:00:00Z", "record-2"),
            ),
        )
        val prefs = FakePrefs()
        sync(source, prefs, repo).sync()

        val steps = repo.measurementsOf(MetricKind.STEPS)
        assertEquals(2, steps.size)
        assertEquals(
            8_234.0,
            steps.first { dayKeyOrNull(it.loggedAtIso, zone) == today.toString() }.value,
            0.0
        )
        assertTrue(steps.all { it.idempotencyKey.startsWith("hc:steps:") })
        assertEquals(43.0, repo.measurementsOf(MetricKind.ACTIVE_MINUTES).single().value, 0.0)
        assertEquals(512.0, repo.measurementsOf(MetricKind.ACTIVE_CALORIES).single().value, 0.0)
        assertEquals(210.0, repo.measurementsOf(MetricKind.BODY_FAT).single().value, 0.0)
        assertEquals(
            "hc:body_fat:record-2",
            repo.measurementsOf(MetricKind.BODY_FAT).single().idempotencyKey
        )
        val weight = repo.weight.value.single()
        assertEquals(82_500.0, weight.weightG, 0.0)
        assertEquals("hc:weight:record-1", weight.idempotencyKey)
        assertEquals(nowInstant.toString(), prefs.lastSyncIso)
        assertEquals(ChangeTokens("token-1", "token-1", "token-1"), prefs.changeTokens)
    }

    @Test
    fun `clearing the change tokens with deleted imports restores the window on the next sync`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val prefs = FakePrefs()
        val source = FakeSource(
            activity = mapOf(today.toString() to DayActivity(sleepMinutes = 660)),
        )
        val engine = sync(source, prefs, repo)
        engine.sync()
        assertEquals(660.0, repo.measurementsOf(MetricKind.SLEEP_MINUTES).single().value, 0.0)

        // Deleting imported data clears the entries and resets the sync state
        // (the change tokens in particular); the next sync must then be an
        // authoritative window pass rather than an empty change stream.
        repo.removeEntriesWhere(::isHealthConnectEntry)
        prefs.changeTokens = null
        prefs.lastSyncIso = null
        prefs.lastSyncZone = null
        prefs.lastEnabledMetrics = null
        source.requestedDayLists.clear()

        val result = engine.sync()

        assertEquals(660.0, repo.measurementsOf(MetricKind.SLEEP_MINUTES).single().value, 0.0)
        assertEquals(1, result.imported)
        assertEquals(listOf(today.minusDays(29), today), listOf(
            source.requestedDayLists.single().first(),
            source.requestedDayLists.single().last(),
        ))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `removing imports waits for an in-flight pass and resets the sync state`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val prefs = FakePrefs()
        val base = FakeSource(activity = mapOf(today.toString() to DayActivity(sleepMinutes = 660)))
        var gated = false
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val source = object : HealthConnectSource by base {
            override suspend fun readDayActivity(
                days: List<LocalDate>,
                zone: ZoneId,
                metrics: Set<MetricKind>,
            ): DayActivityRead {
                if (gated) {
                    entered.complete(Unit)
                    release.await()
                }
                return base.readDayActivity(days, zone, metrics)
            }
        }
        val engine = HealthConnectSync(source, repo, profileRepo(), prefs, now = { nowInstant })
        engine.sync()
        assertTrue(repo.measurementsOf(MetricKind.SLEEP_MINUTES).isNotEmpty())
        val tokensBefore = prefs.changeTokens

        gated = true
        val pass = launch { engine.sync() }
        entered.await()
        var removed = 0
        val removal = launch {
            engine.removeImportedEntries {
                removed = repo.removeEntriesWhere(::isHealthConnectEntry)
            }
        }
        runCurrent()
        // The pass holds the mutex: removal must not touch entries or prefs yet.
        assertEquals(0, removed)
        assertTrue(repo.measurementsOf(MetricKind.SLEEP_MINUTES).isNotEmpty())
        assertEquals(tokensBefore, prefs.changeTokens)
        assertTrue(prefs.autoSync)

        release.complete(Unit)
        pass.join()
        removal.join()

        assertEquals(1, removed)
        assertTrue(repo.measurementsOf(MetricKind.SLEEP_MINUTES).isEmpty())
        assertFalse(prefs.autoSync)
        assertNull(prefs.changeTokens)
        assertNull(prefs.lastSyncIso)
        assertNull(prefs.lastSyncZone)
        assertNull(prefs.lastEnabledMetrics)
        assertFalse(prefs.historyImported)

        // The cleared tokens make the next sync a full authoritative pass.
        val reimported = engine.sync()
        assertEquals(1, reimported.imported)
        assertEquals(660.0, repo.measurementsOf(MetricKind.SLEEP_MINUTES).single().value, 0.0)
    }

    @Test
    fun `a first sync after a full grant turns on every metric the user gave access to`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val source = FakeSource(
            activity = mapOf(
                today.toString() to DayActivity(
                    steps = 8_234,
                    sleepMinutes = 432,
                    activeMinutes = 43,
                    activeCalories = 512.0,
                    restingHeartRate = 58,
                    strengthMinutes = 35,
                    totalCalories = 2_760.0,
                    vo2Max = 43.5,
                    hrvRmssd = 58.0,
                    basalCalories = 1_650.0,
                    distanceKm = 5.2,
                    floorsClimbed = 10.0,
                    hrAvg = 62,
                    hrMax = 140,
                    hrMin = 48,
                ),
            ),
            samples = listOf(
                BodySample(
                    MetricKind.BODY_FAT,
                    210.0,
                    "2026-09-08T07:00:00Z",
                    "record-2"
                )
            ),
        )
        sync(source, repo = repo).sync()

        // The permission sheet IS the opt-in: everything granted turns on —
        // vitals and derived totals included — and everything with data is
        // imported on the same pass.
        assertEquals(
            setOf(MetricKind.WEIGHT) + HealthConnectTypes.day.keys + HealthConnectTypes.samples.keys,
            repo.settings.value.enabledMetricKinds(),
        )
        assertEquals(HealthConnectTypes.day.keys, source.requestedDayMetrics)
        assertEquals(432.0, repo.measurementsOf(MetricKind.SLEEP_MINUTES).single().value, 0.0)
        assertEquals(58.0, repo.measurementsOf(MetricKind.RESTING_HR).single().value, 0.0)
        assertEquals(35.0, repo.measurementsOf(MetricKind.STRENGTH_MINUTES).single().value, 0.0)
        assertEquals(2_760.0, repo.measurementsOf(MetricKind.TOTAL_CALORIES).single().value, 0.0)
        assertEquals(43.5, repo.measurementsOf(MetricKind.VO2_MAX).single().value, 0.0)
        assertEquals(58.0, repo.measurementsOf(MetricKind.HRV_RMSSD).single().value, 0.0)
        // The newly wired record types import through the same per-day keys.
        assertEquals(1_650.0, repo.measurementsOf(MetricKind.BASAL_METABOLIC_RATE).single().value, 0.0)
        assertEquals(5.2, repo.measurementsOf(MetricKind.DISTANCE).single().value, 0.0)
        assertEquals(10.0, repo.measurementsOf(MetricKind.FLOORS_CLIMBED).single().value, 0.0)
        assertEquals(62.0, repo.measurementsOf(MetricKind.HEART_RATE_AVG).single().value, 0.0)
        assertEquals(140.0, repo.measurementsOf(MetricKind.HEART_RATE_MAX).single().value, 0.0)
        assertEquals(48.0, repo.measurementsOf(MetricKind.HEART_RATE_MIN).single().value, 0.0)
    }

    @Test
    fun `a partial first grant turns on only the granted metrics`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val source = FakeSource(
            activity = mapOf(
                today.toString() to DayActivity(steps = 8_234, restingHeartRate = 58),
            ),
        )

        // The user deselected everything but steps and sleep in the sheet:
        // only the granted kinds turn on. Sleep has no data yet and still
        // turns on — it imports the moment the data appears.
        sync(source, repo = repo).sync(
            grantedRead = setOf(
                HealthConnectTypes.day.getValue(MetricKind.STEPS),
                HealthConnectTypes.day.getValue(MetricKind.SLEEP_MINUTES),
            )
        )
        assertEquals(
            setOf(MetricKind.WEIGHT, MetricKind.STEPS, MetricKind.SLEEP_MINUTES),
            repo.settings.value.enabledMetricKinds(),
        )
        assertEquals(setOf(MetricKind.STEPS, MetricKind.SLEEP_MINUTES), source.requestedDayMetrics)
        assertEquals(8_234.0, repo.measurementsOf(MetricKind.STEPS).single().value, 0.0)
        // The un-granted vital is neither on nor read.
        assertTrue(repo.measurementsOf(MetricKind.RESTING_HR).isEmpty())
    }

    @Test
    fun `point samples import per record type and a blood pressure pair shares its record id`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val source = FakeSource(
            samples = listOf(
                BodySample(MetricKind.BLOOD_GLUCOSE, 5.6, "2026-09-08T07:00:00Z", "glu-1"),
                BodySample(MetricKind.SYSTOLIC_BP, 118.0, "2026-09-08T07:00:00Z", "bp-1"),
                BodySample(MetricKind.DIASTOLIC_BP, 76.0, "2026-09-08T07:00:00Z", "bp-1"),
                BodySample(MetricKind.OXYGEN_SATURATION, 97.0, "2026-09-08T07:00:00Z", "o2-1"),
                BodySample(MetricKind.RESPIRATORY_RATE, 14.0, "2026-09-08T07:00:00Z", "rr-1"),
                BodySample(MetricKind.BODY_TEMPERATURE, 36.6, "2026-09-08T07:00:00Z", "t-1"),
            ),
        )
        sync(source, repo = repo).sync()

        assertEquals(5.6, repo.measurementsOf(MetricKind.BLOOD_GLUCOSE).single().value, 0.0)
        assertEquals(
            "hc:blood_glucose:glu-1",
            repo.measurementsOf(MetricKind.BLOOD_GLUCOSE).single().idempotencyKey
        )
        // One record, two numbers: the pair keeps a single HC record id, so a
        // deletion of the source record removes both entries at once.
        assertEquals(118.0, repo.measurementsOf(MetricKind.SYSTOLIC_BP).single().value, 0.0)
        assertEquals(
            "hc:systolic_bp:bp-1",
            repo.measurementsOf(MetricKind.SYSTOLIC_BP).single().idempotencyKey
        )
        assertEquals(76.0, repo.measurementsOf(MetricKind.DIASTOLIC_BP).single().value, 0.0)
        assertEquals(
            "hc:diastolic_bp:bp-1",
            repo.measurementsOf(MetricKind.DIASTOLIC_BP).single().idempotencyKey
        )
        assertEquals(97.0, repo.measurementsOf(MetricKind.OXYGEN_SATURATION).single().value, 0.0)
        assertEquals(14.0, repo.measurementsOf(MetricKind.RESPIRATORY_RATE).single().value, 0.0)
        assertEquals(36.6, repo.measurementsOf(MetricKind.BODY_TEMPERATURE).single().value, 0.0)
    }

    @Test
    fun `metrics disabled in the picker are skipped, not re-enabled`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        // Writing any preference turns enabledMetrics non-null: the picker is
        // configured and must stay the source of truth.
        repo.setMetricEnabled(MetricKind.SLEEP_MINUTES, true)
        val source = FakeSource(
            activity = mapOf(
                today.toString() to DayActivity(steps = 8_234, sleepMinutes = 432),
            ),
        )
        val result = sync(source, repo = repo).sync()

        assertTrue(repo.measurementsOf(MetricKind.STEPS).isEmpty())
        assertEquals(432.0, repo.measurementsOf(MetricKind.SLEEP_MINUTES).single().value, 0.0)
        assertTrue(MetricKind.STEPS !in repo.settings.value.enabledMetricKinds())
        assertTrue(source.requestedDayMetrics.none { it == MetricKind.STEPS })
        assertEquals(1, result.imported)
    }

    @Test
    fun `only permitted record types are read and imported`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val source = FakeSource(
            activity = mapOf(today.toString() to DayActivity(steps = 8_234)),
            samples = listOf(
                BodySample(
                    MetricKind.WEIGHT,
                    82_500.0,
                    "2026-09-08T07:00:00Z",
                    "record-1"
                )
            ),
        )
        val weightOnly = setOf(HealthConnectTypes.samples.getValue(MetricKind.WEIGHT))
        val result = sync(source, repo = repo).sync(grantedRead = weightOnly)

        assertTrue(source.requestedDayMetrics.isEmpty())
        assertEquals(setOf(MetricKind.WEIGHT), source.requestedSampleMetrics)
        assertTrue(repo.measurementsOf(MetricKind.STEPS).isEmpty())
        assertEquals(82_500.0, repo.weight.value.single().weightG, 0.0)
        assertEquals(1, result.imported)
    }

    @Test
    fun `re-sync dedups and refreshes a changed same-day value in place`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val source = FakeSource(activity = mapOf(today.toString() to DayActivity(steps = 8_000)))
        val engine = sync(source, repo = repo)
        engine.sync()

        source.activity = mapOf(today.toString() to DayActivity(steps = 9_500))
        val second = engine.sync()

        val steps = repo.measurementsOf(MetricKind.STEPS)
        assertEquals(1, steps.size)
        assertEquals(9_500.0, steps.single().value, 0.0)
        assertTrue(second.changed)
    }

    @Test
    fun `a weight record that changes updates the existing entry`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val source = FakeSource(
            samples = listOf(
                BodySample(
                    MetricKind.WEIGHT,
                    82_000.0,
                    "2026-09-08T07:00:00Z",
                    "record-1"
                )
            )
        )
        val engine = sync(source, repo = repo)
        engine.sync()

        source.samples =
            listOf(BodySample(MetricKind.WEIGHT, 82_400.0, "2026-09-08T07:00:00Z", "record-1"))
        engine.sync()

        assertEquals(1, repo.weight.value.size)
        assertEquals(82_400.0, repo.weight.value.single().weightG, 0.0)
    }

    @Test
    fun `a sample whose timestamp moved updates the entry in place`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val source = FakeSource(
            samples = listOf(
                BodySample(MetricKind.WEIGHT, 82_000.0, "2026-09-08T07:00:00Z", "record-1")
            )
        )
        val engine = sync(source, repo = repo)
        engine.sync()

        // Same value, moved time: an upstream edit of the record's timestamp
        // must land, not read as "unchanged".
        source.samples = listOf(
            BodySample(MetricKind.WEIGHT, 82_000.0, "2026-09-08T08:30:00Z", "record-1")
        )
        val second = engine.sync()

        assertEquals("2026-09-08T08:30:00Z", repo.weight.value.single().loggedAtIso)
        assertEquals(1, second.updated)
    }

    @Test
    fun `implausible weights and out-of-range metrics are skipped`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val source = FakeSource(
            activity = mapOf(today.toString() to DayActivity(steps = 500_000)),
            samples = listOf(
                BodySample(
                    MetricKind.WEIGHT,
                    4_000.0,
                    "2026-09-08T07:00:00Z",
                    "record-1"
                )
            ),
        )
        val result = sync(source, repo = repo).sync()

        assertTrue(repo.measurementsOf(MetricKind.STEPS).isEmpty())
        assertTrue(repo.weight.value.isEmpty())
        assertTrue(!result.changed)
    }

    @Test
    fun `re-sync without changes reports up to date`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val source = FakeSource(activity = mapOf(today.toString() to DayActivity(steps = 8_000)))
        val engine = sync(source, repo = repo)
        engine.sync()
        val second = engine.sync()
        assertTrue(!second.changed)
        assertEquals(0, second.imported)
        assertEquals(0, second.updated)
        assertNotNull(repo.measurementsOf(MetricKind.STEPS).single())
    }

    @Test
    fun `health connect deletions remove the imported entries`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val source = FakeSource(
            samples = listOf(
                BodySample(MetricKind.WEIGHT, 82_000.0, "2026-09-08T07:00:00Z", "record-1"),
                BodySample(MetricKind.BODY_FAT, 210.0, "2026-09-08T07:00:00Z", "record-2"),
            ),
        )
        val engine = sync(source, repo = repo)
        engine.sync()
        assertEquals(1, repo.weight.value.size)

        // Deletion on the Health Connect side: the change stream reports the
        // record ids gone and the sample read no longer returns them.
        source.deletedRecordIds = setOf("record-1", "record-2")
        source.samples = emptyList()
        val second = engine.sync()

        assertTrue(repo.weight.value.isEmpty())
        assertTrue(repo.measurementsOf(MetricKind.BODY_FAT).isEmpty())
        assertEquals(2, second.removed)
        assertTrue(second.changed)
    }

    @Test
    fun `a vanished day value is pruned on a known-good read`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val source = FakeSource(activity = mapOf(today.toString() to DayActivity(steps = 8_000)))
        val engine = sync(source, repo = repo)
        engine.sync()
        assertEquals(1, repo.measurementsOf(MetricKind.STEPS).size)

        // The upstream steps record is gone: the re-read of today is
        // known-good and reports no value — the stale import is pruned.
        source.activity = emptyMap()
        val second = engine.sync()
        assertTrue(repo.measurementsOf(MetricKind.STEPS).isEmpty())
        assertEquals(1, second.removed)
    }

    @Test
    fun `a failed day read keeps entries, replays tokens and skips watermarks`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val source = FakeSource(activity = mapOf(today.toString() to DayActivity(steps = 8_000)))
        val prefs = FakePrefs()
        val engine = sync(source, prefs, repo)
        engine.sync()
        val watermark = prefs.lastSyncIso

        // The read fails for today: no pruning ("absent" is not
        // authoritative), no DAY-token advance, no watermark move — the next
        // trigger replays the same pass.
        source.activity = emptyMap()
        source.failedDays = setOf(today.toString())
        source.nextToken = "token-2"
        val second = engine.sync()
        assertEquals(8_000.0, repo.measurementsOf(MetricKind.STEPS).single().value, 0.0)
        assertFalse(second.complete)
        assertEquals(watermark, prefs.lastSyncIso)
        assertEquals("token-1", prefs.changeTokens?.day)
    }

    @Test
    fun `an expired day token falls back to the full window re-read`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val source = FakeSource(activity = mapOf(today.toString() to DayActivity(steps = 8_000)))
        val prefs = FakePrefs()
        val engine = sync(source, prefs, repo)
        engine.sync()

        // Token expiry: the DAY group re-reads the whole 30-day window
        // authoritatively and persists the fresh token.
        source.dayResync = true
        source.nextToken = "token-2"
        engine.sync()
        assertEquals(30, source.requestedDayLists.last().size)
        assertEquals("token-2", prefs.changeTokens?.day)
    }

    @Test
    fun `a samples token expiry re-reads the window and prunes only inside it`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val source = FakeSource(
            samples = listOf(
                BodySample(MetricKind.WEIGHT, 82_000.0, "2026-09-08T07:00:00Z", "in-window"),
                BodySample(MetricKind.WEIGHT, 80_000.0, "2026-01-02T07:00:00Z", "ancient"),
            )
        )
        val engine = sync(source, repo = repo)
        engine.sync()
        assertEquals(2, repo.weight.value.size)

        // Token expiry: the authoritative window re-read returns nothing —
        // the in-window import is pruned, deep-import history older than the
        // rolling window is never touched.
        source.samples = emptyList()
        source.samplesResync = true
        val second = engine.sync()
        assertTrue(repo.weight.value.none { it.idempotencyKey == "hc:weight:in-window" })
        assertTrue(repo.weight.value.any { it.idempotencyKey == "hc:weight:ancient" })
        assertEquals(1, second.removed)
    }

    @Test
    fun `a diary-zone change forces one full reconciliation pass`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val source = FakeSource(activity = mapOf(today.toString() to DayActivity(steps = 8_000)))
        val engine = sync(source, repo = repo)
        engine.sync()

        // The fast path is only valid against an unchanged scope: moving the
        // diary zone re-buckets every day key, so the next pass must re-read
        // the whole window instead of trusting the change stream.
        repo.updateSettings { it.copy(timezone = "Europe/Berlin") }
        engine.sync()
        assertEquals(30, source.requestedDayLists.last().size)
    }

    @Test
    fun `a zone move re-stamps day entries instead of losing them to the adjacent sweep`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val source = FakeSource(activity = mapOf(today.toString() to DayActivity(steps = 8_000)))
        val engine = sync(source, repo = repo)
        engine.sync()
        assertEquals(1, repo.measurementsOf(MetricKind.STEPS).size)

        // Move the diary five hours east: the old UTC stamp (23:59Z) now
        // falls inside the NEXT local day's window. A value-only update would
        // leave it there, and that day's sweep would delete it — the entry
        // must re-stamp into the new same-day window instead.
        val karachi = ZoneId.of("Asia/Karachi")
        repo.updateSettings { it.copy(timezone = "Asia/Karachi") }
        engine.sync()

        val steps = repo.measurementsOf(MetricKind.STEPS)
        assertEquals("the day bucket must survive the move", 1, steps.size)
        val stamp = Instant.parse(steps.single().loggedAtIso)
        val windowStart = today.atStartOfDay(karachi).toInstant()
        val windowEnd = today.plusDays(1).atStartOfDay(karachi).toInstant()
        assertTrue(
            "the entry must sit inside the new day window, got ${steps.single().loggedAtIso}",
            stamp >= windowStart && stamp < windowEnd,
        )
    }

    @Test
    fun `a deep import with live tokens still runs a full window pass`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val source = FakeSource(activity = mapOf(today.toString() to DayActivity(steps = 8_000)))
        val engine = sync(source, repo = repo)
        engine.sync()
        assertEquals(1, source.requestedDayLists.size)

        // Tokens exist and the scope is unchanged, but a deep import is by
        // definition an authoritative read: 60 days must actually be read,
        // not fast-pathed into a no-op that records the import as done.
        val deep = engine.sync(days = 60)
        assertEquals(60, source.requestedDayLists.last().size)
        assertTrue(deep.complete)
    }

    @Test
    fun `height fills an empty profile but never overwrites a manual one`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val source = FakeSource(heightCm = 178.0)
        val profile = profileRepo()
        val engine = HealthConnectSync(source, repo, profile, FakePrefs(), now = { nowInstant })

        engine.sync()
        assertEquals(178f, profile.profile.value.heightCm)

        source.heightCm = 180.0
        engine.sync()
        assertEquals(178f, profile.profile.value.heightCm)
    }

    @Test
    fun `the first sync starts the grouped change tokens`() = runTest {
        val repo = repo()
        repo.updateSettings { it.copy(timezone = "UTC") }
        val prefs = FakePrefs()
        val source = FakeSource()
        sync(source, prefs, repo).sync()
        assertEquals(ChangeTokens("token-1", "token-1", "token-1"), prefs.changeTokens)
        assertNull(prefs.lastSyncIso?.takeIf { it != nowInstant.toString() })
    }
}
