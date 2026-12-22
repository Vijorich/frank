package app.frank.notify

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import app.frank.R

/** Notification channel of a meal nudge. The ids are the OS's keys for the user's
 *  per-type notification settings: renaming one resets what the user silenced. */
internal const val CHANNEL_MEAL = "meal_reminders"
internal const val CHANNEL_WATER = "water_reminders"
internal const val CHANNEL_EVENING = "evening_reminders"
internal const val CHANNEL_WEEKLY = "weekly_reminders"
internal const val CHANNEL_MEASUREMENT = "measurement_reminders"
internal const val CHANNEL_ONESHOT = "one_shot_reminders"

internal const val DEEP_LINK_NUTRITION = "frank://app/nutrition"
internal const val DEEP_LINK_MEAL = "frank://app/meal"
internal const val DEEP_LINK_WATER = "frank://app/water"
internal const val DEEP_LINK_CHATS = "frank://app/chats"
internal const val DEEP_LINK_ANALYTICS = "frank://app/analytics"
internal const val DEEP_LINK_MEASUREMENTS = "frank://app/weight"

/**
 * Every fire [ReminderReceiver] handles, with the whole notification it posts.
 *
 * [wire] is what rides in [ReminderReceiver.EXTRA_TYPE] inside the alarm and snooze
 * [android.app.PendingIntent]s. Those outlive the process and the app version, so a
 * wire value must never change: an alarm armed before an update still fires with the
 * old string.
 *
 * The channel, title, deep link and importance are null for [RESUME] because it is a
 * control fire, not a notification: the pause expiry only re-arms the schedule.
 */
enum class ReminderType(
    val wire: String,
    val channel: String?,
    val channelNameRes: Int?,
    val titleRes: Int?,
    val deepLink: String?,
    val importance: Int?,
    /** Whether the posted notification offers "snooze 30 min". */
    val snoozable: Boolean,
) {
    MEAL(
        wire = "meal",
        channel = CHANNEL_MEAL,
        channelNameRes = R.string.notif_channel_meal,
        titleRes = R.string.notif_meal_title,
        deepLink = DEEP_LINK_MEAL,
        importance = NotificationManager.IMPORTANCE_HIGH,
        snoozable = true,
    ),
    WATER(
        wire = "water",
        channel = CHANNEL_WATER,
        channelNameRes = R.string.notif_channel_water,
        titleRes = R.string.notif_water_title,
        deepLink = DEEP_LINK_WATER,
        importance = NotificationManager.IMPORTANCE_DEFAULT,
        snoozable = true,
    ),
    EVENING(
        wire = "evening",
        channel = CHANNEL_EVENING,
        channelNameRes = R.string.notif_channel_evening,
        titleRes = R.string.notif_evening_title,
        deepLink = DEEP_LINK_NUTRITION,
        importance = NotificationManager.IMPORTANCE_DEFAULT,
        snoozable = true,
    ),
    WEEKLY(
        wire = "weekly",
        channel = CHANNEL_WEEKLY,
        channelNameRes = R.string.notif_channel_weekly,
        titleRes = R.string.notif_weekly_title,
        deepLink = DEEP_LINK_ANALYTICS,
        importance = NotificationManager.IMPORTANCE_DEFAULT,
        snoozable = false,
    ),
    MEASUREMENT(
        wire = "measurement",
        channel = CHANNEL_MEASUREMENT,
        channelNameRes = R.string.notif_channel_measurement,
        titleRes = R.string.notif_measurement_title,
        deepLink = DEEP_LINK_MEASUREMENTS,
        importance = NotificationManager.IMPORTANCE_DEFAULT,
        snoozable = false,
    ),
    ONESHOT(
        wire = "one_shot",
        channel = CHANNEL_ONESHOT,
        channelNameRes = R.string.notif_channel_oneshot,
        titleRes = R.string.notif_oneshot_title,
        // Opens the coach; the receiver appends the commitment as a draft.
        deepLink = DEEP_LINK_CHATS,
        importance = NotificationManager.IMPORTANCE_DEFAULT,
        snoozable = true,
    ),

    /** The pause expired: re-arm from the fresh settings and post nothing. */
    RESUME(
        wire = "resume",
        channel = null,
        channelNameRes = null,
        titleRes = null,
        deepLink = null,
        importance = null,
        snoozable = false,
    ),
    ;

    companion object {
        /** The type for an [ReminderReceiver.EXTRA_TYPE] value; null when the extra
         *  is absent or carries a wire value this build does not know. Absent means
         *  there is nothing to handle; unknown means the fire has no spec here, so
         *  callers still dismiss and re-arm instead of dropping it. */
        fun fromWire(wire: String?): ReminderType? = entries.firstOrNull { it.wire == wire }
    }
}

/**
 * One channel per reminder type so the user can silence water (or any other type)
 * without killing all reminders. Only meals get HIGH importance; the rest are DEFAULT.
 * Idempotent — safe to call on every schedule/receive.
 */
internal fun ensureChannels(context: Context) {
    val manager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    for (type in ReminderType.entries) {
        // RESUME owns no channel: it never posts.
        val id = type.channel ?: continue
        val nameRes = type.channelNameRes ?: continue
        val importance = type.importance ?: continue
        manager.createNotificationChannel(
            NotificationChannel(id, context.getString(nameRes), importance),
        )
    }
}
