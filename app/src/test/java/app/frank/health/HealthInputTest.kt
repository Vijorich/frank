package app.frank.health

import app.frank.nutrition.NO_VALUE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HealthInputTest {

    @Test
    fun `ageAt computes whole years and rejects implausible dates`() {
        val today = java.time.LocalDate.of(2025, 6, 15)
        assertEquals(30, HealthProfile(birthDateIso = "1995-06-15").ageAt(today))
        // The day before the birthday: still 29.
        assertEquals(29, HealthProfile(birthDateIso = "1995-06-16").ageAt(today))
        assertNull(HealthProfile(birthDateIso = "2025-06-16").ageAt(today)) // future
        assertNull(HealthProfile(birthDateIso = "1900-01-01").ageAt(today)) // older than 120
        assertNull(HealthProfile(birthDateIso = "garbage").ageAt(today))
        assertNull(HealthProfile().ageAt(today))
    }

    @Test
    fun `formatDecimal avoids integer overflow for extreme finite floats`() {
        assertEquals("175", formatDecimal(175f))
        assertEquals("70.5", formatDecimal(70.5f))
        assertEquals("3000000000", formatDecimal(3e9f))
        // A non-finite value is not a figure the user can read: the UI placeholder,
        // never "NaN" or "Infinity" on screen.
        assertEquals(NO_VALUE, formatDecimal(Float.NaN))
        assertEquals(NO_VALUE, formatDecimal(Float.POSITIVE_INFINITY))
        assertEquals(NO_VALUE, formatDecimal(Float.NEGATIVE_INFINITY))
    }

    @Test
    fun `formatDecimalMachine keeps the non-finite token for tool text`() {
        // The machine twin is read by the model: it must say what it got, never the
        // UI's placeholder.
        assertEquals("175", formatDecimalMachine(175f))
        assertEquals("70.5", formatDecimalMachine(70.5f))
        assertEquals("NaN", formatDecimalMachine(Float.NaN))
        assertEquals("Infinity", formatDecimalMachine(Float.POSITIVE_INFINITY))
        assertEquals("-Infinity", formatDecimalMachine(Float.NEGATIVE_INFINITY))
    }

    @Test
    fun `formatDecimal shows at most two decimals and drops trailing zeros`() {
        assertEquals("1.56", formatDecimal(1.5642458f))
        assertEquals("0.75", formatDecimal(0.75f))
        assertEquals("1.1", formatDecimal(1.10000002f))
        assertEquals("4", formatDecimal(3.9999998f))
        assertEquals("0.1", formatDecimal(0.1f))
    }

    @Test
    fun `formatDecimal takes the separator from the locale it is given`() {
        assertEquals("0.5", formatDecimal(0.5f, java.util.Locale.US))
        assertEquals("0,5", formatDecimal(0.5f, java.util.Locale.forLanguageTag("ru")))
    }
}
