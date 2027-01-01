package app.frank.chatvm

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The chat-turn notification uses the app's brand icon and a dedicated channel name. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChatTurnNotificationTest {

    private val context: Context = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun `channel uses its own name and the notification uses the brand icon`() {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.deleteNotificationChannel(ChatTurnNotification.CHANNEL_ID)

        ChatTurnNotification.createChannel(context)
        val channel = manager.getNotificationChannel(ChatTurnNotification.CHANNEL_ID)
        assertNotNull(channel)
        assertEquals(
            context.getString(R.string.notif_channel_chat_turn),
            channel!!.name.toString(),
        )

        val notification = ChatTurnNotification.build(context)
        val icon = notification.smallIcon
        assertNotNull(icon)
        assertEquals(
            R.drawable.ic_stat_frank,
            shadowOf(icon).resId,
        )
    }
}
