package app.frank.visual

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import app.frank.health.ProfileDetailScreen
import androidx.test.core.app.ApplicationProvider
import app.frank.health.ProfileDetailScreenDeps
import app.frank.health.Sex
import app.frank.settings.UiPrefs
import app.frank.healthconnect.ChangeTokens
import app.frank.healthconnect.CycleTrackingPort
import app.frank.healthconnect.HealthConnectAvailability
import app.frank.healthconnect.HealthConnectController
import app.frank.healthconnect.HealthConnectPrefsPort
import app.frank.healthconnect.HealthConnectScreen
import app.frank.healthconnect.HealthConnectScreenDeps
import app.frank.healthconnect.HealthConnectSync
import app.frank.healthconnect.HealthConnectTypes
import app.frank.nutrition.MetricKind
import app.frank.nutritionui.AnalyticsScreen
import app.frank.nutritionui.MeasurementsScreen
import app.frank.nutritionui.MeasurementsScreenDeps
import app.frank.openMetricPane
import app.frank.settings.ThemeMode
import app.frank.ui.DailyAreaChart
import java.time.LocalDate
import kotlinx.collections.immutable.toImmutableList
import org.junit.Rule
import org.junit.runner.RunWith
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * The body surfaces at the review default size: the analytics chart (light and
 * dark), every measurements pane (weight/photos, sleep, steps, active minutes,
 * resting heart rate) and the two health surfaces (Health Connect and profile
 * detail).
 *
 * Opt-in: the [VisualReviewGate] runner fires zero test events unless
 * VISUAL_REVIEW is set (see [ReviewDevice] for the matrix classes).
 */
