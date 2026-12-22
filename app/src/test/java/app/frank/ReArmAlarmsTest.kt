package app.frank

import android.app.AlarmManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.notify.MealReminder
import app.frank.notify.ReminderSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Covers the cold-start re-arm path that the Robolectric fingerprint gate in
 *  App.onCreate keeps out of every booting test: the seam must re-arm the
 *  reminders in one call, in the diary zone persisted for cold receivers. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ReArmAlarmsTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private val alarmManager: AlarmManager
        get() = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    @Test
    fun `re arm alarms schedules the reminders`() {
        reArmAlarms(
            context,
            ReminderSettings(
                mealEnabled = true,
                mealTimes = listOf(MealReminder(MealReminder.TYPE_BREAKFAST, 8, 0))
            ),
        )
        val alarms = shadowOf(alarmManager).scheduledAlarms
        assertEquals(1, alarms.size)
        assertTrue(alarms.all { it.isAllowWhileIdle })
    }

    @Test
    fun `re arm alarms uses the diary zone persisted for cold receivers`() {
        val zone = java.time.ZoneId.of("Asia/Tokyo")
        reArmAlarms(
            context,
            ReminderSettings(
                mealEnabled = true,
                mealTimes = listOf(MealReminder(MealReminder.TYPE_BREAKFAST, 8, 0)),
                diaryTimeZone = zone.id,
            ),
        )
        val alarm = shadowOf(alarmManager).scheduledAlarms.single()
        val local = java.time.Instant.ofEpochMilli(alarm.triggerAtMs).atZone(zone)
        assertEquals(8, local.hour)
        assertEquals(0, local.minute)
    }
}
