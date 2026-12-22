package app.frank.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import app.frank.settings.ThemePalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * The four fixed palettes must be complete, distinct, contrast-safe schemes.
 * Every surface/neutral role comes from that palette's own ramp: no palette may
 * fall back to Forest's lime ramp or to the baseline M3 violet scheme.
 */
class PaletteSchemeTest {

    private val palettes = ThemePalette.entries

    @Test
    fun `each palette has distinct light and dark schemes`() {
        val lights = palettes.associateWith { paletteColorScheme(it, dark = false) }
        val darks = palettes.associateWith { paletteColorScheme(it, dark = true) }
        for (palette in palettes) {
            val light = lights.getValue(palette)
            val dark = darks.getValue(palette)
            assertNotEquals("$palette light/dark surface", light.surface, dark.surface)
            assertNotEquals("$palette light/dark primary", light.primary, dark.primary)
            assertTrue(
                "$palette light surface must be lighter than dark surface",
                luminance(light.surface) > luminance(dark.surface),
            )
        }
        fun signature(scheme: ColorScheme) =
            listOf(scheme.surface, scheme.primary, scheme.secondary, scheme.tertiary)
        assertEquals(
            "light palettes must be pairwise distinct",
            palettes.size,
            palettes.map { signature(lights.getValue(it)) }.toSet().size,
        )
        assertEquals(
            "dark palettes must be pairwise distinct",
            palettes.size,
            palettes.map { signature(darks.getValue(it)) }.toSet().size,
        )
    }

    @Test
    fun `forest matches the brand exact values`() {
        val light = paletteColorScheme(ThemePalette.FOREST, dark = false)
        val dark = paletteColorScheme(ThemePalette.FOREST, dark = true)
        assertEquals(Color(0xFF410E0B), light.onErrorContainer)
        assertEquals(Color(0xFFB3261E), light.error)
        assertEquals(Color(0xFFFFFFFF), light.onError)
        assertEquals(Color(0xFFF9DEDC), light.errorContainer)
        assertEquals(Color(0xFFF2B8B5), dark.error)
        assertEquals(Color(0xFF601410), dark.onError)
        assertEquals(Color(0xFF8C1D18), dark.errorContainer)
        assertEquals(Color(0xFFF9DEDC), dark.onErrorContainer)
        assertEquals(Color(0xFF506600), light.primary)
        assertEquals(Color(0xFFCEF06D), light.primaryContainer)
        assertEquals(Color(0xFF5B6147), light.secondary)
        assertEquals(Color(0xFF775A25), light.tertiary)
        assertEquals(Color(0xFFFBFAEE), light.surface)
        assertEquals(Color(0xFF1B1C15), light.onSurface)
        assertEquals(Color(0xFFE3E3D7), light.surfaceContainerHighest)
        assertEquals(Color(0xFFB3D355), dark.primary)
        assertEquals(Color(0xFF12140D), dark.surface)
        assertEquals(Color(0xFFE3E3D7), dark.onSurface)
        assertEquals(Color(0xFFC6C8B8), dark.onSurfaceVariant)
    }

