package app.frank.chatwidgets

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
 * The Share button must fire the same ACTION_SEND + FileProvider shape BackupScreen uses.
 *
 * Runs on Windows too: upstream FileProvider root matching (rootPath + '/') can never
 * match '\' canonical paths, so the shadow `ShadowFileProviderSimplePathStrategy`
 * (robolectric.properties) makes the comparison separator-tolerant.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ShareWidgetIntentTest {

    @Test
    fun `share intent carries an exported file and refuses anything outside the cache paths`() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val file = File(
            ctx.cacheDir,
            "exports/frank-export.zip"
        ).apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(1)) }

        val intent = shareBackupIntent(ctx, file)

        assertEquals(Intent.ACTION_SEND, intent.action)
        assertEquals("application/zip", intent.type)
        val expected = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", file)
        assertEquals(
            expected,
            intent.extras!!.getParcelable(Intent.EXTRA_STREAM, android.net.Uri::class.java)
        )
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)

        val outside = File(
            ctx.filesDir,
            "secret.zip"
        ).apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(1)) }
        try {
            shareBackupIntent(ctx, outside)
            org.junit.Assert.fail("FileProvider must refuse non-exposed paths")
        } catch (e: IllegalArgumentException) {
            // expected: filesDir is not FileProvider-exposed
        }
    }
}
