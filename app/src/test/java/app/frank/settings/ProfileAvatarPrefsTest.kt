package app.frank.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProfileAvatarPrefsTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `avatar photo persists across instances and clears`() {
        val ui = UiPrefs(ctx)
        ui.setAvatarJpegBase64("abc")
        assertEquals("abc", UiPrefs(ctx).avatarJpegBase64.value)
        ui.setAvatarJpegBase64("   ")
        assertNull(UiPrefs(ctx).avatarJpegBase64.value)
    }

    @Test
    fun `snapshot replace swaps and clears the avatar photo`() {
        val ui = UiPrefs(ctx)
        ui.setAvatarJpegBase64("old")
        assertEquals("old", UiPrefs(ctx).avatarJpegBase64.value)

        ui.replaceAll(UiPrefsSnapshot(avatarJpegBase64 = "new"))
        assertEquals("new", UiPrefs(ctx).avatarJpegBase64.value)

        // A snapshot without an avatar (reset / restore from a no-avatar backup)
        // removes any existing photo on this device.
        ui.replaceAll(UiPrefsSnapshot())
        assertNull(UiPrefs(ctx).avatarJpegBase64.value)
    }
}
