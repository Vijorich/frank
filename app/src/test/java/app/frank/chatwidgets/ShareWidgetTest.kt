package app.frank.chatwidgets

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The share card: a real exported file, and the hint when it is gone. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ShareWidgetTest : BundledWidgetHarness() {

    @Test
    fun `share widget renders the file card and share button`() {
        val dir = RuntimeEnvironment.getApplication().cacheDir
        val file = java.io.File(dir, "exports/frank-export.zip")
            .apply { parentFile!!.mkdirs(); writeBytes(byteArrayOf(1)) }
        setWidget(
            BundledWidgetUris.SHARE_WIDGET_URI,
            """{"name":"frank-export.zip","path":"${file.absolutePath.replace("\\", "\\\\")}"}""",
        )
        rule.onNodeWithTag("widget-share").assertExists()
        rule.onNodeWithText("Backup ready").assertExists()
        rule.onNodeWithText("frank-export.zip").assertExists()
        rule.onNodeWithText("Share backup").assertExists()
    }

    @Test
    fun `share button is disabled and the gone hint shows when the exported file is gone`() {
        setWidget(
            BundledWidgetUris.SHARE_WIDGET_URI,
            """{"name":"frank-export.zip","path":"/data/user/0/app.frank/cache/exports/gone.zip"}""",
        )
        rule.onNodeWithText("Backup file no longer available").assertExists()
        rule.onNodeWithTag("widgetShareFileGone").assertExists()
        rule.onNodeWithText("Share backup").assertIsNotEnabled()
    }
}
