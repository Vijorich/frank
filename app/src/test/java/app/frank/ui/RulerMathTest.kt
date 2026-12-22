package app.frank.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

class RulerMathTest {

    @Test
    fun `snap rounds to the nearest step`() {
        assertEquals(75.5, snapToStep(75.5, 0.1, 20.0, 500.0), 1e-9)
        assertEquals(75.55, snapToStep(75.53, 0.05, 20.0, 500.0), 1e-9)
        assertEquals(75.55, snapToStep(75.54, 0.05, 20.0, 500.0), 1e-9)
        assertEquals(75.5, snapToStep(75.52, 0.05, 20.0, 500.0), 1e-9)
    }

    @Test
    fun `snap is exact on a half-step boundary`() {
        assertEquals(75.15, snapToStep(75.15, 0.05, 20.0, 500.0), 1e-9)
        assertEquals(75.2, snapToStep(75.25, 0.1, 20.0, 500.0), 1e-9)
    }

    @Test
    fun `snap clamps to the plausible range`() {
        assertEquals(20.0, snapToStep(5.0, 0.1, 20.0, 500.0), 1e-9)
        assertEquals(500.0, snapToStep(900.0, 0.1, 20.0, 500.0), 1e-9)
    }

    @Test
    fun `snapped input requires an explicit in-range number`() {
        assertNull(parseSnappedRulerValue("", 0.1, 20.0, 500.0))
        assertNull(parseSnappedRulerValue("5", 0.1, 20.0, 500.0))
        assertNull(parseSnappedRulerValue("abc", 0.1, 20.0, 500.0))
        assertEquals(75.1, parseSnappedRulerValue("75.06", 0.1, 20.0, 500.0)!!, 1e-9)
    }

    @Test
    fun `format pads to the step precision with the locale decimal separator`() {
        val en = Locale.US
        val ru = Locale.forLanguageTag("ru")
        assertEquals("75.5", formatRulerValue(75.5, 0.1, en, pad = true))
        assertEquals("75.0", formatRulerValue(75.0, 0.1, en, pad = true))
        assertEquals("75.05", formatRulerValue(75.05, 0.05, en, pad = true))
        assertEquals("75.50", formatRulerValue(75.5, 0.05, en, pad = true))
        assertEquals("70", formatRulerValue(70.0, 1.0, en, pad = true))
        assertEquals("500", formatRulerValue(500.0, 5.0, en, pad = true))
        assertEquals("75,5", formatRulerValue(75.5, 0.1, ru, pad = true))
        assertEquals("75,0", formatRulerValue(75.0, 0.1, ru, pad = true))
    }

    @Test
    fun `format strips trailing zeros by default for generic measurements`() {
        val en = Locale.US
        val ru = Locale.forLanguageTag("ru")
        assertEquals("75", formatRulerValue(75.0, 0.1, en))
        assertEquals("75.5", formatRulerValue(75.5, 0.1, en))
        assertEquals("75.5", formatRulerValue(75.5, 0.05, en))
        assertEquals("75,5", formatRulerValue(75.5, 0.1, ru))
    }

    @Test
    fun `format rounds halves up like the text formatters`() {
        val en = Locale.US
        // kotlin.math.round would give 75.2 here; BigDecimal HALF_UP gives 75.3.
        assertEquals("75.3", formatRulerValue(75.25, 0.1, en))
        assertEquals("75.25", formatRulerValue(75.245, 0.05, en))
    }

    @Test
    fun `format prints a negative that rounds to zero as plain zero`() {
        val en = Locale.US
        assertEquals("0", formatRulerValue(-0.04, 0.1, en))
        assertEquals("0.0", formatRulerValue(-0.04, 0.1, en, pad = true))
        assertEquals("0.0", formatRulerValue(-0.0, 0.1, en, pad = true))
    }
}
