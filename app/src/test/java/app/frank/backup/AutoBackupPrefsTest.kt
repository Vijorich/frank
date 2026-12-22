package app.frank.backup

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AutoBackupPrefsTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `a failure survives reload and a success clears it`() {
        val prefs = BackupPrefs(context)
        prefs.clearFailure()
        val failedAt = Instant.parse("2026-11-12T08:00:00Z").toString()
        prefs.setLastFailure(AutoBackupFailure.WRITE_FAILED, failedAt)

        val reloaded = BackupPrefs(context)
        assertEquals(AutoBackupFailure.WRITE_FAILED, reloaded.settings.value.lastFailure)
        assertEquals(failedAt, reloaded.settings.value.lastFailureIso)

        reloaded.setLastSuccess("2026-11-12T09:00:00Z")
        val success = BackupPrefs(context)
        assertNull(success.settings.value.lastFailure)
        assertEquals("", success.settings.value.lastFailureIso)
        assertEquals("2026-11-12T09:00:00Z", success.settings.value.lastSuccessIso)
    }
}
