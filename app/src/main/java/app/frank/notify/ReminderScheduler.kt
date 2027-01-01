package app.frank.notify

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import timber.log.Timber
import java.time.ZoneId
import java.time.ZonedDateTime

class ReminderScheduler(private val context: Context) {

    private val alarmManager: AlarmManager?
        get() = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager

    /** Schedules every enabled reminder in the user's diary zone. The default comes
     *  from the snapshot persisted in [ReminderSettings], so cold receivers do not
     *  need Room; passing the device default for an explicit diary zone would fire
     *  every reminder at the wrong local time.
     *
     *  While the pause is active ([ReminderSettings.pausedUntil] in the future in
     *  the diary zone) the recurring groups stay unarmed and a single resume
     *  alarm is set for local midnight on the resume date; its fire re-reads the
     *  settings (pause expired by then) and re-arms everything. One-shots are
     *  explicit dated commitments, not nudges: they are armed regardless of the
     *  pause. A one-shot whose moment passed while the device was off or the
     *  process was dead fires immediately on the next re-arm (an AlarmManager
     *  trigger in the past fires right away) — a reminder late by hours is worth
     *  delivering; [ReminderSettings.normalized] is the backstop that retires
     *  one-shots stale past a day. Recurring slots missed while the device was
     *  off are deliberately skipped: a stale "log breakfast" at 15:00 is noise,
     *  and the next day's slot arms on schedule.
     *
     *  Snoozed fires ([scheduleSnooze]) are deliberately outside
     *  [allRequestCodes]: a settings change re-arms the recurring alarms but must
     *  not cancel an explicit "later" the user just asked for. The receiver
     *  instead drops a snoozed fire whose group was disabled in the meantime. */
    fun schedule(settings: ReminderSettings, zone: ZoneId = settings.zone()) {
        val am = alarmManager ?: return

        cancelAll()

        // One-shots are explicit dated commitments, not nudges: they arm
        // regardless of the pause below (a vacation mode suspends the
        // recurring groups, never a promise made for a specific moment).
        settings.oneShots.forEachIndexed { index, reminder ->
            scheduleOneShot(am, ONE_SHOT_REQUEST_BASE + index, reminder)
        }

        val now = ZonedDateTime.now(zone)
        if (settings.isPausedAt(now)) {
            val resumeAt = settings.pausedUntilInstant(zone) ?: return
            setAlarm(
                am,
                resumeAt.toInstant().toEpochMilli(),
                broadcastPendingIntent(REQUEST_RESUME, ReminderType.RESUME),
            )
            return
        }

        val anyEnabled = settings.mealEnabled || settings.waterEnabled ||
            settings.eveningEnabled || settings.weeklyEnabled || settings.measurementEnabled
        if (anyEnabled) ensureChannels(context)

        if (settings.mealEnabled) {
            settings.mealTimes.forEachIndexed { index, reminder ->
                scheduleDaily(
                    MEAL_REQUEST_BASE + index,
                    reminder.hour,
                    reminder.minute,
                    ReminderType.MEAL,
                    zone,
                    mealType = reminder.type,
                )
            }
        }
        if (settings.waterEnabled && settings.waterTrackingOn) {
            for (hour in settings.waterHours) {
                scheduleDaily(REQUEST_WATER_BASE + hour, hour, 0, ReminderType.WATER, zone)
            }
        }
        if (settings.eveningEnabled) {
            scheduleDaily(
                REQUEST_EVENING,
                settings.eveningHour,
                settings.eveningMinute,
                ReminderType.EVENING,
                zone
            )
        }
        if (settings.weeklyEnabled) {
            scheduleWeekly(
                REQUEST_WEEKLY,
                settings.weeklyDayOfWeek,
                settings.weeklyHour,
                0,
                zone,
                ReminderType.WEEKLY,
            )
        }
        if (settings.measurementEnabled) {
            scheduleWeekly(
                REQUEST_MEASUREMENT,
                settings.measurementDayOfWeek,
                settings.measurementHour,
                settings.measurementMinute,
                zone,
                ReminderType.MEASUREMENT,
            )
        }
    }

    fun cancelAll() {
        val am = alarmManager ?: return
        for (code in allRequestCodes()) {
            val pi = PendingIntent.getBroadcast(
                context,
                code,
                reminderIntent(),
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
            )
            if (pi != null) am.cancel(pi)
        }
    }

