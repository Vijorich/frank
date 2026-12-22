package app.frank.ui

import androidx.core.os.LocaleListCompat
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
// No apply/current round-trip test here on purpose: on 33+ the delegate routes
// through the framework LocaleManager, whose Robolectric shadow does not
// persist set locales, and running the test at sdk<=32 would re-introduce a
// second sandbox in a fork — observed to wedge every Robolectric sqlite load
// sharing that fork. The tag mapping below is the app's own logic; the storage
// itself is appcompat's tested code.
class AppLanguageTest {

    @Test
    fun `empty locale list maps to SYSTEM`() {
        assertEquals(AppLanguage.SYSTEM, AppLanguage.tagFor(LocaleListCompat.getEmptyLocaleList()))
    }

    @Test
    fun `first locale maps to its language tag`() {
        assertEquals("ru", AppLanguage.tagFor(LocaleListCompat.forLanguageTags("ru")))
        assertEquals("en-US", AppLanguage.tagFor(LocaleListCompat.forLanguageTags("en-US")))
    }
}
