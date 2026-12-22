package app.frank.onboarding

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.frank.SettingsDataStore
import app.frank.onboarding.OnboardingPrefs.FILE_NAME
import app.frank.onboarding.OnboardingPrefs.keyDone
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OnboardingPrefsTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    private fun reset() {
        runBlocking {
            SettingsDataStore.of(ctx, FILE_NAME).editNow { it.remove(keyDone) }
        }
    }

    @Test
    fun `default is not done`() {
        reset()
        // The StateFlow mirror is seeded once per JVM and other test classes in the
        // same sandbox call setDone, so the fresh-install default is asserted on disk.
        assertFalse(SettingsDataStore.of(ctx, FILE_NAME).readBlocking()[keyDone] ?: false)
    }

    @Test
    fun `setDone persists`() {
        reset()
        OnboardingPrefs.setDone(ctx)
        assertTrue(OnboardingPrefs.isDone.value)
    }
}