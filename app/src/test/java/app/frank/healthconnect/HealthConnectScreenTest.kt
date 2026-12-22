package app.frank.healthconnect

import app.frank.todayNoonIso

import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.app.ActivityOptionsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.nutrition.MetricKind
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.TestRepos
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toPersistentSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class HealthConnectScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private class RecordingPermissionRegistry : ActivityResultRegistry() {
        var launchedRequestCode: Int? = null

        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?,
        ) {
            launchedRequestCode = requestCode
        }

        fun dispatch(granted: Set<String>) {
            dispatchResult(requireNotNull(launchedRequestCode), granted)
        }
    }

    private fun repo(): NutritionRepository = TestRepos.nutrition()

    @Test
    fun `unavailable state offers to install Health Connect`() {
        val controller = FakeController(availabilityValue = HealthConnectAvailability.UNAVAILABLE)
        rule.setContent {
            HealthConnectScreen(
                onBack = {},
                onOpenMetric = {},
                deps = HealthConnectScreenDeps(repo(), controller),
            )
        }
        rule.waitForIdle()

        rule.onNodeWithTag("hc-unavailable").assertExists()
        rule.onNodeWithTag("hc-install-button").performClick()
        assertEquals(1, controller.storeOpens)
    }

    @Test
    fun `ready state shows parameter rows and opens trends on tap`() {
        val repo = repo()
        repo.logMeasurement(MetricKind.STEPS, 8_234.0, todayNoonIso(), "hc:steps:today")
        repo.logMeasurement(
            MetricKind.SLEEP_MINUTES,
            432.0,
            todayNoonIso(),
            "hc:sleep:today"
        )
        repo.setMetricEnabled(MetricKind.STEPS, true)
        repo.setMetricEnabled(MetricKind.SLEEP_MINUTES, true)
        repo.setMetricEnabled(MetricKind.ACTIVE_MINUTES, true)
        repo.setMetricEnabled(MetricKind.ACTIVE_CALORIES, true)
        var opened: MetricKind? = null
        rule.setContent {
            HealthConnectScreen(
                onBack = {},
                onOpenMetric = { opened = it },
                deps = HealthConnectScreenDeps(repo, FakeController()),
            )
        }
        rule.waitUntil(5_000) {
            rule.onAllNodesWithTag("hc-row-STEPS").fetchSemanticsNodes().isNotEmpty()
        }

        rule.onNodeWithTag("hc-row-STEPS").assertTextContains("8234", substring = true)
        rule.onNodeWithTag("hc-row-SLEEP_MINUTES")
            .assertTextContains("7 h 12 min", substring = true)
        rule.onNodeWithTag("hc-row-WEIGHT").assertExists()
        rule.onNodeWithText("Health Connect data stays on this device", substring = true)
            .assertDoesNotExist()
        rule.onNodeWithTag("hc-row-ACTIVE_MINUTES").assertExists()
        rule.onNodeWithTag("hc-row-ACTIVE_CALORIES").assertExists()
        // A metric the user has not enabled has no row at all.
        rule.onNodeWithTag("hc-row-BODY_FAT").assertDoesNotExist()
        // Rows are grouped, and the always-tracked weight leads the body section.
        rule.onNodeWithTag("hc-section-activity").assertExists()
        rule.onNodeWithTag("hc-section-vitals").assertDoesNotExist()
        rule.onNodeWithTag("hc-section-body").assertExists()
        assertEquals(
            MetricKind.WEIGHT,
            healthConnectSections.single { it.testTag == "hc-section-body" }.kinds.first(),
        )
        rule.onNodeWithTag("hc-row-RESTING_HR").assertDoesNotExist()

        rule.onNodeWithTag("hc-row-STEPS").performClick()
        assertEquals(MetricKind.STEPS, opened)
    }

    @Test
    fun `sync runs on demand and reports the result`() {
        val controller = FakeController(
            syncResult = HealthConnectSync.SyncResult(imported = 2, updated = 0),
        )
        rule.setContent {
            HealthConnectScreen(
                onBack = {},
                onOpenMetric = {},
                deps = HealthConnectScreenDeps(repo(), controller),
            )
        }
        rule.waitUntil(5_000) {
            rule.onAllNodesWithTag("hc-sync-button").fetchSemanticsNodes().isNotEmpty()
        }

        rule.onNodeWithTag("hc-sync-button").performClick()
        rule.waitUntil(5_000) { controller.syncCalls == 1 }
        rule.onNodeWithText("Synced: imported 2, updated 0, removed 0, exported 0").assertExists()
    }

    @Test
    fun `auto-sync toggle persists through the controller prefs`() {
        val controller = FakeController()
        rule.setContent {
            HealthConnectScreen(
                onBack = {},
                onOpenMetric = {},
                deps = HealthConnectScreenDeps(repo(), controller),
            )
        }
        rule.waitUntil(5_000) {
            rule.onAllNodesWithTag("hc-auto-sync").fetchSemanticsNodes().isNotEmpty()
        }

        assertTrue(controller.prefs.autoSync)
        rule.onNodeWithTag("hc-auto-sync").performScrollTo().performClick()
        rule.waitForIdle()
        assertFalse(controller.prefs.autoSync)
    }

    @Test
    fun `no permission state asks the shell to launch the read sheet`() {
        var readRequests = 0
        rule.setContent {
            HealthConnectContent(
                state = HealthConnectScreenState(availability = HealthConnectUiState.NoPermission),
                snackbarHostState = androidx.compose.runtime.remember { androidx.compose.material3.SnackbarHostState() },
                lastSyncIso = null,
                measurements = persistentListOf(),
                weight = persistentListOf(),
                today = "2026-09-08",
                enabledKinds = persistentListOf<MetricKind>().toPersistentSet(),
                zone = java.time.ZoneId.of("UTC"),
                units = app.frank.nutrition.DisplayUnits("cm", "kg"),
                weightUnit = "kg",
                dateFormat = null,
                onRequestReadPermissions = { readRequests++ },
            )
        }
        rule.waitForIdle()

        rule.onNodeWithTag("hc-no-permission").assertExists()
        rule.onNodeWithTag("hc-allow-button").performClick()
        assertEquals(1, readRequests)
    }

    @Test
    fun `partial grants offer the manage-permissions row`() {
        var readRequests = 0
        rule.setContent {
            HealthConnectContent(
                state = HealthConnectScreenState(
                    availability = HealthConnectUiState.Ready(
                        missingRead = true,
                        missingWrite = true
                    ),
                ),
                snackbarHostState = androidx.compose.runtime.remember { androidx.compose.material3.SnackbarHostState() },
                lastSyncIso = null,
                measurements = persistentListOf(),
                weight = persistentListOf(),
                today = "2026-09-08",
                enabledKinds = persistentListOf<MetricKind>().toPersistentSet(),
                zone = java.time.ZoneId.of("UTC"),
                units = app.frank.nutrition.DisplayUnits("cm", "kg"),
                weightUnit = "kg",
                dateFormat = null,
                onRequestReadPermissions = { readRequests++ },
            )
        }
        rule.waitForIdle()

        rule.onNodeWithTag("hc-manage-perms").performScrollTo().performClick()
        assertEquals(1, readRequests)
    }

    @Test
    fun `the export toggle asks for write permissions and removal asks for confirmation`() {
        var exportRequests = 0
        var removals = 0
        val repo = repo()
        rule.setContent {
            HealthConnectContent(
                state = HealthConnectScreenState(
                    availability = HealthConnectUiState.Ready(
                        missingRead = false,
                        missingWrite = true
                    ),
                    exportEnabled = false,
                ),
                snackbarHostState = androidx.compose.runtime.remember { androidx.compose.material3.SnackbarHostState() },
                lastSyncIso = null,
                measurements = persistentListOf(),
                weight = persistentListOf(),
                today = "2026-09-08",
                enabledKinds = persistentListOf<MetricKind>().toPersistentSet(),
                zone = java.time.ZoneId.of("UTC"),
                units = app.frank.nutrition.DisplayUnits("cm", "kg"),
                weightUnit = "kg",
                dateFormat = null,
                onExportChange = { },
                onRequestExportPermissions = { exportRequests++ },
                onRemoveImportedData = { removals++ },
            )
        }
        rule.waitUntil(5_000) {
            rule.onAllNodesWithTag("hc-export").fetchSemanticsNodes().isNotEmpty()
        }

        rule.onNodeWithTag("hc-export").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(1, exportRequests)

        rule.onNodeWithTag("hc-remove-data").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(0, removals)
        rule.onNodeWithText("Delete").performClick()
        rule.waitForIdle()
        assertEquals(1, removals)
    }

    @Suppress("DEPRECATION") // StateRestorationTester has no v2 counterpart yet.
    private fun assertPermissionSheetSurvivesRecreation(
        sheet: HealthConnectViewModel.PermissionSheet,
        toggleTag: String,
        granted: Set<String>,
    ) {
        val controller = FakeController()
        val deps = HealthConnectScreenDeps(repo(), controller)
        val vm = HealthConnectViewModel(deps)
        val registry = RecordingPermissionRegistry()
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = registry
        }
        val tester = StateRestorationTester(rule)
        tester.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                HealthConnectScreen(
                    onBack = {},
                    onOpenMetric = {},
                    deps = deps,
                    vm = vm,
                )
            }
        }
        rule.waitUntil(5_000) {
            rule.onAllNodesWithTag(toggleTag).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag(toggleTag).performScrollTo().performClick()
        rule.waitForIdle()
        requireNotNull(registry.launchedRequestCode)

        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        registry.dispatch(granted)

        when (sheet) {
            HealthConnectViewModel.PermissionSheet.EXPORT ->
                rule.waitUntil(5_000) { controller.prefs.exportEnabled }
            HealthConnectViewModel.PermissionSheet.CYCLE ->
                rule.waitUntil(5_000) { controller.cycle.enabled }
            HealthConnectViewModel.PermissionSheet.READ -> error("Unexpected read sheet")
        }
    }

    @Test
    fun `export permission result survives recreation with its request identity`() {
        assertPermissionSheetSurvivesRecreation(
            sheet = HealthConnectViewModel.PermissionSheet.EXPORT,
            toggleTag = "hc-export",
            granted = HealthConnectTypes.read + HealthConnectTypes.write,
        )
    }

    @Test
    fun `cycle permission result survives recreation with its request identity`() {
        assertPermissionSheetSurvivesRecreation(
            sheet = HealthConnectViewModel.PermissionSheet.CYCLE,
            toggleTag = "hc-cycle",
            granted = setOf(HealthConnectTypes.MENSTRUATION_READ),
        )
    }

    @Test
    fun `loading names the Health Connect status being loaded`() {
        rule.setContent {
            HealthConnectContent(
                state = HealthConnectScreenState(availability = HealthConnectUiState.Loading),
                snackbarHostState = androidx.compose.runtime.remember { androidx.compose.material3.SnackbarHostState() },
                lastSyncIso = null,
                measurements = persistentListOf(),
                weight = persistentListOf(),
                today = "2026-09-08",
                enabledKinds = persistentListOf<MetricKind>().toPersistentSet(),
                zone = java.time.ZoneId.of("UTC"),
                units = app.frank.nutrition.DisplayUnits("cm", "kg"),
                weightUnit = "kg",
                dateFormat = null,
            )
        }

        rule.onNodeWithText("Loading Health Connect status").assertIsDisplayed()
        rule.onNodeWithContentDescription("Loading Health Connect status").assertExists()
    }

    @Test
    fun `the cycle toggle asks for its own read permission when switched on`() {
        var cycleRequests = 0
        rule.setContent {
            HealthConnectContent(
                state = HealthConnectScreenState(
                    availability = HealthConnectUiState.Ready(
                        missingRead = false,
                        missingWrite = true
                    ),
                    cycleEnabled = false,
                ),
                snackbarHostState = androidx.compose.runtime.remember { androidx.compose.material3.SnackbarHostState() },
                lastSyncIso = null,
                measurements = persistentListOf(),
                weight = persistentListOf(),
                today = "2026-09-08",
                enabledKinds = persistentListOf<MetricKind>().toPersistentSet(),
                zone = java.time.ZoneId.of("UTC"),
                units = app.frank.nutrition.DisplayUnits("cm", "kg"),
                weightUnit = "kg",
                dateFormat = null,
                onCycleChange = { },
                onRequestCyclePermissions = { cycleRequests++ },
            )
        }
        rule.waitUntil(5_000) {
            rule.onAllNodesWithTag("hc-cycle").fetchSemanticsNodes().isNotEmpty()
        }

        rule.onNodeWithTag("hc-cycle").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(1, cycleRequests)
    }

    @Test
    fun `the cycle toggle is hidden for a male profile`() {
        rule.setContent {
            HealthConnectContent(
                state = HealthConnectScreenState(
                    availability = HealthConnectUiState.Ready(
                        missingRead = false,
                        missingWrite = true
                    ),
                    cycleVisible = false,
                ),
                snackbarHostState = androidx.compose.runtime.remember { androidx.compose.material3.SnackbarHostState() },
                lastSyncIso = null,
                measurements = persistentListOf(),
                weight = persistentListOf(),
                today = "2026-09-08",
                enabledKinds = persistentListOf<MetricKind>().toPersistentSet(),
                zone = java.time.ZoneId.of("UTC"),
                units = app.frank.nutrition.DisplayUnits("cm", "kg"),
                weightUnit = "kg",
                dateFormat = null,
            )
        }
        rule.waitForIdle()

        rule.onNodeWithTag("hc-cycle").assertDoesNotExist()
        rule.onNodeWithTag("hc-auto-sync").assertExists()
        rule.onNodeWithTag("hc-export").assertExists()
    }
}
