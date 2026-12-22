package app.frank.ui

import android.content.Context
import app.frank.settings.UiPrefs
import app.frank.settings.UiPrefsSnapshot
import app.frank.settings.ThemeMode
import app.frank.settings.ThemePalette
import app.frank.settings.KeepScreenOnMode
import app.frank.settings.StartDestination
import app.frank.settings.NavLabelMode
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import app.frank.SettingsDataStore
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UiPrefsTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Suppress("SameReturnValue")
    private fun freshTag(): String {
        UiPrefs(ctx).replaceAll(UiPrefsSnapshot())
        return "fresh"
    }

    @Test
    fun `defaults to enabled on cold start`() {
        runBlocking {
            SettingsDataStore.of(ctx, UiPrefs.FILE_NAME).editNow { it.remove(UiPrefs.widgetsKey) }
        }
        assertTrue(UiPrefs(ctx).widgetsEnabled.value)
    }

    @Test
    fun `set persists and emits`() = runTest {
        freshTag()
        val prefs = UiPrefs(ctx)
        assertTrue(prefs.widgetsEnabled.value)

        prefs.setWidgetsEnabled(false)
        assertFalse(UiPrefs(ctx).widgetsEnabled.value)

        prefs.widgetsEnabled.test {
            assertFalse(awaitItem())
            prefs.setWidgetsEnabled(true)
            assertTrue(awaitItem())
        }
    }

    @Test
    fun `ai features switch defaults on and round-trips through snapshot`() {
        freshTag()
        val prefs = UiPrefs(ctx)
        assertTrue(prefs.aiFeaturesEnabled.value)

        prefs.setAiFeaturesEnabled(false)
        val reread = UiPrefs(ctx)
        assertFalse(reread.aiFeaturesEnabled.value)
        val snap = reread.snapshot()
        assertFalse(snap.aiFeaturesEnabled)
        reread.replaceAll(UiPrefsSnapshot())
        assertTrue(reread.aiFeaturesEnabled.value)
        reread.replaceAll(snap)
        assertFalse(reread.aiFeaturesEnabled.value)
    }

    @Test
    fun `get caches one instance per application context`() {
        assertSame(UiPrefs.get(ctx), UiPrefs.get(ctx))
        // Keyed by applicationContext: any context of the same Application hits the cache.
        assertSame(UiPrefs.get(ctx), UiPrefs.get(ContextWrapper(ctx)))
        // The constructor stays fresh (and re-reads), as the tests above rely on.
        assertNotSame(UiPrefs.get(ctx), UiPrefs(ctx))
    }

    @Test
    fun `navigation preferences default and round-trip through snapshot`() {
        freshTag()
        val prefs = UiPrefs(ctx)
        assertEquals(StartDestination.HEALTH, prefs.startDestination.value)
        assertEquals(NavLabelMode.ALL, prefs.navLabels.value)

        prefs.setStartDestination(StartDestination.CHATS)
        prefs.setNavLabels(NavLabelMode.NONE)

        val reread = UiPrefs(ctx)
        assertEquals(StartDestination.CHATS, reread.startDestination.value)
        assertEquals(NavLabelMode.NONE, reread.navLabels.value)

        val snap = reread.snapshot()
        reread.replaceAll(UiPrefsSnapshot())
        assertEquals(StartDestination.HEALTH, reread.startDestination.value)
        assertEquals(NavLabelMode.ALL, reread.navLabels.value)
        reread.replaceAll(snap)
        assertEquals(StartDestination.CHATS, reread.startDestination.value)
        assertEquals(NavLabelMode.NONE, reread.navLabels.value)
    }

    @Test
    fun `palette defaults and round-trips through snapshot`() {
        freshTag()
        val prefs = UiPrefs(ctx)
        assertEquals(ThemePalette.FOREST, prefs.palette.value)

        prefs.setPalette(ThemePalette.AMBER)
        val reread = UiPrefs(ctx)
        assertEquals(ThemePalette.AMBER, reread.palette.value)

        val snap = reread.snapshot()
        assertEquals(ThemePalette.AMBER.name, snap.palette)
        reread.replaceAll(UiPrefsSnapshot())
        assertEquals(ThemePalette.FOREST, reread.palette.value)
        reread.replaceAll(snap)
        assertEquals(ThemePalette.AMBER, reread.palette.value)
    }

    @Test
    fun `unknown palette in snapshot falls back to FOREST and Slate migrates to OCEAN`() {
        freshTag()
        val prefs = UiPrefs(ctx)
        prefs.setPalette(ThemePalette.BERRY)
        prefs.replaceAll(UiPrefsSnapshot(palette = "NEON"))
        assertEquals(ThemePalette.FOREST, prefs.palette.value)
        assertEquals(ThemePalette.FOREST, UiPrefs(ctx).palette.value)

        prefs.replaceAll(UiPrefsSnapshot(palette = "SLATE"))
        assertEquals(ThemePalette.OCEAN, prefs.palette.value)
        assertEquals(ThemePalette.OCEAN, UiPrefs(ctx).palette.value)
    }

    @Test
    fun `legacy stored Slate palette loads as OCEAN`() = runTest {
        UiPrefs(ctx).replaceAll(UiPrefsSnapshot(palette = ThemePalette.FOREST.name))
        SettingsDataStore.of(ctx, UiPrefs.FILE_NAME).editNow {
            it[UiPrefs.paletteKey] = "SLATE"
        }
        assertEquals(ThemePalette.OCEAN, UiPrefs(ctx).palette.value)
        assertEquals(ThemePalette.OCEAN.name, UiPrefs(ctx).snapshot().palette)
    }

    @Test
    fun `amoled preference defaults and round-trips through snapshot`() {
        freshTag()
        val prefs = UiPrefs(ctx)
        assertEquals(false, prefs.amoledDark.value)

        prefs.setAmoledDark(true)
        val reread = UiPrefs(ctx)
        assertTrue(reread.amoledDark.value)
        val snap = reread.snapshot()
        assertTrue(snap.amoledDark)
        reread.replaceAll(UiPrefsSnapshot())
        assertEquals(false, reread.amoledDark.value)
        reread.replaceAll(snap)
        assertTrue(reread.amoledDark.value)
    }

    @Test
    fun `get is fresh for a fresh application`() {
        // Robolectric hands every test a new Application (and thus a fresh cached
        // instance); this wrapper plays a second Application with its own data files.
        val otherApp = object : ContextWrapper(ctx) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = File(ctx.filesDir, "other-app")
        }
        assertNotSame(UiPrefs.get(ctx), UiPrefs.get(otherApp))
        assertSame(UiPrefs.get(otherApp), UiPrefs.get(otherApp))
    }
}
