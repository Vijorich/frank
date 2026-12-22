package app.frank.ui

import android.content.Context
import app.frank.settings.KeepScreenOnMode
import app.frank.settings.UiPrefs
import androidx.test.core.app.ApplicationProvider
import app.frank.SettingsDataStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KeepScreenOnPrefTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private fun reset() {
        UiPrefs(ctx).setKeepScreenOn(KeepScreenOnMode.WHILE_RUN)
    }

    @Test
    fun `defaults to WHILE_RUN`() {
        reset()
        assertEquals(KeepScreenOnMode.WHILE_RUN, UiPrefs(ctx).keepScreenOn.value)
    }

    @Test
    fun `setKeepScreenOn persists across instances`() {
        reset()
        UiPrefs(ctx).setKeepScreenOn(KeepScreenOnMode.ALWAYS)
        assertEquals(KeepScreenOnMode.ALWAYS, UiPrefs(ctx).keepScreenOn.value)
    }

    @Test
    fun `garbage stored value falls back to WHILE_RUN`() {
        runBlocking {
            SettingsDataStore.of(ctx, UiPrefs.FILE_NAME)
                .editNow { it[UiPrefs.keepScreenOnKey] = "neon" }
        }
        assertEquals(KeepScreenOnMode.WHILE_RUN, UiPrefs(ctx).keepScreenOn.value)
    }

    @Test
    fun `isActive maps modes over visibility and running`() {
        assertEquals(false, KeepScreenOnMode.OFF.isActive(chatVisible = true, turnRunning = true))
        assertEquals(
            false,
            KeepScreenOnMode.WHILE_RUN.isActive(chatVisible = true, turnRunning = false)
        )
        assertEquals(
            true,
            KeepScreenOnMode.WHILE_RUN.isActive(chatVisible = false, turnRunning = true)
        )
        assertEquals(
            false,
            KeepScreenOnMode.ON_CHAT.isActive(chatVisible = false, turnRunning = true)
        )
        assertEquals(
            true,
            KeepScreenOnMode.ON_CHAT.isActive(chatVisible = true, turnRunning = false)
        )
        assertEquals(
            true,
            KeepScreenOnMode.ALWAYS.isActive(chatVisible = false, turnRunning = false)
        )
    }
}
