package app.frank.settings

import android.content.Intent
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * The About row's share action must fire the same ACTION_SEND + FileProvider shape as
 * the backup and PDF shares, and the crash directory must be FileProvider-exposed.
 *
 * Runs on Windows too: the shadow `ShadowFileProviderSimplePathStrategy`
 * (robolectric.properties) makes root matching separator-tolerant.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CrashLogShareIntentTest {

    @Test
    fun `share intent carries the newest crash record`() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val file = File(
            ctx.filesDir,
            "crash-logs/crash-123.txt",
        ).apply { parentFile!!.mkdirs(); writeText("time: 2026-01-01T00:00:00Z") }

        val intent = crashLogShareIntent(ctx, file)

        assertEquals(Intent.ACTION_SEND, intent.action)
        assertEquals("text/plain", intent.type)
        val expected = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", file)
        assertEquals(
            expected,
            intent.extras!!.getParcelable(Intent.EXTRA_STREAM, android.net.Uri::class.java),
        )
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    }
}
