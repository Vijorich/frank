package app.frank.ui

import android.graphics.Color as AndroidColor
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.settings.ThemeMode
import app.frank.settings.ThemePalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PaletteOptionsTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `dark preview uses the dark scheme while the system theme is light`() {
        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                PaletteOptions(
                    selected = ThemePalette.FOREST,
                    dark = true,
                    enabled = true,
                    onSelect = {},
                )
            }
        }
        rule.waitForIdle()

        val image = rule.onNodeWithTag("paletteSwatch-forest", useUnmergedTree = true)
            .captureToImage()
            .asAndroidBitmap()
        val density = rule.density.density
        val x = (2f * density).toInt().coerceIn(0, image.width - 1)
        val y = image.height / 2
        val pixel = image.getPixel(x, y)
        val expected = paletteColorScheme(ThemePalette.FOREST, dark = true).surface.toArgb()
        assertTrue("red channel", abs(AndroidColor.red(expected) - AndroidColor.red(pixel)) <= 2)
        assertTrue("green channel", abs(AndroidColor.green(expected) - AndroidColor.green(pixel)) <= 2)
        assertTrue("blue channel", abs(AndroidColor.blue(expected) - AndroidColor.blue(pixel)) <= 2)

        val lightSurface = paletteColorScheme(ThemePalette.FOREST, dark = false).surface.toArgb()
        assertTrue(
            "pinned dark preview must not show the light surface",
            abs(AndroidColor.red(pixel) - AndroidColor.red(lightSurface)) > 10 ||
                abs(AndroidColor.green(pixel) - AndroidColor.green(lightSurface)) > 10 ||
                abs(AndroidColor.blue(pixel) - AndroidColor.blue(lightSurface)) > 10,
        )
    }

    @Test
    fun `amoled dark preview paints the pure black base`() {
        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                PaletteOptions(
                    selected = ThemePalette.FOREST,
                    dark = true,
                    enabled = true,
                    onSelect = {},
                    amoled = true,
                )
            }
        }
        rule.waitForIdle()

        val image = rule.onNodeWithTag("paletteSwatch-forest", useUnmergedTree = true)
            .captureToImage()
            .asAndroidBitmap()
        val density = rule.density.density
        val x = (2f * density).toInt().coerceIn(0, image.width - 1)
        val y = image.height / 2
        val pixel = image.getPixel(x, y)
        assertEquals(AndroidColor.BLACK, pixel)
    }

    @Test
    fun `rows expose radio semantics and report the selected palette`() {
        var picked: ThemePalette? = null
        rule.setContent {
            FrankTheme(useDynamicColor = false) {
                PaletteOptions(
                    selected = ThemePalette.OCEAN,
                    dark = false,
                    enabled = true,
                    onSelect = { picked = it },
                )
            }
        }
        rule.waitForIdle()

        val ocean = rule.onNodeWithTag("paletteOption-ocean")
        ocean.assertIsSelected()
        ocean.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
        rule.onNodeWithTag("paletteOption-forest").assertIsNotSelected()

        rule.onNodeWithTag("paletteOption-berry").performClick()
        assertEquals(ThemePalette.BERRY, picked)
    }

    @Test
    fun `palette options expose one selectable group and keep the row seam`() {
        rule.setContent {
            FrankTheme(useDynamicColor = false) {
                PaletteOptions(
                    selected = ThemePalette.FOREST,
                    dark = false,
                    enabled = true,
                    onSelect = {},
                    modifier = Modifier.testTag("palette-options"),
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag("palette-options")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))
        val forest = rule.onNodeWithTag("paletteOption-forest").fetchSemanticsNode().boundsInRoot
        val ocean = rule.onNodeWithTag("paletteOption-ocean").fetchSemanticsNode().boundsInRoot
        val gap = with(rule.density) { Dimens.stackedListGap.toPx() }
        assertTrue(
            "row gap=${ocean.top - forest.bottom} expected=$gap",
            kotlin.math.abs((ocean.top - forest.bottom) - gap) < 2f,
        )
    }

    @Test
    fun `disabled palette rows ignore clicks`() {
        var picked: ThemePalette? = null
        rule.setContent {
            FrankTheme(useDynamicColor = false) {
                PaletteOptions(
                    selected = ThemePalette.FOREST,
                    dark = false,
                    enabled = false,
                    onSelect = { picked = it },
                )
            }
        }
        rule.waitForIdle()

        val ocean = rule.onNodeWithTag("paletteOption-ocean")
        ocean.assertIsNotEnabled()
        ocean.performClick()
        rule.waitForIdle()
        assertNull(picked)
    }
}
