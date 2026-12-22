package app.frank.ui

import androidx.compose.ui.graphics.Color
import app.frank.settings.ThemePalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Forest palette schemes must carry the seed's own neutral ramp. The palette
 * override accents only — a surface role must never fall back
 * to `lightColorScheme()`/`darkColorScheme()`'s baseline *violet* neutrals (#FEF7FF /
 * #F3EDF7 / #141218) on API < 31 or wherever dynamic colour is switched off.
 */
class BrandSchemeTest {

    @Test
    fun `light scheme uses the seed-derived neutral ramp`() {
        val scheme = paletteColorScheme(ThemePalette.FOREST, dark = false)
        assertEquals(Color(0xFFFBFAEE), scheme.surface)
        assertEquals(Color(0xFFF5F4E8), scheme.surfaceContainerLow)
        assertEquals(Color(0xFFEFEEE2), scheme.surfaceContainer)
        assertEquals(Color(0xFFE9E9DD), scheme.surfaceContainerHigh)
        assertEquals(Color(0xFFE3E3D7), scheme.surfaceContainerHighest)
        assertEquals(Color(0xFFE3E4D3), scheme.surfaceVariant)
        assertEquals(Color(0xFF46483C), scheme.onSurfaceVariant)
        assertEquals(Color(0xFF1B1C15), scheme.onSurface)
        assertEquals(Color(0xFF76786B), scheme.outline)
        assertEquals(Color(0xFF506600), scheme.surfaceTint)
    }

    @Test
    fun `dark scheme uses the seed-derived neutral ramp`() {
        val scheme = paletteColorScheme(ThemePalette.FOREST, dark = true)
        assertEquals(Color(0xFF12140D), scheme.surface)
        assertEquals(Color(0xFF1F2019), scheme.surfaceContainer)
        assertEquals(Color(0xFF292B23), scheme.surfaceContainerHigh)
        assertEquals(Color(0xFF34352D), scheme.surfaceContainerHighest)
        assertEquals(Color(0xFFC6C8B8), scheme.onSurfaceVariant)
        assertEquals(Color(0xFFE3E3D7), scheme.onSurface)
        assertEquals(Color(0xFF909284), scheme.outline)
    }

    @Test
    fun `neutral ramp is lime-tinted, not the M3 baseline violet`() {
        val light = paletteColorScheme(ThemePalette.FOREST, dark = false)
        val dark = paletteColorScheme(ThemePalette.FOREST, dark = true)
        // Lime-tinted neutrals carry more red than blue; the baseline violet ramp is
        // the other way round (surface #FEF7FF has red 254 < blue 255).
        assertTrue(
            "light surface must not be the violet baseline",
            light.surface.red > light.surface.blue
        )
        assertTrue(
            "dark surface must not be the violet baseline",
            dark.surface.red > dark.surface.blue
        )
        assertNotEquals(Color(0xFFFEF7FF), light.surface)
        assertNotEquals(Color(0xFF141218), dark.surface)
    }

    @Test
    fun `accents keep the brand values`() {
        val light = paletteColorScheme(ThemePalette.FOREST, dark = false)
        assertEquals(Color(0xFF506600), light.primary)
        assertEquals(Color(0xFFCEF06D), light.primaryContainer)
        assertEquals(Color(0xFF5B6147), light.secondary)
        assertEquals(Color(0xFF775A25), light.tertiary)
        // Dark primary is the palette's tone 80, and primaryFixed stays tone 90 in BOTH
        // schemes (M3 fixed roles are lightness-locked across dark/light).
        assertEquals(Color(0xFFB3D355), paletteColorScheme(ThemePalette.FOREST, dark = true).primary)
        assertEquals(Color(0xFFB3D355), light.inversePrimary)
        assertEquals(Color(0xFF506600), paletteColorScheme(ThemePalette.FOREST, dark = true).inversePrimary)
        assertEquals(Color(0xFFCEF06D), paletteColorScheme(ThemePalette.FOREST, dark = true).primaryFixed)
        assertEquals(Color(0xFFCEF06D), light.primaryFixed)
    }
}