    /** Arms one snoozed fire for [wire], [minutes] from now. The wire is carried
     *  as given, so a snooze taken on a notification another version posted still
     *  re-arms. The alarm PendingIntent code is stable per slot
     *  ([SNOOZE_REQUEST_BASE] + slot) and outside [allRequestCodes], while the
     *  fired intent carries the original slot [requestCode] back so the snoozed
     *  fire keeps the original notification id instead of drifting upward. No-op
     *  when a snooze of the same slot is already pending (the same request code
     *  replaces it — the newest "later" wins). */
    fun scheduleSnooze(
        wire: String,
        mealType: String?,
        requestCode: Int,
        oneShotId: String?,
        message: String?,
        minutes: Int,
    ) {
        val am = alarmManager ?: return
        val code = SNOOZE_REQUEST_BASE + requestCode.coerceAtLeast(0)
        setAlarm(
            am,
            System.currentTimeMillis() + minutes * 60_000L,
            PendingIntent.getBroadcast(
                context,
                code,
                reminderIntent(
                    wire,
                    requestCode,
                    mealType = mealType,
                    oneShotId = oneShotId,
                    oneShotMessage = message,
                    snooze = true,
                ),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        )
    }

    private fun scheduleDaily(
        requestCode: Int,
        hour: Int,
        minute: Int,
        type: ReminderType,
        zone: ZoneId,
        mealType: String? = null,
    ) {
        val am = alarmManager ?: return
        setAlarm(am, nextTriggerAt(hour, minute, zone), broadcastPendingIntent(requestCode, type, mealType))
    }

    private fun scheduleWeekly(
        requestCode: Int,
        dayOfWeek: Int,
        hour: Int,
        minute: Int,
        zone: ZoneId,
        type: ReminderType,
    ) {
        val am = alarmManager ?: return
        setAlarm(
            am,
            nextWeeklyAt(dayOfWeek, hour, minute, zone, ZonedDateTime.now(zone)),
            broadcastPendingIntent(requestCode, type),
        )
    }

    private fun scheduleOneShot(am: AlarmManager, requestCode: Int, reminder: OneShotReminder) {
        setAlarm(
            am,
            reminder.atEpochMs,
            PendingIntent.getBroadcast(
                context,
                requestCode,
                reminderIntent(
                    ReminderType.ONESHOT.wire,
                    requestCode,
                    oneShotId = reminder.id,
                    oneShotMessage = reminder.message,
                ),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        )
    }

    private fun setAlarm(am: AlarmManager, triggerAt: Long, pi: PendingIntent) {
        val exactAllowed =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        try {
            if (exactAllowed) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            }
        } catch (e: SecurityException) {
            Timber.w(e, "exact alarm denied mid-flight; falling back to inexact")
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        }
    }

    private fun broadcastPendingIntent(
        requestCode: Int,
        type: ReminderType,
        mealType: String? = null,
    ): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            requestCode,
            reminderIntent(type.wire, requestCode, mealType = mealType),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun reminderIntent(
        wire: String? = null,
        requestCode: Int? = null,
        mealType: String? = null,
        oneShotId: String? = null,
        oneShotMessage: String? = null,
        snooze: Boolean = false,
    ): Intent =
        Intent(context, ReminderReceiver::class.java).apply {
            action = ReminderReceiver.ACTION
            if (wire != null) putExtra(ReminderReceiver.EXTRA_TYPE, wire)
            if (requestCode != null) putExtra(ReminderReceiver.EXTRA_REQUEST_CODE, requestCode)
            if (mealType != null) putExtra(ReminderReceiver.EXTRA_MEAL_TYPE, mealType)
            if (oneShotId != null) putExtra(ReminderReceiver.EXTRA_ONESHOT_ID, oneShotId)
            if (oneShotMessage != null) putExtra(ReminderReceiver.EXTRA_ONESHOT_MESSAGE, oneShotMessage)
            if (snooze) putExtra(ReminderReceiver.EXTRA_SNOOZE, true)
        }

    /** Next [hour]:[minute] wall-clock instant in [zone] — `ZonedDateTime.now(zone)`
     *  plus `withHour/withMinute`, matching the diary-day arithmetic everywhere else
     *  (a gap day where the wall time does not exist resolves through the zone's
     *  default offset rules). */
    private fun nextTriggerAt(hour: Int, minute: Int, zone: ZoneId): Long {
        val now = ZonedDateTime.now(zone)
        var next = now.withHour(hour).withMinute(minute).withSecond(0).withNano(0)
        if (!next.isAfter(now)) next = next.plusDays(1)
        return next.toInstant().toEpochMilli()
    }

    private fun allRequestCodes(): List<Int> =
        (MEAL_REQUEST_BASE until MEAL_REQUEST_BASE + MealReminder.MAX_TIMES).toList() +
            listOf(REQUEST_EVENING, REQUEST_WEEKLY, REQUEST_MEASUREMENT, REQUEST_RESUME) +
            // The full 0..23 span: smart water schedules derive hours from wake/bedtime
            // (0..23), so a cancel set limited to the manual-chip range would leak
            // alarms that nothing can cancel any more.
            (0..23).map { REQUEST_WATER_BASE + it } +
            (ONE_SHOT_REQUEST_BASE until ONE_SHOT_REQUEST_BASE + OneShotReminder.MAX_ONE_SHOTS)

    companion object {
        private const val MEAL_REQUEST_BASE = 200
        // The request code does not depend on the weekday: schedule() re-arms on
        // every change, and one weekly alarm per settings snapshot is all we need.
        private const val REQUEST_EVENING = 2
        private const val REQUEST_WEEKLY = 3
        private const val REQUEST_MEASUREMENT = 4
        private const val REQUEST_RESUME = 5
        private const val REQUEST_WATER_BASE = 100
        private const val ONE_SHOT_REQUEST_BASE = 400
        internal const val SNOOZE_REQUEST_BASE = 600
    }
}

/**
 * Next wall-clock occurrence of [dayOfWeek] (ISO 1..7) at [hour]:[minute] in
 * [zone], skipping today when that time has passed. Pure so DST and rollover
 * cases are testable without an AlarmManager.
 */
internal fun nextWeeklyAt(
    dayOfWeek: Int,
    hour: Int,
    minute: Int,
    zone: ZoneId,
    now: ZonedDateTime = ZonedDateTime.now(zone),
): Long {
    val target = dayOfWeek.coerceIn(1, 7)
    val daysAhead = (target - now.dayOfWeek.value + 7) % 7
    var next = now.withHour(hour).withMinute(minute).withSecond(0).withNano(0)
        .plusDays(daysAhead.toLong())
    if (!next.isAfter(now)) next = next.plusDays(7)
    return next.toInstant().toEpochMilli()
}
