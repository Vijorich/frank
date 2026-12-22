package app.frank.ui

import androidx.compose.material3.lightColorScheme
import org.junit.Assert.assertEquals
import org.junit.Test

class DestructiveButtonColorsTest {

    private val scheme = lightColorScheme()

    @Test
    fun `destructive filled uses error pair`() {
        val colors = destructiveFilledColors(scheme)
        assertEquals(scheme.error, colors.containerColor)
        assertEquals(scheme.onError, colors.contentColor)
    }

    @Test
    fun `destructive tonal uses error container pair`() {
        val colors = destructiveTonalColors(scheme)
        assertEquals(scheme.errorContainer, colors.containerColor)
        assertEquals(scheme.onErrorContainer, colors.contentColor)
    }

    @Test
    fun `disabled containers use the M3 12 percent overlay`() {
        val expected = scheme.onSurface.copy(alpha = 0.12f)
        assertEquals(expected, destructiveFilledColors(scheme).disabledContainerColor)
        assertEquals(expected, destructiveTonalColors(scheme).disabledContainerColor)
    }

    @Test
    fun `disabled content uses the M3 onSurface 38 percent token in all variants`() {
        val expected = scheme.onSurface.copy(alpha = 0.38f)
        assertEquals(expected, destructiveFilledColors(scheme).disabledContentColor)
        assertEquals(expected, destructiveTonalColors(scheme).disabledContentColor)
        assertEquals(expected, destructiveTextColors(scheme).disabledContentColor)
    }
}
