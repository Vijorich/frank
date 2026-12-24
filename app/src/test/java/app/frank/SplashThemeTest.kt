package app.frank

import android.content.ComponentName
import android.content.Context
import android.view.ContextThemeWrapper
import androidx.core.splashscreen.R as SplashR
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The cold-start splash is split by API level in resources: API 29-30 read
 * `windowSplashScreenAnimatedIcon` from the default `Theme.Frank.Splash` (the
 * compat splash draws it), while API 31+ use `values-v31/themes.xml` with the
 * icon attribute deliberately unset so the platform draws the manifest adaptive
 * launcher icon. Setting that attribute for API 31+ rendered the splash icon
 * blank on API 37, so these assertions guard the branch the suite actually
 * runs on (sdk=34) and the manifest wiring. The API 29-30 default style has no
 * separate Robolectric sandbox here (the suite pins sdk=34).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SplashThemeTest {

    @Test
    fun `main activity starts on the splash theme`() {
        val app = RuntimeEnvironment.getApplication()
        val info = app.packageManager.getActivityInfo(
            ComponentName(app, MainActivity::class.java),
            0,
        )
        assertEquals(R.style.Theme_Frank_Splash, info.theme)
    }

    @Test
    fun `api 31 splash theme leaves the icon to the platform manifest icon`() {
        val context = ContextThemeWrapper(
            RuntimeEnvironment.getApplication(),
            R.style.Theme_Frank_Splash,
        )
        val a = context.obtainStyledAttributes(
            intArrayOf(
                SplashR.attr.windowSplashScreenAnimatedIcon,
                SplashR.attr.windowSplashScreenBackground,
                SplashR.attr.postSplashScreenTheme,
                android.R.attr.windowLightStatusBar,
                android.R.attr.windowLightNavigationBar,
            )
        )
        try {
            // Unset: the platform falls back to the manifest adaptive icon. Setting
            // it explicitly rendered the icon blank on API 37.
            assertFalse(a.hasValue(0))
            assertEquals(0, a.getResourceId(0, 0))
            assertEquals(R.color.ic_launcher_background, a.getResourceId(1, 0))
            assertEquals(R.style.Theme_Frank, a.getResourceId(2, 0))
            assertFalse(a.getBoolean(3, true))
            assertFalse(a.getBoolean(4, true))
        } finally {
            a.recycle()
        }
    }
}