    @Test
    fun `no palette uses the baseline violet neutrals`() {
        fun neutrals(scheme: ColorScheme) = listOf(
            scheme.surface,
            scheme.onSurface,
            scheme.surfaceVariant,
            scheme.onSurfaceVariant,
            scheme.surfaceContainerLowest,
            scheme.surfaceContainerLow,
            scheme.surfaceContainer,
            scheme.surfaceContainerHigh,
            scheme.surfaceContainerHighest,
            scheme.surfaceBright,
            scheme.surfaceDim,
            scheme.inverseSurface,
            scheme.inverseOnSurface,
            scheme.background,
            scheme.onBackground,
            scheme.outline,
            scheme.outlineVariant,
        )
        // Pure white/black are shared by every tonal ramp; the violet neutrals are
        // the non-extreme baseline values.
        fun forbidden(scheme: ColorScheme) =
            neutrals(scheme).toSet() - setOf(Color.White, Color.Black)

        val forbiddenLight = forbidden(lightColorScheme())
        val forbiddenDark = forbidden(darkColorScheme())
        val forestLightSurface = paletteColorScheme(ThemePalette.FOREST, dark = false).surface
        val forestDarkSurface = paletteColorScheme(ThemePalette.FOREST, dark = true).surface
        for (palette in palettes) {
            val light = paletteColorScheme(palette, dark = false)
            val dark = paletteColorScheme(palette, dark = true)
            for (role in neutrals(light)) {
                assertFalse(
                    "$palette light neutral $role equals a baseline violet neutral",
                    role in forbiddenLight,
                )
            }
            for (role in neutrals(dark)) {
                assertFalse(
                    "$palette dark neutral $role equals a baseline violet neutral",
                    role in forbiddenDark,
                )
            }
            if (palette != ThemePalette.FOREST) {
                assertNotEquals("$palette inherits the Forest light surface", forestLightSurface, light.surface)
                assertNotEquals("$palette inherits the Forest dark surface", forestDarkSurface, dark.surface)
                assertNotEquals("$palette inherits the Forest primary", paletteColorScheme(ThemePalette.FOREST, dark = false).primary, light.primary)
                assertEquals("$palette light surfaceTint follows its primary", light.primary, light.surfaceTint)
                assertEquals("$palette dark surfaceTint follows its primary", dark.primary, dark.surfaceTint)
                assertEquals("$palette light inversePrimary is its dark primary", dark.primary, light.inversePrimary)
                assertEquals("$palette dark inversePrimary is its light primary", light.primary, dark.inversePrimary)
            }
        }
    }

    @Test
    fun `all palettes pass text and boundary contrast`() {
        for (palette in palettes) {
            for (dark in listOf(false, true)) {
                val s = paletteColorScheme(palette, dark)
                val mode = if (dark) "dark" else "light"
                fun text(name: String, fg: Color, bg: Color) =
                    assertContrast("$palette $mode $name", fg, bg, 4.5)
                fun boundary(name: String, fg: Color, bg: Color) =
                    assertContrast("$palette $mode $name", fg, bg, 3.0)

                text("onSurface/surface", s.onSurface, s.surface)
                text("onSurfaceVariant/surface", s.onSurfaceVariant, s.surface)
                text("onSurfaceVariant/surfaceVariant", s.onSurfaceVariant, s.surfaceVariant)
                text("onPrimary/primary", s.onPrimary, s.primary)
                text("onSecondary/secondary", s.onSecondary, s.secondary)
                text("onTertiary/tertiary", s.onTertiary, s.tertiary)
                text("onError/error", s.onError, s.error)
                text("onPrimaryContainer/primaryContainer", s.onPrimaryContainer, s.primaryContainer)
                text("onSecondaryContainer/secondaryContainer", s.onSecondaryContainer, s.secondaryContainer)
                text("onTertiaryContainer/tertiaryContainer", s.onTertiaryContainer, s.tertiaryContainer)
                text("inverseOnSurface/inverseSurface", s.inverseOnSurface, s.inverseSurface)

                boundary("primary/surface", s.primary, s.surface)
                boundary("secondary/surface", s.secondary, s.surface)
                boundary("tertiary/surface", s.tertiary, s.surface)
                boundary("outline/surface", s.outline, s.surface)
            }
        }
    }

