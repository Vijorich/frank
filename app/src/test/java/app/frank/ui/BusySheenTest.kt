package app.frank.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The reduced-motion branch of [busySheen] is a static tint, so it is assertable
 * where the animated band is not (an infinite animation is frozen at the pass's
 * start under the test clock). The tint has to be the whole busy state there, so a
 * row that carries it must visibly differ from the same row without it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w240dp-h120dp")
class BusySheenTest {

    @get:Rule
    val rule = createComposeRule()

    private val plate = Color(0xFFEEEEEE)

    @Test
    fun `reduced motion tints the busy row and leaves an idle one alone`() {
        rule.setContent {
            CompositionLocalProvider(LocalReducedMotion provides true) {
                MaterialTheme {
                    Row {
                        SheenPlate(tag = "idle", active = false)
                        SheenPlate(tag = "busy", active = true)
                    }
                }
            }
        }

        val idle = luminance("idle")
        val busy = luminance("busy")
        assertTrue(
            "the reduced-motion tint must darken the busy row (idle=$idle busy=$busy)",
            busy < idle - 8,
        )
    }

    @Test
    fun `an inactive row draws nothing`() {
        rule.setContent {
            CompositionLocalProvider(LocalReducedMotion provides true) {
                MaterialTheme { Row { SheenPlate(tag = "idle", active = false) } }
            }
        }

        // The plate is the row's own surface: the tone must be the untouched base.
        val idle = luminance("idle")
        assertTrue("an idle row is the plain plate (was $idle)", idle > 200)
    }

    @Composable
    private fun SheenPlate(tag: String, active: Boolean) {
        Box(
            Modifier
                .size(100.dp, 40.dp)
                .background(plate)
                .busySheen(active = active, shape = RoundedCornerShape(4.dp))
                .testTag(tag),
        )
    }

    /** Mean channel value at the row's centre. */
    private fun luminance(tag: String): Int {
        val pixels = rule.onNodeWithTag(tag).captureToImage().toPixelMap()
        val color = pixels[pixels.width / 2, pixels.height / 2]
        return ((color.red + color.green + color.blue) / 3f * 255f).toInt()
    }
}
