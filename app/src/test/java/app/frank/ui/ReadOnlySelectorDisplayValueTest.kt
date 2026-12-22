package app.frank.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** The resting text of a read-only selector field. */
class ReadOnlySelectorDisplayValueTest {

    @Test
    fun `blank selector value renders its placeholder as the value`() {
        assertEquals("Not set", selectorDisplayValue("", "Not set"))
        assertEquals("Custom", selectorDisplayValue("  ", "Custom"))
    }

    @Test
    fun `a set value wins over the placeholder`() {
        assertEquals("Lunch", selectorDisplayValue("Lunch", "Not set"))
        assertEquals("", selectorDisplayValue("", null))
    }
}
