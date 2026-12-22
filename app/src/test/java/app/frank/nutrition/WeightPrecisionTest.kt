package app.frank.nutrition

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class WeightPrecisionTest {

    private val labels = UnitLabels.English

    @Test
    fun `weight precision keeps the decimals the ruler step promises`() {
        assertEquals("75.0 kg", formatWeight(75_000.0, "kg", Locale.US, labels, 0.1))
        assertEquals("75.00 kg", formatWeight(75_000.0, "kg", Locale.US, labels, 0.05))
        assertEquals("70.05 kg", formatWeight(70_050.0, "kg", Locale.US, labels, 0.05))
        assertEquals("70.1 kg", formatWeight(70_050.0, "kg", Locale.US, labels, 0.1))
    }

    @Test
    fun `pounds use the same precision setting`() {
        assertEquals("165.3 lb", formatWeight(75_000.0, "lb", Locale.US, labels, 0.1))
        assertEquals("165.35 lb", formatWeight(75_000.0, "lb", Locale.US, labels, 0.05))
    }

    @Test
    fun `omitting precision keeps the compact legacy form`() {
        assertEquals("75 kg", formatWeight(75_000.0, "kg", Locale.US, labels))
        assertEquals("70 kg", formatWeight(70_050.0, "kg", Locale.US, labels))
    }
}
