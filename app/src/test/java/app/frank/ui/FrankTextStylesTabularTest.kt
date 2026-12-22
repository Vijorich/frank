package app.frank.ui

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class FrankTextStylesTabularTest {

    @get:Rule
    val rule = createComposeRule()

    /** The diary's date odometer swaps digits one cell at a time; that only
     *  stays still if every digit has the same advance. This pins Rubik's
     *  `tnum` support: a replaced rubik.ttf without the feature fails here,
     *  and DateNavRow must switch to fixed-width digit cells. */
    @Test
    fun `date roll style gives every digit the same advance`() {
        val widths = mutableListOf<Int>()
        rule.setContent {
            val measurer = rememberTextMeasurer()
            val style = FrankTextStyles.dateRoll(buildTypography(rubikFontFamily))
            ('0'..'9').forEach { d ->
                widths += measurer.measure(d.toString(), style).size.width
            }
        }
        rule.waitForIdle()
        assertEquals("digits differ in width: $widths", 1, widths.distinct().size)
    }
}
