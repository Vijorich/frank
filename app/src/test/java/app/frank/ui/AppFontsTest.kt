package app.frank.ui

import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.ui.text.font.FontListFontFamily
import androidx.compose.ui.text.font.FontWeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
class AppFontsTest {

    private val typography = buildTypography(rubikFontFamily)

    @Test
    fun `body styles use regular weight`() {
        assertEquals(FontWeight.W400, typography.bodyLarge.fontWeight)
        assertEquals(FontWeight.W400, typography.bodyMedium.fontWeight)
        assertEquals(FontWeight.W400, typography.bodySmall.fontWeight)
    }

    @Test
    fun `display styles use regular weight per brand typography`() {
        assertEquals(FontWeight.W400, typography.displayLarge.fontWeight)
        assertEquals(FontWeight.W400, typography.displayMedium.fontWeight)
        assertEquals(FontWeight.W400, typography.displaySmall.fontWeight)
    }

    @Test
    fun `headline styles use regular weight per M3 Expressive type scale`() {
        assertEquals(FontWeight.W400, typography.headlineLarge.fontWeight)
        assertEquals(FontWeight.W400, typography.headlineMedium.fontWeight)
        assertEquals(FontWeight.W400, typography.headlineSmall.fontWeight)
    }

    @Test
    fun `title scale follows M3 Expressive tokens`() {
        assertEquals(FontWeight.W400, typography.titleLarge.fontWeight)
        assertEquals(FontWeight.W500, typography.titleMedium.fontWeight)
        assertEquals(FontWeight.W500, typography.titleSmall.fontWeight)
    }

    @Test
    fun `label styles use medium weight per M3 Expressive type scale`() {
        assertEquals(FontWeight.W500, typography.labelLarge.fontWeight)
        assertEquals(FontWeight.W500, typography.labelMedium.fontWeight)
        assertEquals(FontWeight.W500, typography.labelSmall.fontWeight)
    }

    @Test
    fun `emphasized styles inherit the configured font family`() {
        assertSame(rubikFontFamily, typography.displayMediumEmphasized.fontFamily)
        assertSame(rubikFontFamily, typography.displaySmallEmphasized.fontFamily)
        assertSame(rubikFontFamily, typography.titleLargeEmphasized.fontFamily)
        assertSame(rubikFontFamily, typography.bodyLargeEmphasized.fontFamily)
        assertSame(rubikFontFamily, typography.labelLargeEmphasized.fontFamily)
    }

    @Test
    fun `rubik family registers a normal face`() {
        val family = rubikFontFamily as FontListFontFamily
        assertTrue(family.fonts.any { it.weight == FontWeight.Normal })
    }

    @Test
    fun `system font toggle maps to the default family`() {
        assertTrue(appFontFamily(true) === androidx.compose.ui.text.font.FontFamily.Default)
        assertNotEquals(androidx.compose.ui.text.font.FontFamily.Default, appFontFamily(false))
    }
}
