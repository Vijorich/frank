package app.frank.healthconnect

import android.app.ActivityManager
import android.content.Context
import android.os.Process
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.nutrition.MetricKind
import app.frank.nutrition.TestRepos
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Pins the gate [AndroidHealthConnectController.autoSyncIfEnabled] uses before the
 * background-capable read: only a top (foreground) process may read Health Connect
 * without `android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND`. A process
 * held for a foreground service or lower (boot receiver, widget midnight tick) must
 * be treated as background.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class HealthConnectForegroundTest {

    @Test
    fun `only top importance counts as foreground`() {
        setImportance(ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND)
        assertTrue(isProcessForeground())

        setImportance(ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE)
        assertFalse(isProcessForeground())

        setImportance(ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED)
        assertFalse(isProcessForeground())
    }

    @Test
    fun `an unknown permission probe never reports a successful sync`() = runTest {
        // Robolectric has no Health Connect: the availability probe reads
        // unavailable, so the granted set is unknowable — and the controller
        // must report an incomplete pass, never an empty "all done" one that
        // the UI would render as "everything is up to date".
        val app = ApplicationProvider.getApplicationContext<Context>()
        val prefs = HealthConnectPrefs(app)
        val repo = TestRepos.nutrition()
        val controller = AndroidHealthConnectController(
            app,
            HealthConnectSync(NeverUsedSource(), repo, null, prefs),
            HealthConnectExport(NeverUsedSink(), repo, prefs),
            prefs,
            prefs,
        )

        assertFalse(controller.syncNow().complete)
    }

    /** Never called: the controller aborts on the unavailable probe before
     *  any read or write happens. */
    private class NeverUsedSource : HealthConnectSource {
        override suspend fun readDayActivity(
            days: List<LocalDate>,
            zone: ZoneId,
            metrics: Set<MetricKind>,
        ): DayActivityRead = DayActivityRead(emptyMap())

        override suspend fun readBodySamples(
            since: Instant,
            metrics: Set<MetricKind>,
        ): List<BodySample>? = emptyList()

        override suspend fun readLatestHeightCm(): Double? = null

        override suspend fun consumeChanges(
            previous: ChangeTokens?,
            zone: ZoneId,
            granted: Set<String>,
        ): SyncChanges? = null
    }

    private class NeverUsedSink : HealthConnectSink {
        override suspend fun upsertWeight(records: List<ExportWeight>) = false
        override suspend fun upsertWater(records: List<ExportWater>) = false
        override suspend fun upsertMeals(records: List<ExportMeal>) = false
        override suspend fun upsertBodyFat(records: List<ExportBodyFat>) = false
        override suspend fun delete(clientRecordIds: List<String>) = false
        override suspend fun ownExportedIds(): OwnExportIds? = null
    }

    private fun setImportance(importance: Int) {
        val activityManager = ApplicationProvider.getApplicationContext<Context>()
            .getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        shadowOf(activityManager).setProcesses(
            listOf(
                ActivityManager.RunningAppProcessInfo().apply {
                    pid = Process.myPid()
                    this.importance = importance
                },
            ),
        )
    }
}