    @Test
    fun `amoled dark uses a pure black base while raised containers stay tonal`() {
        for (palette in palettes) {
            val normal = paletteColorScheme(palette, dark = true)
            val amoled = paletteColorScheme(palette, dark = true, amoled = true)
            assertEquals("$palette amoled surface", Color.Black, amoled.surface)
            assertEquals("$palette amoled background", Color.Black, amoled.background)
            assertEquals("$palette amoled surfaceDim", Color.Black, amoled.surfaceDim)
            assertEquals("$palette amoled scrim", Color.Black, amoled.scrim)
            // Only the root/base roles move: accents, text, outlines and every
            // surfaceContainer role (including Lowest) stay the palette's own so
            // elevation and sunken surfaces remain tonal.
            assertEquals(
                "$palette amoled changes only base surface roles",
                roleMap(normal) + mapOf(
                    "background" to Color.Black,
                    "surface" to Color.Black,
                    "surfaceDim" to Color.Black,
                ),
                roleMap(amoled),
            )
            assertNotEquals(
                "$palette raised rows must stay visible",
                Color.Black,
                amoled.surfaceContainerLow,
            )
            assertNotEquals(
                "$palette lowest container stays a tonal container",
                Color.Black,
                amoled.surfaceContainerLowest,
            )
            assertTrue(
                "$palette raised containers must remain lighter than black",
                luminance(amoled.surfaceContainerLow) > luminance(amoled.surface) &&
                    luminance(amoled.surfaceContainerLow) < luminance(amoled.surfaceContainerHighest) &&
                    luminance(amoled.surfaceContainerHighest) < luminance(amoled.surfaceBright),
            )
            assertContrast("$palette amoled onSurface/black", amoled.onSurface, amoled.surface, 4.5)
            assertContrast(
                "$palette amoled onSurfaceVariant/black",
                amoled.onSurfaceVariant,
                amoled.surface,
                4.5,
            )
            assertContrast("$palette amoled outline/black", amoled.outline, amoled.surface, 3.0)

            // AMOLED is dark-only: the light scheme ignores the flag entirely.
            assertEquals(
                "$palette light ignores amoled",
                roleMap(paletteColorScheme(palette, dark = false)),
                roleMap(paletteColorScheme(palette, dark = false, amoled = true)),
            )
        }
    }

    @Test
    fun `dynamic colors win over palette and AMOLED base layers over dynamic scheme`() {
        val paletteScheme = paletteColorScheme(ThemePalette.OCEAN, dark = false)
        val dynamicScheme = darkColorScheme(
            primary = Color(0xFF112233),
            surface = Color(0xFF202020),
            background = Color(0xFF202020),
            surfaceContainerLow = Color(0xFF2B2B2B),
        )
        // Fixed palette is ignored when dynamic colors are active.
        assertSame(
            dynamicScheme,
            chooseThemeScheme(paletteScheme, sdkInt = 34, useDynamicColor = true) {
                dynamicScheme
            },
        )
        // AMOLED slots in after dynamic selection: black base, wallpaper accents/containers.
        val overDynamic = resolveThemeScheme(
            paletteScheme = paletteScheme,
            sdkInt = 34,
            useDynamicColor = true,
            dynamicScheme = { dynamicScheme },
            dark = true,
            amoledDark = true,
        )
        assertEquals(Color.Black, overDynamic.surface)
        assertEquals(Color.Black, overDynamic.background)
        assertEquals(dynamicScheme.primary, overDynamic.primary)
        assertEquals(dynamicScheme.surfaceContainerLow, overDynamic.surfaceContainerLow)
        assertSame(
            dynamicScheme,
            resolveThemeScheme(
                paletteScheme = paletteScheme,
                sdkInt = 34,
                useDynamicColor = true,
                dynamicScheme = { dynamicScheme },
                dark = true,
                amoledDark = false,
            ),
        )
        // Light dynamic color is never overridden by AMOLED.
        val lightDynamic = lightColorScheme(primary = Color(0xFF445566))
        assertSame(
            lightDynamic,
            resolveThemeScheme(
                paletteScheme = paletteScheme,
                sdkInt = 34,
                useDynamicColor = true,
                dynamicScheme = { lightDynamic },
                dark = false,
                amoledDark = true,
            ),
        )
    }

