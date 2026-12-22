package app.frank.healthconnect

import app.cash.turbine.test
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.health.HealthProfileRepository
import app.frank.health.Sex
import app.frank.nutrition.MetricKind
import app.frank.nutrition.TestRepos
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Turbine coverage for [HealthConnectViewModel]. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class HealthConnectViewModelTest {

    private val main = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(main)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun deps(
        controller: FakeController,
        profileRepo: HealthProfileRepository? = null,
    ) = HealthConnectScreenDeps(
        TestRepos.nutrition(),
        controller,
        profileRepo,
    )

    @Test
    fun `initial state is loading with the preference mirrors`() = runTest {
        val vm = HealthConnectViewModel(deps(FakeController()))
        vm.state.test {
            val s = awaitItem()
            assertEquals(HealthConnectUiState.Loading, s.availability)
            assertFalse(s.syncing)
            assertTrue(s.autoSync)
            assertFalse(s.exportEnabled)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `refreshAvailability maps availability and permissions`() = runTest {
        val noPerms = HealthConnectViewModel(deps(FakeController(grantedValue = emptySet())))
        noPerms.refreshAvailability()
        noPerms.state.test {
            assertEquals(HealthConnectUiState.NoPermission, awaitItem().availability)
            cancelAndIgnoreRemainingEvents()
        }

        val unavailable = HealthConnectViewModel(
            deps(FakeController(availabilityValue = HealthConnectAvailability.UNAVAILABLE)),
        )
        unavailable.refreshAvailability()
        unavailable.state.test {
            assertEquals(HealthConnectUiState.Unavailable, awaitItem().availability)
            cancelAndIgnoreRemainingEvents()
        }

        val partial = HealthConnectViewModel(
            deps(FakeController(grantedValue = setOf(HealthConnectTypes.day.getValue(MetricKind.STEPS)))),
        )
        partial.refreshAvailability()
        partial.state.test {
            val ready = awaitItem().availability
            assertTrue(ready is HealthConnectUiState.Ready)
            assertTrue((ready as HealthConnectUiState.Ready).missingRead)
            assertTrue(ready.missingWrite)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `syncNow reports the full result and clears the progress flag`() = runTest {
        val controller = FakeController()
        controller.gate = CompletableDeferred()
        val vm = HealthConnectViewModel(deps(controller))
        vm.refreshAvailability()
        vm.state.test {
            skipItems(1)
            vm.syncNow()
            assertTrue(awaitItem().syncing)
            controller.gate?.complete(Unit)
            assertFalse(awaitItem().syncing)
            cancelAndIgnoreRemainingEvents()
        }
        vm.effects.test {
            assertEquals(
                HealthConnectEffect.SyncDone(imported = 2, updated = 1, removed = 1, exported = 3),
                awaitItem(),
            )
        }
        assertEquals(1, controller.syncCalls)
    }

    @Test
    fun `a sync without changes reports up to date`() = runTest {
        val controller = FakeController()
        controller.syncResult = HealthConnectSync.SyncResult()
        val vm = HealthConnectViewModel(deps(controller))
        vm.effects.test {
            vm.syncNow()
            assertEquals(HealthConnectEffect.SyncUpToDate, awaitItem())
        }
    }

    @Test
    fun `a throwing sync reports failure, a revoked permission says so`() = runTest {
        val vm =
            HealthConnectViewModel(deps(FakeController(syncError = IllegalStateException("boom"))))
        vm.effects.test {
            vm.syncNow()
            assertEquals(HealthConnectEffect.SyncFailed(permissionRevoked = false), awaitItem())
        }
        assertFalse(vm.state.value.syncing)

        val revoked =
            HealthConnectViewModel(deps(FakeController(syncError = SecurityException("revoked"))))
        revoked.effects.test {
            revoked.syncNow()
            assertEquals(HealthConnectEffect.SyncFailed(permissionRevoked = true), awaitItem())
        }
    }

    @Test
    fun `a tap while a sync is in flight queues a resync after it`() = runTest {
        val controller = FakeController()
        controller.gate = CompletableDeferred()
        val vm = HealthConnectViewModel(deps(controller))
        vm.state.test {
            skipItems(1)
            vm.syncNow()
            assertTrue(awaitItem().syncing)
            vm.syncNow()
            assertEquals(1, controller.syncCalls)
            // The pass/end flips conflate behind the resync's start on a
            // StateFlow, so no intermediate value is asserted after the gate.
            controller.gate?.complete(Unit)
            cancelAndIgnoreRemainingEvents()
        }
        testScheduler.advanceUntilIdle()
        assertEquals(2, controller.syncCalls)
        assertFalse(vm.state.value.syncing)
    }

    @Test
    fun `permission result refreshes and syncs once ready`() = runTest {
        val controller = FakeController(grantedValue = emptySet())
        val vm = HealthConnectViewModel(deps(controller))
        vm.refreshAvailability()
        assertEquals(HealthConnectUiState.NoPermission, vm.state.value.availability)

        controller.grantedValue = HealthConnectTypes.read
        vm.effects.test {
            vm.onPermissionsResult(
                HealthConnectTypes.read,
                HealthConnectViewModel.PermissionSheet.READ,
            )
            assertEquals(
                HealthConnectEffect.SyncDone(imported = 2, updated = 1, removed = 1, exported = 3),
                awaitItem(),
            )
        }
        assertEquals(
            HealthConnectUiState.Ready(missingRead = false, missingWrite = true),
            vm.state.value.availability
        )
        assertEquals(1, controller.syncCalls)
    }

    @Test
    fun `enabling the export needs the write permissions from the sheet result`() = runTest {
        val controller = FakeController()
        val vm = HealthConnectViewModel(deps(controller))

        vm.setExportEnabled(true)
        assertFalse(controller.prefs.exportEnabled)
        vm.onPermissionsResult(
            HealthConnectTypes.read + HealthConnectTypes.write,
            HealthConnectViewModel.PermissionSheet.EXPORT,
        )
        assertTrue(controller.prefs.exportEnabled)
        assertTrue(vm.state.value.exportEnabled)
        assertEquals(1, controller.syncCalls)

        vm.setExportEnabled(false)
        assertFalse(controller.prefs.exportEnabled)
        assertFalse(vm.state.value.exportEnabled)
    }

    @Test
    fun `a denied export sheet reports and leaves the toggle off`() = runTest {
        val controller = FakeController()
        val vm = HealthConnectViewModel(deps(controller))

        vm.setExportEnabled(true)
        vm.effects.test {
            vm.onPermissionsResult(
                HealthConnectTypes.read,
                HealthConnectViewModel.PermissionSheet.EXPORT,
            )
            assertEquals(HealthConnectEffect.ExportDenied, awaitItem())
            // A ready connection still syncs after the denial.
            assertEquals(
                HealthConnectEffect.SyncDone(
                    imported = 2,
                    updated = 1,
                    removed = 1,
                    exported = 3
                ), awaitItem()
            )
        }
        assertFalse(controller.prefs.exportEnabled)
        assertFalse(vm.state.value.exportEnabled)
    }

    @Test
    fun `enabling the cycle context needs the menstruation read from the sheet result`() = runTest {
        val controller = FakeController()
        val cycle = controller.cycle as FakeCycle
        cycle.enabled = true
        cycle.periodStartsIso = listOf("2026-08-01", "2026-08-29")
        val vm = HealthConnectViewModel(deps(controller))
        assertTrue(vm.state.value.cycleEnabled)

        // Toggling off is local-only and wipes the stored starts.
        vm.setCycleEnabled(false)
        assertFalse(cycle.enabledValue)
        assertTrue(cycle.periodStartsIso.isEmpty())
        assertFalse(vm.state.value.cycleEnabled)

        // Toggling on stays pending until the sheet result grants the read.
        vm.setCycleEnabled(true)
        assertFalse(cycle.enabledValue)
        assertFalse(vm.state.value.cycleEnabled)
        vm.onPermissionsResult(
            HealthConnectTypes.allRead,
            HealthConnectViewModel.PermissionSheet.CYCLE,
        )
        assertTrue(cycle.enabledValue)
        assertTrue(vm.state.value.cycleEnabled)
        assertEquals(1, controller.syncCalls)
    }

    @Test
    fun `a denied cycle sheet reports and leaves the toggle off`() = runTest {
        val controller = FakeController()
        val vm = HealthConnectViewModel(deps(controller))

        vm.setCycleEnabled(true)
        vm.effects.test {
            // A foreign (export) sheet result must not consume the pending
            // cycle request or report a denial — the ready connection just
            // syncs, and the toggle stays pending.
            vm.onPermissionsResult(
                HealthConnectTypes.read + HealthConnectTypes.write,
                HealthConnectViewModel.PermissionSheet.EXPORT,
            )
            assertEquals(
                HealthConnectEffect.SyncDone(
                    imported = 2,
                    updated = 1,
                    removed = 1,
                    exported = 3
                ), awaitItem()
            )
            assertFalse(vm.state.value.cycleEnabled)
            vm.onPermissionsResult(
                HealthConnectTypes.read, // sheet set: no menstruation
                HealthConnectViewModel.PermissionSheet.CYCLE,
            )
            assertEquals(HealthConnectEffect.CycleDenied, awaitItem())
            // A ready connection still syncs after the denial.
            assertEquals(
                HealthConnectEffect.SyncDone(
                    imported = 2,
                    updated = 1,
                    removed = 1,
                    exported = 3
                ), awaitItem()
            )
        }
        assertFalse((controller.cycle as FakeCycle).enabledValue)
        assertFalse(vm.state.value.cycleEnabled)
    }

    @Test
    fun `a male profile hides and disables cycle tracking`() = runTest {
        val controller = FakeController()
        val cycle = controller.cycle as FakeCycle
        cycle.enabled = true
        cycle.periodStartsIso = listOf("2026-08-01")
        val profiles = HealthProfileRepository(TestStores.health(TestDb.inMemory()))
        profiles.update { it.copy(sex = Sex.MALE) }

        val vm = HealthConnectViewModel(deps(controller, profiles))
        testScheduler.runCurrent()

        assertFalse(vm.state.value.cycleVisible)
        assertFalse(vm.state.value.cycleEnabled)
        assertFalse(cycle.enabledValue)
        assertTrue(cycle.periodStartsIso.isEmpty())
        vm.setCycleEnabled(true)
        assertFalse(cycle.enabledValue)
    }

    @Test
    fun `switching the profile to male clears an enabled cycle context`() = runTest {
        val controller = FakeController()
        val cycle = controller.cycle as FakeCycle
        val profiles = HealthProfileRepository(TestStores.health(TestDb.inMemory()))
        profiles.update { it.copy(sex = Sex.FEMALE) }
        cycle.enabled = true
        cycle.periodStartsIso = listOf("2026-08-01")
        val vm = HealthConnectViewModel(deps(controller, profiles))
        testScheduler.runCurrent()
        assertTrue(vm.state.value.cycleVisible)
        assertTrue(vm.state.value.cycleEnabled)

        profiles.update { it.copy(sex = Sex.MALE) }
        testScheduler.runCurrent()

        assertFalse(vm.state.value.cycleVisible)
        assertFalse(vm.state.value.cycleEnabled)
        assertFalse(cycle.enabledValue)
        assertTrue(cycle.periodStartsIso.isEmpty())
    }

    @Test
    fun `setAutoSync writes through to the controller prefs`() = runTest {
        val controller = FakeController()
        val vm = HealthConnectViewModel(deps(controller))
        vm.state.test {
            assertTrue(awaitItem().autoSync)
            vm.setAutoSync(false)
            assertFalse(awaitItem().autoSync)
            cancelAndIgnoreRemainingEvents()
        }
        assertFalse(controller.prefs.autoSync)
    }

    @Test
    fun `removeImportedData deletes only health connect entries and turns auto-sync off`() = runTest {
        val controller = FakeController()
        val deps = deps(controller)
        val repo = deps.repo
        repo.logMeasurement(
            MetricKind.STEPS,
            8_000.0,
            "2026-09-08T23:59:00Z",
            "hc:steps:2026-09-08"
        )
        repo.logMeasurement(MetricKind.WAIST, 900.0, "2026-09-08T08:00:00Z", "")
        repo.logWeight(82_000.0, "2026-09-08T07:00:00Z", "hc:weight:record-1")
        repo.logWeight(83_000.0, "2026-09-07T07:00:00Z", "manual")
        repo.logWater(700, "2026-09-08T23:59:00Z", "hc:water:2026-09-08")
        repo.logWater(250, "2026-09-08T10:00:00Z", "")
        val vm = HealthConnectViewModel(deps)
        controller.prefs.changeTokens = ChangeTokens("day", "samples", "hydration")
        controller.prefs.lastSyncIso = "2026-09-08T12:00:00Z"
        controller.prefs.lastSyncZone = "UTC"
        controller.prefs.lastEnabledMetrics = setOf("steps")
        controller.prefs.historyImported = true

        vm.effects.test {
            vm.removeImportedData()
            assertEquals(HealthConnectEffect.DataRemoved, awaitItem())
        }
        assertTrue(repo.measurementsOf(MetricKind.STEPS).isEmpty())
        assertEquals(1, repo.measurementsOf(MetricKind.WAIST).size)
        assertEquals(1, repo.weight.value.size)
        assertEquals("manual", repo.weight.value.single().idempotencyKey)
        // The imported external water goes with it; the manual glass stays.
        assertEquals(listOf(250), repo.water.value.map { it.amountMl })
        // The removal must stick: auto-sync went off with the entries, so the
        // next foreground pass does not re-import everything just deleted.
        assertFalse(controller.prefs.autoSync)
        assertFalse(vm.state.value.autoSync)
        // The sync state resets with the entries: stale tokens would make the
        // next manual sync consume an empty change stream and say "up to date"
        // with nothing re-imported.
        assertNull(controller.prefs.changeTokens)
        assertNull(controller.prefs.lastSyncIso)
        assertNull(controller.prefs.lastSyncZone)
        assertNull(controller.prefs.lastEnabledMetrics)
        assertFalse(controller.prefs.historyImported)
    }
}
