package app.frank.nav

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.frank.R
import app.frank.providers.ConnectionsSection
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** [BACKUP_NAV_HINT] duplicates the UI labels of the path it describes; this guards the
 *  drift (the hint itself stays English-only — see its KDoc). */
@RunWith(RobolectricTestRunner::class)
class AppDeepLinksTest {

    @Test
    fun `nav hint names the real screen labels`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        assertTrue(BACKUP_NAV_HINT.contains(ctx.getString(R.string.settings_title)))
        assertTrue(BACKUP_NAV_HINT.contains(ctx.getString(R.string.backup_title)))
    }

    @Test
    fun `ai only targets are the chat list personas and provider connections`() {
        assertTrue(AppDeepLinks.isAiOnly(AppDeepLinks.Target.ChatList()))
        assertTrue(AppDeepLinks.isAiOnly(AppDeepLinks.Target.Personas))
        assertTrue(AppDeepLinks.isAiOnly(AppDeepLinks.Target.Connections(ConnectionsSection.PROVIDERS)))
        assertTrue(AppDeepLinks.isAiOnly(AppDeepLinks.Target.Connections(ConnectionsSection.MODELS)))
        assertFalse(AppDeepLinks.isAiOnly(AppDeepLinks.Target.Health))
        assertFalse(AppDeepLinks.isAiOnly(AppDeepLinks.Target.Reminders))
    }
}
