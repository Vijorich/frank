package app.frank.notify

import android.app.NotificationManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The reminder types are a persisted contract, not just a UI table: the wire name
 * rides in the alarms and notification actions, which outlive the process and the
 * app version, and the channel id is the OS's key for the user's per-type
 * notification settings. This pins both, and the notification each type posts.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ReminderTypeTest {

    private fun assertType(
        type: ReminderType,
        channel: String?,
        titleRes: Int?,
        deepLink: String?,
        importance: Int?,
        snoozable: Boolean,
    ) {
        assertEquals(channel, type.channel)
        assertEquals(titleRes, type.titleRes)
        assertEquals(deepLink, type.deepLink)
        assertEquals(importance, type.importance)
        assertEquals(snoozable, type.snoozable)
    }

    @Test
    fun `wire names stay stable`() {
        assertEquals(
            listOf("meal", "water", "evening", "weekly", "measurement", "one_shot", "resume"),
            ReminderType.entries.map { it.wire },
        )
        ReminderType.entries.forEach { assertEquals(it, ReminderType.fromWire(it.wire)) }
        assertNull(ReminderType.fromWire("unknown"))
        assertNull(ReminderType.fromWire(null))
    }

    @Test
    fun `each type keeps its channel copy deep link and importance`() {
        assertType(
            ReminderType.MEAL,
            channel = CHANNEL_MEAL,
            titleRes = R.string.notif_meal_title,
            deepLink = DEEP_LINK_MEAL,
            importance = NotificationManager.IMPORTANCE_HIGH,
            snoozable = true,
        )
        assertType(
            ReminderType.WATER,
            channel = CHANNEL_WATER,
            titleRes = R.string.notif_water_title,
            deepLink = DEEP_LINK_WATER,
            importance = NotificationManager.IMPORTANCE_DEFAULT,
            snoozable = true,
        )
        assertType(
            ReminderType.EVENING,
            channel = CHANNEL_EVENING,
            titleRes = R.string.notif_evening_title,
            deepLink = DEEP_LINK_NUTRITION,
            importance = NotificationManager.IMPORTANCE_DEFAULT,
            snoozable = true,
        )
        assertType(
            ReminderType.WEEKLY,
            channel = CHANNEL_WEEKLY,
            titleRes = R.string.notif_weekly_title,
            deepLink = DEEP_LINK_ANALYTICS,
            importance = NotificationManager.IMPORTANCE_DEFAULT,
            snoozable = false,
        )
        assertType(
            ReminderType.MEASUREMENT,
            channel = CHANNEL_MEASUREMENT,
            titleRes = R.string.notif_measurement_title,
            deepLink = DEEP_LINK_MEASUREMENTS,
            importance = NotificationManager.IMPORTANCE_DEFAULT,
            snoozable = false,
        )
        assertType(
            ReminderType.ONESHOT,
            channel = CHANNEL_ONESHOT,
            titleRes = R.string.notif_oneshot_title,
            deepLink = DEEP_LINK_CHATS,
            importance = NotificationManager.IMPORTANCE_DEFAULT,
            snoozable = true,
        )
        // The pause expiry is a control fire: it re-arms and posts nothing.
        assertType(
            ReminderType.RESUME,
            channel = null,
            titleRes = null,
            deepLink = null,
            importance = null,
            snoozable = false,
        )
    }
}
