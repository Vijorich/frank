package app.frank.notify

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationManagerCompat
import app.frank.R

/** Notification channel of a meal nudge. The ids are the OS's keys for the user's
 *  per-type notification settings: renaming one resets what the user silenced. */
internal const val CHANNEL_MEAL = "meal_reminders"
internal const val CHANNEL_WATER = "water_reminders"
internal const val CHANNEL_MEASUREMENT = "measurement_reminders"
internal const val CHANNEL_ONESHOT = "one_shot_reminders"

/** Channels of removed reminder types; [ensureChannels] deletes them so old
 *  groups do not linger in the system notification settings. */
internal val RETIRED_CHANNELS = listOf("evening_reminders", "weekly_reminders")

internal const val DEEP_LINK_NUTRITION = "frank://app/nutrition"
internal const val DEEP_LINK_MEAL = "frank://app/meal"
internal const val DEEP_LINK_WATER = "frank://app/water"
internal const val DEEP_LINK_CHATS = "frank://app/chats"
internal const val DEEP_LINK_MEASUREMENTS = "frank://app/weight"

/**
 * Every fire [ReminderReceiver] handles, with the whole notification it posts.
 *
 * [wire] is what rides in [ReminderReceiver.EXTRA_TYPE] inside the alarm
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
) {
    MEAL(
        wire = "meal",
        channel = CHANNEL_MEAL,
        channelNameRes = R.string.notif_channel_meal,
        titleRes = R.string.notif_meal_title,
        deepLink = DEEP_LINK_MEAL,
        importance = NotificationManager.IMPORTANCE_HIGH,
    ),
    WATER(
        wire = "water",
        channel = CHANNEL_WATER,
        channelNameRes = R.string.notif_channel_water,
        titleRes = R.string.notif_water_title,
        deepLink = DEEP_LINK_WATER,
        importance = NotificationManager.IMPORTANCE_DEFAULT,
    ),
    MEASUREMENT(
        wire = "measurement",
        channel = CHANNEL_MEASUREMENT,
        channelNameRes = R.string.notif_channel_measurement,
        titleRes = R.string.notif_measurement_title,
        deepLink = DEEP_LINK_MEASUREMENTS,
        importance = NotificationManager.IMPORTANCE_DEFAULT,
    ),
    ONESHOT(
        wire = "one_shot",
        channel = CHANNEL_ONESHOT,
        channelNameRes = R.string.notif_channel_oneshot,
        titleRes = R.string.notif_oneshot_title,
        // Opens the coach; the receiver appends the commitment as a draft.
        deepLink = DEEP_LINK_CHATS,
        importance = NotificationManager.IMPORTANCE_DEFAULT,
    ),

    /** The pause expired: re-arm from the fresh settings and post nothing. */
    RESUME(
        wire = "resume",
        channel = null,
        channelNameRes = null,
        titleRes = null,
        deepLink = null,
        importance = null,
    ),
    ;

    companion object {
        /** The type for an [ReminderReceiver.EXTRA_TYPE] value; null when the extra
         *  is absent or carries a wire value this build does not know. Absent means
         *  there is nothing to handle; unknown means the fire has no spec here, so
         *  callers still re-arm instead of dropping it. */
        fun fromWire(wire: String?): ReminderType? = entries.firstOrNull { it.wire == wire }
    }
}

/**
 * One channel per reminder type so the user can silence water (or any other type)
 * without killing all reminders. Only meals get HIGH importance; the rest are DEFAULT.
 * Idempotent — safe to call on every schedule/receive; also removes the retired
 * evening and weekly channels.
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
    val compat = NotificationManagerCompat.from(context)
    for (id in RETIRED_CHANNELS) compat.deleteNotificationChannel(id)
}
