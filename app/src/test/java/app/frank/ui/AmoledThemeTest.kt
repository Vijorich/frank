package app.frank.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.settings.ThemeMode
import app.frank.settings.ThemePalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AmoledThemeTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `amoled dark theme exposes the pure black base and tonal raised containers`() {
        var surface: Color? = null
        var containerLow: Color? = null
        var primary: Color? = null
        rule.setContent {
            FrankTheme(
                mode = ThemeMode.DARK,
                useDynamicColor = false,
                palette = ThemePalette.OCEAN,
                amoledDark = true,
            ) {
                surface = MaterialTheme.colorScheme.surface
                containerLow = MaterialTheme.colorScheme.surfaceContainerLow
                primary = MaterialTheme.colorScheme.primary
                Box(Modifier)
            }
        }
        rule.waitForIdle()

        assertEquals(Color.Black, surface)
        assertNotEquals(Color.Black, containerLow)
        val expected = paletteColorScheme(ThemePalette.OCEAN, dark = true, amoled = true)
        assertEquals(expected.primary, primary)
    }

    @Test
    fun `amoled preference does not alter light mode`() {
        var surface: Color? = null
        rule.setContent {
            FrankTheme(
                mode = ThemeMode.LIGHT,
                useDynamicColor = false,
                palette = ThemePalette.FOREST,
                amoledDark = true,
            ) {
                surface = MaterialTheme.colorScheme.surface
                Box(Modifier)
            }
        }
        rule.waitForIdle()

        assertEquals(
            paletteColorScheme(ThemePalette.FOREST, dark = false).surface,
            surface,
        )
        assertNotEquals(Color.Black, surface)
    }
}
