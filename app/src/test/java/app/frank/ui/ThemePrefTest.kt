package app.frank.ui

import android.content.Context
import app.frank.settings.ThemeMode
import app.frank.settings.ThemePalette
import app.frank.settings.UiPrefs
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import app.frank.SettingsDataStore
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
class ThemePrefTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private fun reset() {
        UiPrefs(ctx).setTheme(ThemeMode.SYSTEM)
        UiPrefs(ctx).setPalette(ThemePalette.FOREST)
        UiPrefs(ctx).setAmoledDark(false)
    }

    @Test
    fun `theme defaults to SYSTEM`() {
        runBlocking {
            SettingsDataStore.of(ctx, UiPrefs.FILE_NAME).editNow { it.remove(UiPrefs.themeKey) }
        }
        assertEquals(ThemeMode.SYSTEM, UiPrefs(ctx).theme.value)
    }

    @Test
    fun `setTheme persists across instances`() {
        reset()
        UiPrefs(ctx).setTheme(ThemeMode.DARK)
        assertEquals(ThemeMode.DARK, UiPrefs(ctx).theme.value)
    }

    @Test
    fun `setTheme updates flow live`() {
        reset()
        val prefs = UiPrefs(ctx)
        prefs.setTheme(ThemeMode.LIGHT)
        assertEquals(ThemeMode.LIGHT, prefs.theme.value)
        prefs.setTheme(ThemeMode.SYSTEM)
        assertEquals(ThemeMode.SYSTEM, prefs.theme.value)
    }

    @Test
    fun `garbage stored value falls back to SYSTEM`() {
        runBlocking {
            SettingsDataStore.of(ctx, UiPrefs.FILE_NAME).editNow { it[UiPrefs.themeKey] = "neon" }
        }
        assertEquals(ThemeMode.SYSTEM, UiPrefs(ctx).theme.value)
    }

    @Test
    fun `palette defaults to FOREST`() {
        runBlocking {
            SettingsDataStore.of(ctx, UiPrefs.FILE_NAME).editNow { it.remove(UiPrefs.paletteKey) }
        }
        assertEquals(ThemePalette.FOREST, UiPrefs(ctx).palette.value)
    }

    @Test
    fun `setPalette persists across instances and updates flow live`() {
        reset()
        val prefs = UiPrefs(ctx)
        prefs.setPalette(ThemePalette.BERRY)
        assertEquals(ThemePalette.BERRY, prefs.palette.value)
        assertEquals(ThemePalette.BERRY, UiPrefs(ctx).palette.value)
        prefs.setPalette(ThemePalette.OCEAN)
        assertEquals(ThemePalette.OCEAN, prefs.palette.value)
        reset()
    }

    @Test
    fun `garbage stored palette falls back to FOREST`() {
        runBlocking {
            SettingsDataStore.of(ctx, UiPrefs.FILE_NAME).editNow {
                it[UiPrefs.paletteKey] = "neon"
            }
        }
        assertEquals(ThemePalette.FOREST, UiPrefs(ctx).palette.value)
    }

    @Test
    fun `resolveTheme maps modes over system dark`() {
        assertTrue(resolveTheme(ThemeMode.SYSTEM, systemDark = true))
        assertFalse(resolveTheme(ThemeMode.SYSTEM, systemDark = false))
        assertTrue(resolveTheme(ThemeMode.DARK, systemDark = false))
        assertFalse(resolveTheme(ThemeMode.LIGHT, systemDark = true))
    }

    @Test
    fun `useDynamicColor defaults to false so the brand scheme wins`() {
        runBlocking {
            SettingsDataStore.of(ctx, UiPrefs.FILE_NAME).editNow {
                it.remove(UiPrefs.dynamicColorKey)
            }
        }
        assertEquals(false, UiPrefs(ctx).useDynamicColor.value)
    }

    @Test
    fun `setUseDynamicColor persists and updates flow live`() {
        UiPrefs(ctx).setUseDynamicColor(true)
        val prefs = UiPrefs(ctx)
        prefs.setUseDynamicColor(false)
        assertEquals(false, prefs.useDynamicColor.value)
        assertEquals(false, UiPrefs(ctx).useDynamicColor.value)
    }

    @Test
    fun `amoledDark defaults to false and persists across instances`() {
        runBlocking {
            SettingsDataStore.of(ctx, UiPrefs.FILE_NAME).editNow {
                it.remove(UiPrefs.amoledDarkKey)
            }
        }
        assertEquals(false, UiPrefs(ctx).amoledDark.value)
        val prefs = UiPrefs(ctx)
        prefs.setAmoledDark(true)
        assertTrue(prefs.amoledDark.value)
        assertTrue(UiPrefs(ctx).amoledDark.value)
        prefs.setAmoledDark(false)
        assertEquals(false, UiPrefs(ctx).amoledDark.value)
    }

    @Test
    fun `amoledActive applies whenever resolved dark regardless of dynamic color`() {
        assertFalse(isAmoledDarkActive(false, ThemeMode.DARK, false))
        assertTrue(isAmoledDarkActive(true, ThemeMode.DARK, false))
        assertTrue(isAmoledDarkActive(true, ThemeMode.SYSTEM, true))
        assertFalse(isAmoledDarkActive(true, ThemeMode.LIGHT, true))
        assertFalse(isAmoledDarkActive(true, ThemeMode.SYSTEM, false))
    }

    @Test
    fun `shouldUseDynamicColor gates on S and preference`() {
        assertTrue(shouldUseDynamicColor(Build.VERSION_CODES.S, useDynamicColor = true))
        assertTrue(shouldUseDynamicColor(34, useDynamicColor = true))
        assertFalse(shouldUseDynamicColor(34, useDynamicColor = false))
        assertFalse(shouldUseDynamicColor(Build.VERSION_CODES.R, useDynamicColor = true))
        assertFalse(shouldUseDynamicColor(Build.VERSION_CODES.R, useDynamicColor = false))
    }
}
