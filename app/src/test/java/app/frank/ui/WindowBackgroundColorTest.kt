package app.frank.ui

import android.content.Context
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import app.frank.R
import app.frank.settings.ThemePalette
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * `window_background` is the window colour before Compose draws its first frame, so it
 * must equal the brand schemes' own `background`. The XML cannot reference [Theme.kt]'s
 * palette constants, so this test is the link: if the default palette ever moves,
 * a stale XML value fails here instead of flashing the wrong colour at cold start.
 */
@RunWith(RobolectricTestRunner::class)
class WindowBackgroundColorTest {

    @Test
    fun `day window background equals the brand light scheme background`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals(
            paletteColorScheme(ThemePalette.FOREST, dark = false).background.toArgb(),
            ContextCompat.getColor(context, R.color.window_background),
        )
    }

    @Test
    @Config(qualifiers = "night")
    fun `night window background equals the brand dark scheme background`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals(
            paletteColorScheme(ThemePalette.FOREST, dark = true).background.toArgb(),
            ContextCompat.getColor(context, R.color.window_background),
        )
    }
}
