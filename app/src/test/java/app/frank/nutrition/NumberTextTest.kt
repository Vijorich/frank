package app.frank.nutrition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

/**
 * One policy, two encodings: [nf] and its fixed-precision siblings are the
 * machine-facing decimals (ASCII, coach prompts, tool results, CSV, PDF-free log
 * lines) and [formatQuantity] the UI copy one (the locale's separator and digit
 * shapes). Both must hide the binary tail a scaled Open Food Facts figure
 * carries, which is what reached the screen as "Caffeine: 60.89999999999999 mg",
 * and everything [formatQuantity] writes must read back through
 * [parseLocalizedNumber].
 */
class NumberTextTest {

    @Test
    fun `nf prints no binary floating point tail`() {
        // A 700 g cola at 8.7 mg caffeine per 100 g.
        assertEquals("60.9", nf(8.7 * 7))
        assertEquals("76.3", nf(10.9 * 7))
        assertEquals("60.9", nf(8.7 * 700.0 / 100.0))
        assertEquals("0.3", nf(0.1 + 0.2))
        assertEquals("1.1", nf(1.1 * 3.0 / 3.0))
        assertEquals("308", nf(44.0 * 7))
    }

    @Test
    fun `nf keeps the precision the app actually tracks`() {
        assertEquals("75.25", nf(75.25))
        assertEquals("70.05", nf(70.05))
        assertEquals("83.03", nf(83.03))
        assertEquals("236.588", nf(236.588))
        assertEquals("0.032", nf(0.032))
        assertEquals("0", nf(0.0))
        assertEquals("0", nf(-0.0))
        assertEquals("10000", nf(10_000.0))
    }

    @Test
    fun `nf never emits an exponent`() {
        assertEquals("0.000001", nf(0.000001))
        assertEquals("100000000000", nf(1e11))
    }

    @Test
    fun `display copy follows the locale and drops trailing zeros`() {
        assertEquals("236.6", formatQuantity(236.588, Locale.US))
        assertEquals("236,6", formatQuantity(236.588, Locale.forLanguageTag("ru-RU")))
        assertEquals("60.9", formatQuantity(8.7 * 7, Locale.US))
        assertEquals("48", formatQuantity(48.0, Locale.US))
        assertEquals("0", formatQuantity(0.0, Locale.US))
    }

    @Test
    fun `whole-unit figures round to the requested precision`() {
        // Milligrams are whole numbers in every UI surface.
        assertEquals("61", formatQuantity(8.7 * 7, Locale.US, decimals = 0))
        assertEquals("308", formatQuantity(44.0 * 7, Locale.US, decimals = 0))
        // Half-up, not truncation.
        assertEquals("0.5", formatQuantity(0.45, Locale.US))
    }

    @Test
    fun `whole and one-decimal helpers round instead of truncating`() {
        // A 307.8 kcal meal reads 308, a 60.9 mg cola reads 61: the diary used to
        // truncate every displayed calorie, biasing each value down.
        assertEquals("308", nfInt(307.8))
        assertEquals("61", nfInt(60.9))
        assertEquals("0", nfInt(0.4))
        assertEquals("10.9", nf1(10.86))
        assertEquals("42", nf1(42.0))
        assertEquals("0.3", nf1(0.25))
    }

    @Test
    fun `display copy never groups thousands`() {
        assertEquals("10000", formatQuantity(10_000.0, Locale.US, decimals = 0))
        assertEquals("10000", formatQuantity(9999.96, Locale.US, decimals = 0))
    }

    @Test
    fun `a non-finite display value is the no-value placeholder`() {
        // A broken figure (a NaN ratio, an overflowed sum) must not reach the screen
        // as "NaN": the placeholder reads as "no value" in every locale.
        assertEquals(NO_VALUE, formatQuantity(Double.NaN, Locale.US))
        assertEquals(NO_VALUE, formatQuantity(Double.POSITIVE_INFINITY, Locale.US, decimals = 0))
        assertEquals(NO_VALUE, formatQuantity(Double.NEGATIVE_INFINITY, Locale.forLanguageTag("ru")))
        // The machine half deliberately keeps NaN: it is text for prompts and CSV, not
        // for the screen.
        assertEquals("NaN", nf(Double.NaN))
    }

    @Test
    fun `formatLocalized follows the same policy as formatQuantity`() {
        val ru = Locale.forLanguageTag("ru-RU")
        // Whole values in the locale's digits through one path, not toLong().
        assertEquals("48", formatLocalized(48.0, Locale.US))
        assertEquals("48", formatLocalized(48.0, ru))
        // Fractional values keep the locale separator, up to three digits.
        assertEquals("236.588", formatLocalized(236.588, Locale.US))
        assertEquals("236,588", formatLocalized(236.588, ru))
        // At most three fraction digits: 236.5885 has four, and 2.0625 is the
        // half-up/half-even discriminator (half-even would print 2.062).
        assertEquals("236.589", formatLocalized(236.5885, Locale.US))
        assertEquals("2.063", formatLocalized(2.0625, Locale.US))
        // Trailing zeros dropped, and a non-finite value is the placeholder.
        assertEquals("75.5", formatLocalized(75.5, Locale.US))
        assertEquals("75", formatLocalized(75.0, Locale.US))
        assertEquals(NO_VALUE, formatLocalized(Double.NaN, ru))
    }

    @Test
    fun `a seeded field reads back in every locale, including non-ASCII digits`() {
        // The field seeds are locale-formatted, so the parser must accept what the
        // formatter wrote: a comma, ICU's Arabic decimal mark, or Arabic-Indic and
        // Devanagari digits. A seed the parser rejects disables Save/Add.
        for (tag in listOf("en", "ru", "de", "ar", "fa", "hi", "bn", "ar-u-nu-arab")) {
            val locale = Locale.forLanguageTag(tag)
            val seeded = formatQuantity(236.588, locale)
            assertEquals(
                "seed for '$tag' must round-trip (was '$seeded')",
                236.6,
                parseLocalizedNumber(seeded)!!,
                1e-9,
            )
        }
        // ICU writes Arabic-Indic digits with the Arabic decimal mark for some
        // locales; that shape must parse too.
        assertEquals(236.6, parseLocalizedNumber("\u0662\u0663\u0666\u066B\u0666")!!, 1e-9)
        assertEquals(61.0, parseLocalizedNumber("\u0666\u0661")!!, 1e-9)
    }

    @Test
    fun `parse accepts both separators and rejects what it cannot read`() {
        assertEquals(236.6, parseLocalizedNumber("236,6")!!, 1e-9)
        assertEquals(236.6, parseLocalizedNumber("236.6")!!, 1e-9)
        assertEquals(236.6, parseLocalizedNumber(" 236,6 ")!!, 1e-9)
        assertNull(parseLocalizedNumber("abc"))
        assertNull(parseLocalizedNumber(""))
    }
}
