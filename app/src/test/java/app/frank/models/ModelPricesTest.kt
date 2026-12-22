package app.frank.models

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

/**
 * [ModelPrices.formatUsd] returns the bare localized amount: the currency sign
 * belongs to the copy template around it (`≈ $%1$s`), so returning one here read
 * `≈ $$0.0123` on the context sheet.
 */
class ModelPricesTest {

    private val en = Locale.US
    private val de = Locale.GERMANY

    @Test
    fun `under a dollar keeps four fraction digits`() {
        assertEquals("0.0123", ModelPrices.formatUsd(0.0123, en))
        assertEquals("0.0001", ModelPrices.formatUsd(0.0001, en))
        assertEquals("0.9999", ModelPrices.formatUsd(0.9999, en))
    }

    @Test
    fun `a dollar and up keeps two fraction digits`() {
        assertEquals("1.05", ModelPrices.formatUsd(1.05, en))
        assertEquals("1.00", ModelPrices.formatUsd(1.0, en))
    }

    @Test
    fun `the amount follows the locale and keeps grouping`() {
        assertEquals("0,0123", ModelPrices.formatUsd(0.0123, de))
        assertEquals("1.234,50", ModelPrices.formatUsd(1234.5, de))
        assertEquals("1,234.50", ModelPrices.formatUsd(1234.5, en))
    }

    @Test
    fun `rounding is half-up`() {
        // 0.01235 has five fraction digits; half-up writes 0.0124.
        assertEquals("0.0124", ModelPrices.formatUsd(0.01235, en))
        assertEquals("1.01", ModelPrices.formatUsd(1.005, en))
    }
}
