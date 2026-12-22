package app.frank.nav

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.XmlResourceParser
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.MainActivity
import app.frank.R
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AppShortcutsTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `the launcher activity declares the shortcuts resource`() {
        val info = context.packageManager.getActivityInfo(
            ComponentName(context, MainActivity::class.java),
            PackageManager.GET_META_DATA,
        )
        assertEquals(R.xml.shortcuts, info.metaData.getInt("android.app.shortcuts"))
    }

    @Test
    fun `the log-weight shortcut deep-links into MainActivity`() {
        val parser = context.resources.getXml(R.xml.shortcuts)
        var shortcutLabel: String? = null
        var intent: Intent? = null
        var event = parser.next()
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name == "shortcut") {
                shortcutLabel = androidAttr(parser, "shortcutShortLabel")
            }
            if (event == XmlPullParser.START_TAG && parser.name == "intent") {
                intent = readIntent(parser)
            }
            event = parser.next()
        }
        assertEquals(context.getString(R.string.weight_add), shortcutLabel)
        val logged = requireNotNull(intent)
        assertEquals(Intent.ACTION_VIEW, logged.action)
        assertEquals("app.frank", logged.component?.packageName)
        assertEquals(MainActivity::class.java.name, logged.component?.className)
        assertEquals("frank://app/weight", logged.data.toString())
        assertEquals(AppDeepLinks.Target.Weight, AppDeepLinks.resolve(logged.data?.path))
    }

    private fun androidAttr(parser: XmlResourceParser, name: String): String? {
        val raw = parser.getAttributeValue("http://schemas.android.com/apk/res/android", name)
            ?: return null
        return if (raw.startsWith("@")) context.getString(raw.substring(1).toInt()) else raw
    }

    private fun readIntent(parser: XmlResourceParser): Intent {
        val targetPackage = androidAttr(parser, "targetPackage")
        val targetClass = androidAttr(parser, "targetClass")
        return Intent().apply {
            action = androidAttr(parser, "action")
            data = androidAttr(parser, "data")?.toUri()
            // shortcuts.xml deliberately omits targetPackage: the launcher defaults it
            // to the hosting app's package, which keeps the resource correct under any
            // applicationIdSuffix. Mirror that default here.
            if (targetClass != null) component =
                ComponentName(targetPackage ?: context.packageName, targetClass)
        }
    }
}
