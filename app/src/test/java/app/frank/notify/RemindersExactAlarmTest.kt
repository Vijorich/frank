package app.frank.notify

import android.app.AlarmManager
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.nutrition.NutritionGoals
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

/**
 * Exact-alarm access is granted outside the app (the API-31+ settings action), so
 * the screen only sees the deny→allow transition on the next resume. Alarms armed
 * while access was denied keep their inexact (Doze-batched) window until each
 * fires once, so the transition must re-run scheduling — this pins that wiring.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RemindersExactAlarmTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `granting exact alarm access on resume upgrades the armed alarms`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        try {
            ReminderSettingsStore(context) { _, _ -> }.restore(ReminderSettings())
            // The default change callback schedules for real: the inexact alarms
            // already exist before the grant, so the transition must replace them.
            val store = ReminderSettingsStore(context)
            store.setMealEnabled(true)
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            assertEquals(3, shadowOf(alarmManager).scheduledAlarms.size)

            compose.setContent {
                RemindersScreen(
                    onBack = {},
                    deps = RemindersScreenDeps(
                        MutableStateFlow(NutritionGoals(dailyWaterMl = 2000)),
                        MutableStateFlow(app.frank.nutrition.NutritionSettings()),
                        store,
                    ),
                )
            }
            compose.waitForIdle()

            ShadowAlarmManager.setCanScheduleExactAlarms(true)
            compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
            compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            compose.waitForIdle()

            val alarms = shadowOf(alarmManager).scheduledAlarms
            assertEquals(3, alarms.size)
            // A zero window length marks the exact (alarm-clock) schedule the grant
            // enabled; the pre-grant alarms carried the Doze batching window.
            alarms.forEach { assertEquals(0L, it.windowLengthMs) }
        } finally {
            ShadowAlarmManager.setCanScheduleExactAlarms(true)
        }
    }
}
