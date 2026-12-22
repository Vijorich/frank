package app.frank.ui

import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
class ContentSwapMotionTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `reduced motion completes a sized action swap in its first frame`() {
        setAnimatorScale(0f)
        var running by mutableStateOf(false)
        rule.setContent {
            FrankTheme {
                Column {
                    AppTextButton(onClick = { running = !running }) { Text("Toggle") }
                    // The composer's real slot pair: a 40dp glyph and a 48dp plate.
                    // effectsContentTransform must snap the shared slot's size
                    // transform as well as the fades, or the swap lands on a
                    // default size spring the animator scale does not scale.
                    val swap = effectsContentTransform()
                    AnimatedContent(
                        targetState = running,
                        transitionSpec = { swap },
                        modifier = Modifier.testTag("slot"),
                    ) { target ->
                        Box(Modifier.size(if (target) 48.dp else 40.dp))
                    }
                }
            }
        }
        assertEquals(40f, width("slot"), 0.5f)
        rule.mainClock.autoAdvance = false
        try {
            rule.onNodeWithText("Toggle").performClick()
            // The snap lands whenever its transition frame runs; what the
            // contract forbids is any size between the two glyphs. The moment
            // the slot leaves 40dp it must already be at 48dp.
            var frames = 0
            var w = 40f
            while (frames < 20 && kotlin.math.abs(w - 40f) <= 0.5f) {
                rule.mainClock.advanceTimeByFrame()
                rule.waitForIdle()
                w = width("slot")
                frames++
            }
            assertEquals(
                "reduced motion must land the slot size at the target with no " +
                    "intermediate sizes (frames=$frames, width=$w)",
                48f,
                w,
                0.5f,
            )
        } finally {
            rule.mainClock.autoAdvance = true
            setAnimatorScale(1f)
        }
    }

    @Test
    fun `reduced motion snaps a sized step swap in its first frame`() {
        setAnimatorScale(0f)
        var running by mutableStateOf(false)
        rule.setContent {
            FrankTheme {
                Column {
                    AppTextButton(onClick = { running = !running }) { Text("Toggle") }
                    // The wizard's real case: differently sized step bodies.
                    // stepContentTransform's reduced branch must snap the slot's
                    // size as well as the fades, or the swap lands on the
                    // default size spring the animator scale does not scale.
                    val step = stepContentTransform(forward = true)
                    AnimatedContent(
                        targetState = running,
                        transitionSpec = { step },
                        modifier = Modifier.testTag("stepSlot"),
                    ) { target ->
                        Box(Modifier.size(if (target) 48.dp else 40.dp))
                    }
                }
            }
        }
        assertEquals(40f, width("stepSlot"), 0.5f)
        rule.mainClock.autoAdvance = false
        try {
            rule.onNodeWithText("Toggle").performClick()
            var frames = 0
            var w = 40f
            while (frames < 20 && kotlin.math.abs(w - 40f) <= 0.5f) {
                rule.mainClock.advanceTimeByFrame()
                rule.waitForIdle()
                w = width("stepSlot")
                frames++
            }
            assertEquals(
                "reduced motion must land the step slot at the target with no " +
                    "intermediate sizes (frames=$frames, width=$w)",
                48f,
                w,
                0.5f,
            )
        } finally {
            rule.mainClock.autoAdvance = true
            setAnimatorScale(1f)
        }
    }

    @Test
    fun `normal motion settles a sized swap on the fast spatial token`() {
        setAnimatorScale(1f)
        var running by mutableStateOf(false)
        rule.setContent {
            FrankTheme {
                Column {
                    AppTextButton(onClick = { running = !running }) { Text("Toggle") }
                    // Normal motion keeps the slot's follow, but on the fast
                    // spatial token: the swap must reach its target and settle,
                    // not crawl on AnimatedContent's default size spring.
                    val swap = effectsContentTransform()
                    AnimatedContent(
                        targetState = running,
                        transitionSpec = { swap },
                        modifier = Modifier.testTag("followSlot"),
                    ) { target ->
                        Box(Modifier.size(if (target) 48.dp else 40.dp))
                    }
                }
            }
        }
        assertEquals(40f, width("followSlot"), 0.5f)
        rule.mainClock.autoAdvance = false
        try {
            rule.onNodeWithText("Toggle").performClick()
            var frames = 0
            var w = 40f
            var settled = false
            while (frames < 40 && !settled) {
                rule.mainClock.advanceTimeByFrame()
                rule.waitForIdle()
                w = width("followSlot")
                frames++
                if (w > 60f) fail("slot ran past the target: width=$w at frame=$frames")
                settled = kotlin.math.abs(w - 48f) <= 0.5f
            }
            assertTrue(
                "the fast spatial token must settle the slot (frames=$frames, width=$w)",
                settled,
            )
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    private fun width(tag: String): Float =
        rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.width

    private fun setAnimatorScale(scale: Float) {
        Settings.Global.putFloat(
            ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            scale,
        )
    }
}
