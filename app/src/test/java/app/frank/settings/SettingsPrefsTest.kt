package app.frank.settings

import android.content.Context
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.test.core.app.ApplicationProvider
import app.frank.SettingsDataStore
import app.frank.settings.UiPrefs
import app.frank.ui.appFontFamily
import app.frank.ui.rubikVariation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsPrefsTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    private fun dataStore() = SettingsDataStore.of(ctx, UiPrefs.FILE_NAME)

    @Test
    fun `system font toggle defaults off`() {
        resetFontPrefs()
        assertFalse(UiPrefs(ctx).useSystemFont.value)
    }

    @Test
    fun `system font toggle persists across instances`() {
        resetFontPrefs()
        val ui = UiPrefs(ctx)
        ui.setUseSystemFont(true)
        assertTrue(UiPrefs(ctx).useSystemFont.value)
        UiPrefs(ctx).setUseSystemFont(false)
        assertFalse(UiPrefs(ctx).useSystemFont.value)
    }

    @Test
    fun `rubik family is a bundled non-default family`() {
        assertTrue(appFontFamily(false) != FontFamily.Default)
    }

    @Test
    fun `rubik variation settings pin each weight`() {
        assertEquals(FontVariation.Settings(FontVariation.weight(400)), rubikVariation(400))
        assertEquals(FontVariation.Settings(FontVariation.weight(500)), rubikVariation(500))
        assertEquals(FontVariation.Settings(FontVariation.weight(600)), rubikVariation(600))
        assertEquals(FontVariation.Settings(FontVariation.weight(700)), rubikVariation(700))
    }

    @Test
    fun `system font toggle resolves to default family`() {
        assertEquals(FontFamily.Default, appFontFamily(true))
    }

    private fun resetFontPrefs() = runBlocking {
        dataStore().editNow {
            it.remove(UiPrefs.useSystemFontKey)
        }
    }
}