    @Test
    fun `dynamic color ignores palette and unsupported sdk keeps palette`() {
        val paletteScheme = paletteColorScheme(ThemePalette.OCEAN, dark = false)
        val dynamicScheme = lightColorScheme(primary = Color(0xFF123456))
        assertSame(
            dynamicScheme,
            chooseThemeScheme(paletteScheme, sdkInt = 34, useDynamicColor = true) { dynamicScheme },
        )
        assertSame(
            dynamicScheme,
            chooseThemeScheme(paletteScheme, sdkInt = 31, useDynamicColor = true) { dynamicScheme },
        )
        assertSame(
            paletteScheme,
            chooseThemeScheme(paletteScheme, sdkInt = 30, useDynamicColor = true) { dynamicScheme },
        )
        assertSame(
            paletteScheme,
            chooseThemeScheme(paletteScheme, sdkInt = 34, useDynamicColor = false) { dynamicScheme },
        )
    }

    private fun roleMap(s: ColorScheme): Map<String, Color> = mapOf(
        "primary" to s.primary,
        "onPrimary" to s.onPrimary,
        "primaryContainer" to s.primaryContainer,
        "onPrimaryContainer" to s.onPrimaryContainer,
        "inversePrimary" to s.inversePrimary,
        "secondary" to s.secondary,
        "onSecondary" to s.onSecondary,
        "secondaryContainer" to s.secondaryContainer,
        "onSecondaryContainer" to s.onSecondaryContainer,
        "tertiary" to s.tertiary,
        "onTertiary" to s.onTertiary,
        "tertiaryContainer" to s.tertiaryContainer,
        "onTertiaryContainer" to s.onTertiaryContainer,
        "background" to s.background,
        "onBackground" to s.onBackground,
        "surface" to s.surface,
        "onSurface" to s.onSurface,
        "surfaceVariant" to s.surfaceVariant,
        "onSurfaceVariant" to s.onSurfaceVariant,
        "surfaceTint" to s.surfaceTint,
        "inverseSurface" to s.inverseSurface,
        "inverseOnSurface" to s.inverseOnSurface,
        "error" to s.error,
        "onError" to s.onError,
        "errorContainer" to s.errorContainer,
        "onErrorContainer" to s.onErrorContainer,
        "outline" to s.outline,
        "outlineVariant" to s.outlineVariant,
        "scrim" to s.scrim,
        "surfaceBright" to s.surfaceBright,
        "surfaceContainer" to s.surfaceContainer,
        "surfaceContainerHigh" to s.surfaceContainerHigh,
        "surfaceContainerHighest" to s.surfaceContainerHighest,
        "surfaceContainerLow" to s.surfaceContainerLow,
        "surfaceContainerLowest" to s.surfaceContainerLowest,
        "surfaceDim" to s.surfaceDim,
        "primaryFixed" to s.primaryFixed,
        "primaryFixedDim" to s.primaryFixedDim,
        "onPrimaryFixed" to s.onPrimaryFixed,
        "onPrimaryFixedVariant" to s.onPrimaryFixedVariant,
        "secondaryFixed" to s.secondaryFixed,
        "secondaryFixedDim" to s.secondaryFixedDim,
        "onSecondaryFixed" to s.onSecondaryFixed,
        "onSecondaryFixedVariant" to s.onSecondaryFixedVariant,
        "tertiaryFixed" to s.tertiaryFixed,
        "tertiaryFixedDim" to s.tertiaryFixedDim,
        "onTertiaryFixed" to s.onTertiaryFixed,
        "onTertiaryFixedVariant" to s.onTertiaryFixedVariant,
    )

    private fun assertContrast(label: String, fg: Color, bg: Color, min: Double) {
        val ratio = contrastRatio(fg, bg)
        assertTrue(
            "$label contrast ${"%.2f".format(ratio)} < $min",
            ratio >= min,
        )
    }

    private fun channel(c: Float): Double {
        val v = c.toDouble()
        return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
    }

    private fun luminance(color: Color): Double =
        0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)

    private fun contrastRatio(a: Color, b: Color): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }
}
