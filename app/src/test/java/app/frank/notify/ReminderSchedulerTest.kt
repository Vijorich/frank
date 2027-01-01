package app.frank.notify

import android.app.AlarmManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import java.time.ZonedDateTime

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ReminderSchedulerTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private val alarmManager: AlarmManager
        get() = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    @Test
    fun `meal enabled schedules one doze friendly alarm per meal time`() {
        val scheduler = ReminderScheduler(context)
        scheduler.schedule(
            ReminderSettings(
                mealEnabled = true,
                mealTimes = MealReminder.DEFAULTS + MealReminder(MealReminder.TYPE_SNACK, 16, 0),
            ),
        )
        val alarms = shadowOf(alarmManager).scheduledAlarms
        assertEquals(4, alarms.size)
        alarms.forEach { assertEquals(0L, it.intervalMs) }
    }

    @Test
    fun `exact alarms used when permitted`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val scheduler = ReminderScheduler(context)
        scheduler.schedule(
            ReminderSettings(
                mealEnabled = true,
                mealTimes = MealReminder.DEFAULTS.take(1)
            )
        )
        val alarm = shadowOf(alarmManager).scheduledAlarms.single()
        assertTrue(alarm.isAllowWhileIdle)
        assertEquals(0L, alarm.windowLengthMs)
    }

    @Test
    fun `inexact alarm used when exact denied`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        try {
            val scheduler = ReminderScheduler(context)
            scheduler.schedule(
                ReminderSettings(
                    mealEnabled = true,
                    mealTimes = MealReminder.DEFAULTS.take(1)
                )
            )
            val alarm = shadowOf(alarmManager).scheduledAlarms.single()
            assertTrue(alarm.isAllowWhileIdle)
            assertEquals(0L, alarm.intervalMs)
        } finally {
            ShadowAlarmManager.setCanScheduleExactAlarms(true)
        }
    }

    @Test
    fun `meal disabled schedules no alarms`() {
        val scheduler = ReminderScheduler(context)
        scheduler.schedule(ReminderSettings(mealEnabled = false))
        assertTrue(shadowOf(alarmManager).scheduledAlarms.isEmpty())
    }

    @Test
    fun `meal alarm fires at next occurrence of the stored time`() {
        val scheduler = ReminderScheduler(context)
        scheduler.schedule(
            ReminderSettings(
                mealEnabled = true,
                mealTimes = listOf(MealReminder(MealReminder.TYPE_BREAKFAST, 8, 0)),
            ),
        )
        val alarm = shadowOf(alarmManager).scheduledAlarms.single()
        assertNextEightAm(alarm.triggerAtMs, java.time.ZoneId.systemDefault())
    }

    @Test
    fun `water reminders armed only while water tracking is on`() {
        // The reminder toggles can be on while the water-tracking opt-in is off:
        // the stored hours survive, but no alarm may fire for a hidden surface.
        val scheduler = ReminderScheduler(context)
        scheduler.schedule(
            ReminderSettings(
                waterEnabled = true,
                waterHours = listOf(9, 12, 18),
                waterTrackingOn = false,
            ),
        )
        assertTrue(shadowOf(alarmManager).scheduledAlarms.isEmpty())

        scheduler.schedule(
            ReminderSettings(
                waterEnabled = true,
                waterHours = listOf(9, 12, 18),
                waterTrackingOn = true,
            ),
        )
        assertEquals(3, shadowOf(alarmManager).scheduledAlarms.size)
    }

    @Test
    fun `meal alarm fires at the wall-clock time in the configured diary zone`() {
        // Robolectric's device zone is UTC; Tokyo is 9 hours off it, so an
        // implementation arming in the device zone fails this by hours.
        val zone = java.time.ZoneId.of("Asia/Tokyo")
        ReminderScheduler(context).schedule(
            ReminderSettings(
                mealEnabled = true,
                mealTimes = listOf(MealReminder(MealReminder.TYPE_BREAKFAST, 8, 0)),
            ),
            zone,
        )
        val alarm = shadowOf(alarmManager).scheduledAlarms.single()
        assertNextEightAm(alarm.triggerAtMs, zone)
    }

    /** Robust to the test crossing the 08:00 boundary while it runs. */
    @Test
    fun `weekly occurrence uses the chosen weekday and rolls a passed time to next week`() {
        val zone = java.time.ZoneId.of("UTC")
        val wednesday = ZonedDateTime.parse("2026-09-09T10:00:00Z")

        val laterToday = nextWeeklyAt(3, 12, 0, zone, wednesday)
        assertEquals(
            "2026-09-09T12:00:00Z",
            java.time.Instant.ofEpochMilli(laterToday).toString(),
        )

        val passed = nextWeeklyAt(3, 9, 0, zone, wednesday)
        assertEquals(
            "2026-09-16T09:00:00Z",
            java.time.Instant.ofEpochMilli(passed).toString(),
        )

        val sunday = nextWeeklyAt(7, 8, 0, zone, wednesday)
        assertEquals(
            "2026-09-13T08:00:00Z",
            java.time.Instant.ofEpochMilli(sunday).toString(),
        )
    }

    @Test
    fun `weekly occurrence crosses a DST gap without firing early`() {
        val zone = java.time.ZoneId.of("America/New_York")
        val beforeGap = ZonedDateTime.parse("2026-03-07T12:00:00-05:00")
        val alarm = nextWeeklyAt(7, 2, 30, zone, beforeGap)
        val local = java.time.Instant.ofEpochMilli(alarm).atZone(zone)
        assertEquals(java.time.LocalDate.of(2026, 3, 8), local.toLocalDate())
        assertTrue("not in the DST gap: $local", local.hour == 3)
    }

    private fun assertNextEightAm(alarmMs: Long, zone: java.time.ZoneId) {
        val now = ZonedDateTime.now(zone)
        val local = java.time.Instant.ofEpochMilli(alarmMs).atZone(zone)
        assertEquals(8, local.hour)
        assertEquals(0, local.minute)
        assertEquals(0, local.second)
        assertEquals(0, local.nano)
        assertTrue("alarm is in the past: $local", alarmMs >= now.minusMinutes(1).toInstant().toEpochMilli())
        assertTrue("alarm is too far out: $local", alarmMs <= now.plusDays(1).plusHours(1).toInstant().toEpochMilli())
    }

    @Test
    fun `cancel all clears every scheduled reminder`() {
        val scheduler = ReminderScheduler(context)
        scheduler.schedule(
            ReminderSettings(
                mealEnabled = true,
                waterEnabled = true,
                eveningEnabled = true,
                weeklyEnabled = true,
                measurementEnabled = true,
            ),
        )
        assertTrue(shadowOf(alarmManager).scheduledAlarms.isNotEmpty())
        scheduler.cancelAll()
        assertTrue(shadowOf(alarmManager).scheduledAlarms.isEmpty())
    }

    private fun alarmTypes(): List<ReminderType?> = shadowOf(alarmManager).scheduledAlarms.map {
        ReminderType.fromWire(
            shadowOf(it.operation).savedIntent.getStringExtra(ReminderReceiver.EXTRA_TYPE)
        )
    }

    @Test
    fun `measurement check-in arms one weekly alarm`() {
        ReminderScheduler(context).schedule(
            ReminderSettings(
                measurementEnabled = true,
                measurementDayOfWeek = 6,
                measurementHour = 9,
                measurementMinute = 30,
            ),
        )
        val alarms = shadowOf(alarmManager).scheduledAlarms
        assertEquals(1, alarms.size)
        assertEquals(listOf(ReminderType.MEASUREMENT), alarmTypes())
    }

    @Test
    fun `one-shot arms at its stored instant with its id and message`() {
        val at = System.currentTimeMillis() + 7_200_000
        ReminderScheduler(context).schedule(
            ReminderSettings(oneShots = listOf(OneShotReminder("id-42", at, "Vitamins"))),
        )
        val alarm = shadowOf(alarmManager).scheduledAlarms.single()
        assertEquals(at, alarm.triggerAtMs)
        val intent = shadowOf(alarm.operation).savedIntent
        assertEquals(
            ReminderType.ONESHOT,
            ReminderType.fromWire(intent.getStringExtra(ReminderReceiver.EXTRA_TYPE)),
        )
        assertEquals("id-42", intent.getStringExtra(ReminderReceiver.EXTRA_ONESHOT_ID))
        assertEquals("Vitamins", intent.getStringExtra(ReminderReceiver.EXTRA_ONESHOT_MESSAGE))
    }

    @Test
    fun `meal alarms carry their meal type for the diary-aware gate`() {
        ReminderScheduler(context).schedule(
            ReminderSettings(
                mealEnabled = true,
                mealTimes = listOf(MealReminder(MealReminder.TYPE_LUNCH, 13, 0)),
            ),
        )
        val intent = shadowOf(
            shadowOf(alarmManager).scheduledAlarms.single().operation
        ).savedIntent
        assertEquals(MealReminder.TYPE_LUNCH, intent.getStringExtra(ReminderReceiver.EXTRA_MEAL_TYPE))
    }

    @Test
    fun `pause arms only the resume alarm while one-shots stay live`() {
        val zone = java.time.ZoneId.systemDefault()
        val resumeOn = java.time.LocalDate.now(zone).plusDays(2).toString()
        val at = System.currentTimeMillis() + 3_600_000
        ReminderScheduler(context).schedule(
            ReminderSettings(
                mealEnabled = true,
                pausedUntil = resumeOn,
                oneShots = listOf(OneShotReminder("os1", at, "Vitamins")),
            ),
        )
        val types = alarmTypes()
        assertEquals(2, types.size)
        assertTrue(types.contains(ReminderType.RESUME))
        // One-shots are explicit promises: the pause never suspends them.
        assertTrue(types.contains(ReminderType.ONESHOT))
        assertTrue(types.none { it == ReminderType.MEAL })
    }

    @Test
    fun `a pause that is already over arms the recurring groups normally`() {
        ReminderScheduler(context).schedule(
            ReminderSettings(mealEnabled = true, pausedUntil = "2020-01-01"),
        )
        val types = alarmTypes()
        assertTrue(types.contains(ReminderType.MEAL))
        assertTrue(types.none { it == ReminderType.RESUME })
    }

    @Test
    fun `snooze alarm uses a per-slot pending intent code and the original request code`() {
        val scheduler = ReminderScheduler(context)
        repeat(2) {
            scheduler.scheduleSnooze(
                ReminderType.MEAL.wire,
                MealReminder.TYPE_LUNCH,
                requestCode = 205,
                oneShotId = null,
                message = null,
                minutes = 30,
            )
            val alarm = shadowOf(alarmManager).scheduledAlarms.single()
            val pending = shadowOf(alarm.operation)
            assertEquals(ReminderScheduler.SNOOZE_REQUEST_BASE + 205, pending.requestCode)
            val fired = pending.savedIntent
            assertEquals(205, fired.getIntExtra(ReminderReceiver.EXTRA_REQUEST_CODE, -1))
            assertEquals(MealReminder.TYPE_LUNCH, fired.getStringExtra(ReminderReceiver.EXTRA_MEAL_TYPE))
            assertTrue(fired.getBooleanExtra(ReminderReceiver.EXTRA_SNOOZE, false))
        }
    }

    @Test
    fun `snoozed fires survive a settings re-arm`() {
        val scheduler = ReminderScheduler(context)
        scheduler.scheduleSnooze(
            ReminderType.MEAL.wire,
            MealReminder.TYPE_LUNCH,
            requestCode = 205,
            oneShotId = null,
            message = null,
            minutes = 30,
        )
        assertEquals(1, shadowOf(alarmManager).scheduledAlarms.size)

        // A settings change re-arms the recurring groups, but the snooze the
        // user just asked for is deliberately outside the cancel set: the
        // receiver drops it only if its group was disabled meanwhile.
        scheduler.schedule(ReminderSettings(mealEnabled = true))
        val snoozed = shadowOf(alarmManager).scheduledAlarms.filter {
            shadowOf(it.operation).savedIntent.getBooleanExtra(ReminderReceiver.EXTRA_SNOOZE, false)
        }
        assertEquals(1, snoozed.size)
        assertEquals(
            MealReminder.TYPE_LUNCH,
            snoozed.single().let { shadowOf(it.operation).savedIntent }
                .getStringExtra(ReminderReceiver.EXTRA_MEAL_TYPE),
        )
    }

}
