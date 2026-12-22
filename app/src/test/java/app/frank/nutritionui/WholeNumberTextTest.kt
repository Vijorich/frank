package app.frank.nutritionui

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.nutrition.formatQuantity
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.Locale

/**
 * The diary hero's whole-number formatter makes the same promise as
 * `formatQuantity(value, locale, 0)`; this pins the two together so the hero and the
 * ladder beside it cannot drift.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class WholeNumberTextTest {

    @get:Rule
    val rule = createComposeRule()

    private val values = listOf(0.0, -0.4, 0.5, 307.8, 10_000.4, 1.0e20)

    private val locales = listOf(
        Locale.US,
        Locale.forLanguageTag("ru"),
        // Non-ASCII digits: the formatter must still agree with the shared one.
        Locale.forLanguageTag("ar-EG"),
    )

    @Test
    fun `agrees with formatQuantity at zero decimals`() {
        val formatters = mutableMapOf<Locale, (Double) -> String>()
        rule.setContent {
            locales.forEach { locale -> formatters[locale] = rememberWholeNumberText(locale) }
        }
        rule.waitForIdle()

        locales.forEach { locale ->
            val fmt = requireNotNull(formatters[locale]) { "no formatter for $locale" }
            values.forEach { value ->
                assertEquals(
                    "locale=$locale value=$value",
                    formatQuantity(value, locale, decimals = 0),
                    fmt(value),
                )
            }
        }
    }
}
