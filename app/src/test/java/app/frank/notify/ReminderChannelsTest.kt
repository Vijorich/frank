package app.frank.notify

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ReminderChannelsTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val manager: NotificationManager
        get() = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    @Before
    fun clearChannels() {
        ReminderType.entries.mapNotNull { it.channel }.forEach(manager::deleteNotificationChannel)
    }

    @Test
    fun `every reminder type gets its own channel`() {
        ensureChannels(context)
        assertEquals(
            NotificationManager.IMPORTANCE_HIGH,
            manager.getNotificationChannel(CHANNEL_MEAL)!!.importance,
        )
        for (id in listOf(
            CHANNEL_WATER,
            CHANNEL_MEASUREMENT,
            CHANNEL_ONESHOT,
        )) {
            val channel: NotificationChannel? = manager.getNotificationChannel(id)
            assertNotNull(channel)
            assertEquals(NotificationManager.IMPORTANCE_DEFAULT, channel!!.importance)
        }
    }

    @Test
    fun `each type routes to its own channel`() {
        // The channel ids are the OS's keys for the user's per-type settings:
        // one per notifying type, never shared, never RESUME's.
        val ids = ReminderType.entries.mapNotNull { it.channel }
        assertEquals(4, ids.size)
        assertEquals(ids.distinct(), ids)
        assertEquals(
            listOf(
                CHANNEL_MEAL,
                CHANNEL_WATER,
                CHANNEL_MEASUREMENT,
                CHANNEL_ONESHOT,
            ),
            ids,
        )
    }

    @Test
    fun `ensureChannels deletes the retired evening and weekly channels`() {
        for (id in RETIRED_CHANNELS) {
            manager.createNotificationChannel(
                NotificationChannel(id, id, NotificationManager.IMPORTANCE_DEFAULT),
            )
            assertNotNull(manager.getNotificationChannel(id))
        }
        ensureChannels(context)
        for (id in RETIRED_CHANNELS) {
            assertNull(manager.getNotificationChannel(id))
        }
    }
}