@RunWith(VisualReviewGate::class)
@Config(sdk = [34], qualifiers = "w412dp-h892dp")
class BodyVisualReview {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `analytics`() {
        val repo = nutritionRepo()
        val profiles = profileRepo()
        repo.setGoals {
            it.copy(
                dailyCalories = 2200.0,
                dailyProteinG = 160.0,
                dailyCarbsG = 220.0,
                dailyFatG = 70.0,
                dailyFiberG = 30.0,
                dailySugarG = 45.0,
                dailyCaffeineMg = 400.0,
                dailyWaterMl = 2500,
            )
        }
        val zone = repo.zone()
        val names = listOf(
            "Oatmeal with blueberries", "Chicken pesto pasta", "Turkey sandwich",
            "Steak with sweet potato", "Tofu stir fry", "Pasta bolognese", "Grilled sea bass",
        )
        for (d in 0 until 7) {
            val iso = daysAgoIso(zone, d.toLong())
            repo.logMeal(
                meal(
                    names[d],
                    if (d % 2 == 0) "lunch" else "dinner",
                    1750.0 + d * 60,
                    130.0,
                    190.0,
                    58.0,
                    fiber = 24.0,
                    sugar = 40.0,
                    caffeine = 150.0
                ),
                iso, "",
            )
            repo.logWater(1900 + d * 60, iso)
            repo.logWeight(79_800.0 - d * 80.0, iso)
            repo.logMeasurement(MetricKind.WAIST, 880.0 - d * 2.0, iso)
            repo.logMeasurement(MetricKind.HIP, 990.0 - d, iso)
            repo.logMeasurement(MetricKind.BODY_FAT, 215.0 - d, iso)
            repo.logMeasurement(MetricKind.SLEEP_MINUTES, 430.0 + d * 5, iso)
            repo.logMeasurement(MetricKind.STEPS, 8200.0 + d * 120, iso)
        }
        profiles.update { it.copy(heightCm = 178f, birthDateIso = LocalDate.now().minusYears(32).toString(), sex = Sex.MALE) }
        // Vico's first host in a JVM paints blank under Robolectric native
        // graphics; warm it with a throwaway chart in this composition, then
        // swap to the real screen (one setContent per test rule).
        var warmed by mutableStateOf(false)
        rule.setContent {
            ReviewChrome {
                if (warmed) {
                    AnalyticsScreen(onBack = {}, repo = repo, profileRepo = profiles)
                } else {
                    DailyAreaChart(
                        values = listOf(1f, 2f, 3f).toImmutableList(),
                        goal = 2f,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        warmed = true
        rule.waitForIdle()
        rule.snap("analytics")
    }

    @Test
    fun `analytics dark`() {
        val repo = nutritionRepo()
        val profiles = profileRepo()
        repo.setGoals {
            it.copy(
                dailyCalories = 2200.0,
                dailyProteinG = 160.0,
                dailyCarbsG = 220.0,
                dailyFatG = 70.0
            )
        }
        val zone = repo.zone()
        for (d in 0 until 7) {
            val iso = daysAgoIso(zone, d.toLong())
            repo.logMeal(
                meal("Chicken and rice bowl", "lunch", 1900.0, 140.0, 200.0, 60.0),
                iso,
                ""
            )
            repo.logWater(2100, iso)
            repo.logWeight(79_800.0 - d * 80.0, iso)
        }
        profiles.update { it.copy(heightCm = 178f, birthDateIso = LocalDate.now().minusYears(32).toString(), sex = Sex.MALE) }
        rule.setContent {
            ReviewChrome(mode = ThemeMode.DARK) {
                AnalyticsScreen(onBack = {}, repo = repo, profileRepo = profiles)
            }
        }
        rule.snap("analytics_dark")
    }

    @Test
    fun `measurements`() {
        val repo = nutritionRepo()
        val profiles = profileRepo()
        repo.updateSettings { it.copy(lengthUnit = "cm") }
        repo.setMetricEnabled(MetricKind.WAIST, true)
        repo.setMetricEnabled(MetricKind.BODY_FAT, true)
        for (d in 9 downTo 0) {
            val iso = daysAgoIso(repo.zone(), d.toLong())
            repo.logWeight(78_900.0 - (9 - d) * 110.0, iso)
            repo.logMeasurement(MetricKind.WAIST, 862.0 - (9 - d) * 1.5, iso)
            repo.logMeasurement(MetricKind.BODY_FAT, 224.0 - (9 - d), iso)
        }
        val photoStore = seededPhotoStore(3)
        val photoIds = photoStore.list().map { it.id }
        val latest = repo.weight.value.maxBy { it.loggedAtIso }
        repo.updateWeight(latest.id, latest.weightG, latest.loggedAtIso, photoIds)
        profiles.update { it.copy(heightCm = 178f, birthDateIso = LocalDate.now().minusYears(32).toString(), sex = Sex.MALE) }
        rule.setContent {
            ReviewChrome {
                MeasurementsScreen(
                    onBack = {},
                    deps = MeasurementsScreenDeps(repo, profiles, photoStore),
                )
            }
        }
        rule.snap("measurements")
        // The history row sits below the chart past the fold: LazyColumn only
        // composes it after a scroll.
        repeat(3) {
            if (rule.onAllNodesWithTag("weight-row-${latest.id}").fetchSemanticsNodes().isEmpty()) {
                rule.onRoot().performTouchInput { swipeUp() }
                rule.waitForIdle()
            }
        }
        rule.onNodeWithTag("weight-row-${latest.id}").performClick()
        rule.waitForIdle()
        rule.snap("measurements_weight_photos")
    }

    @Test
    fun `measurements weight single entry`() {
        val repo = nutritionRepo()
        val profiles = profileRepo()
        repo.setGoals { it.copy(targetWeightG = 75_000.0) }
        repo.logWeight(90_000.0, daysAgoIso(repo.zone(), 0, 8))
        profiles.update {
            it.copy(
                heightCm = 175f,
                birthDateIso = LocalDate.now().minusYears(32).toString(),
                sex = Sex.MALE,
            )
        }
        rule.setContent {
            ReviewChrome {
                MeasurementsScreen(onBack = {}, deps = MeasurementsScreenDeps(repo, profiles))
            }
        }
        rule.snap("measurements_weight_single")
    }

    @Test
    fun `measurements weight dialog no photos`() {
        val repo = nutritionRepo()
        val profiles = profileRepo()
        repo.updateSettings { it.copy(lengthUnit = "cm") }
        for (d in 9 downTo 0) {
            repo.logWeight(78_900.0 - (9 - d) * 110.0, daysAgoIso(repo.zone(), d.toLong()))
        }
        profiles.update { it.copy(heightCm = 178f, birthDateIso = LocalDate.now().minusYears(32).toString(), sex = Sex.MALE) }
        rule.setContent {
            ReviewChrome {
                MeasurementsScreen(onBack = {}, deps = MeasurementsScreenDeps(repo, profiles))
            }
        }
        rule.onNodeWithTag("measurement-add-fab").performClick()
        rule.waitForIdle()
        rule.snap("measurements_weight_no_photos")
    }

    @Test
    fun `measurements sleep pane and zone sheet`() {
        val repo = nutritionRepo()
        val profiles = profileRepo()
        repo.updateSettings { it.copy(lengthUnit = "cm") }
        repo.setMetricEnabled(MetricKind.SLEEP_MINUTES, true)
        for (d in 9 downTo 0) {
            // Two short nights inside the window so the sheet's short-nights
            // and debt lines have something to report.
            val minutes = if (d in 3..4) 370.0 else 440.0 - (9 - d) * 2
            repo.logMeasurement(MetricKind.SLEEP_MINUTES, minutes, daysAgoIso(repo.zone(), d.toLong(), 7))
        }
        profiles.update { it.copy(heightCm = 178f, birthDateIso = LocalDate.now().minusYears(32).toString(), sex = Sex.MALE) }
        rule.setContent {
            ReviewChrome {
                MeasurementsScreen(onBack = {}, deps = MeasurementsScreenDeps(repo, profiles))
            }
        }
        rule.openMetricPane("metric-chip-SLEEP_MINUTES")
        rule.onNodeWithTag("metric-SLEEP_MINUTES-chart").assertExists()
        rule.snap("measurements_sleep")
        rule.onNodeWithTag("zone-strip-tap-SLEEP_MINUTES").performClick()
        rule.snap("measurements_zone_sheet")
    }

    @Test
    fun `measurements steps columns`() {
        val repo = nutritionRepo()
        val profiles = profileRepo()
        repo.setMetricEnabled(MetricKind.STEPS, true)
        for (d in 13 downTo 0) {
            val steps = 7_500.0 + (13 - d) * 180.0 + if (d % 3 == 0) 2_500.0 else 0.0
            repo.logMeasurement(MetricKind.STEPS, steps, daysAgoIso(repo.zone(), d.toLong(), 20))
        }
        profiles.update {
            it.copy(
                heightCm = 178f,
                birthDateIso = LocalDate.now().minusYears(32).toString(),
                sex = Sex.MALE,
            )
        }
        rule.setContent {
            ReviewChrome {
                MeasurementsScreen(onBack = {}, deps = MeasurementsScreenDeps(repo, profiles))
            }
        }
        rule.openMetricPane("metric-chip-STEPS")
        rule.onNodeWithTag("metric-STEPS-chart").assertExists()
        rule.snap("measurements_steps")
    }

    @Test
    fun `measurements active minutes columns`() {
        val repo = nutritionRepo()
        val profiles = profileRepo()
        repo.setMetricEnabled(MetricKind.ACTIVE_MINUTES, true)
        for (d in 13 downTo 0) {
            val minutes = 24.0 + (13 - d) * 2.0 + if (d % 4 == 0) 18.0 else 0.0
            repo.logMeasurement(
                MetricKind.ACTIVE_MINUTES,
                minutes,
                daysAgoIso(repo.zone(), d.toLong(), 18),
            )
        }
        profiles.update {
            it.copy(
                heightCm = 178f,
                birthDateIso = LocalDate.now().minusYears(32).toString(),
                sex = Sex.MALE,
            )
        }
        rule.setContent {
            ReviewChrome {
                MeasurementsScreen(onBack = {}, deps = MeasurementsScreenDeps(repo, profiles))
            }
        }
        rule.openMetricPane("metric-chip-ACTIVE_MINUTES")
        rule.onNodeWithTag("metric-ACTIVE_MINUTES-chart").assertExists()
        rule.snap("measurements_active_minutes")
    }

    @Test
    fun `measurements resting heart rate line`() {
        val repo = nutritionRepo()
        val profiles = profileRepo()
        repo.setMetricEnabled(MetricKind.RESTING_HR, true)
        for (d in 13 downTo 0) {
            val hr = 58.0 - (13 - d) * 0.2 + if (d % 5 == 0) 2.0 else 0.0
            repo.logMeasurement(
                MetricKind.RESTING_HR,
                hr,
                daysAgoIso(repo.zone(), d.toLong(), 7),
            )
        }
        profiles.update {
            it.copy(
                heightCm = 178f,
                birthDateIso = LocalDate.now().minusYears(32).toString(),
                sex = Sex.MALE,
            )
        }
        rule.setContent {
            ReviewChrome {
                MeasurementsScreen(onBack = {}, deps = MeasurementsScreenDeps(repo, profiles))
            }
        }
        rule.openMetricPane("metric-chip-RESTING_HR")
        rule.onNodeWithTag("metric-RESTING_HR-chart").assertExists()
        rule.snap("measurements_resting_hr")
    }

    @Test
    fun `healthconnect`() {
        val controller = object : HealthConnectController {
            override val prefs: HealthConnectPrefsPort = object : HealthConnectPrefsPort {
                override var autoSync: Boolean = true
                override var exportEnabled: Boolean = false
                override var lastSyncIso: String? = null
                override var lastSyncZone: String? = null
                override var lastEnabledMetrics: Set<String>? = null
                override var changeTokens: ChangeTokens? = null
                override var historyImported: Boolean = false
                override var lastExportVerifyIso: String? = null

                override suspend fun readExportLedger(): Map<String, String> = emptyMap()

                override suspend fun writeExportLedger(ledger: Map<String, String>) = Unit
            }

            override val cycle: CycleTrackingPort = object : CycleTrackingPort {
                override var enabled: Boolean = false
                override var periodStartsIso: List<String> = emptyList()
                override var flowLogIso: List<String> = emptyList()
            }

            override fun availability(): HealthConnectAvailability =
                HealthConnectAvailability.AVAILABLE

            override suspend fun grantedPermissions(): Set<String> = HealthConnectTypes.read
            override suspend fun syncNow(): HealthConnectSync.SyncResult =
                HealthConnectSync.SyncResult(imported = 3, updated = 1)

            override fun openInStore() {}
        }
        val repo = nutritionRepo()
        seedWeightHistory(repo, days = 6)
        rule.setContent {
            ReviewChrome {
                HealthConnectScreen(
                    onBack = {},
                    onOpenMetric = {},
                    deps = HealthConnectScreenDeps(repo, controller)
                )
            }
        }
        rule.snap("healthconnect")
        rule.onNodeWithTag("hc-cycle").performScrollTo()
        rule.snap("healthconnect_cycle")
    }

    @Test
    fun `profile detail`() {
        val repo = nutritionRepo()
        val profiles = profileRepo()
        repo.logWeight(78_400.0, atHour(repo, 7, 30))
        seedWeightHistory(repo)
        profiles.update {
            it.copy(
                heightCm = 178f,
                birthDateIso = LocalDate.now().minusYears(32).toString(),
                sex = Sex.MALE
            )
        }
        rule.setContent {
            ReviewChrome {
                ProfileDetailScreen(
                    onBack = {},
                    onOpenGoals = {},
                    deps = ProfileDetailScreenDeps(
                        profiles,
                        repo,
                        UiPrefs(ApplicationProvider.getApplicationContext()),
                    ),
                )
            }
        }
        rule.snap("profile_detail")
    }
}
