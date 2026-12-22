package app.frank.ui

import android.content.Context
import android.provider.Settings
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.math.abs
import kotlinx.collections.immutable.toImmutableList
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Button-group press-compression contract (DESIGN.md §3.5 "Button group press
 * compression"): a press expands the pressed option and compresses its neighbour
 * on the library's own motion, while `StableButtonGroupContent` holds the
 * neighbour's label at its resting size so the squeeze never ellipsizes or
 * resizes the content. Reduced motion neutralises the geometry (`expandedRatio =
 * 0f`) so every option's bounds stay static.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w320dp-h640dp-mdpi")
class ButtonGroupPressTest {

    @get:Rule
    val rule = createComposeRule()

    private fun setAnimatorScale(scale: Float) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        Settings.Global.putFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            scale,
        )
    }

    private fun bounds(tag: String): Rect =
        rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun labelBounds(text: String): Rect =
        rule.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    /** The placed label node inside [chip]; ConnectedSelector's unplaced probe
     *  leaves a second unmerged text semantics node at the origin. */
    private fun visibleLabelIn(text: String, chip: Rect): Rect {
        val nodes = rule.onAllNodesWithText(text, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .map { it.boundsInRoot }
        return nodes.firstOrNull { b ->
            b.left >= chip.left - 0.5f &&
                b.right <= chip.right + 0.5f &&
                b.top >= chip.top - 0.5f &&
                b.bottom <= chip.bottom + 0.5f
        } ?: error("no placed label '$text' inside $chip; candidates=$nodes")
    }

    private fun setFlexible() {
        rule.setContent {
            FrankTheme {
                Box(Modifier.width(300.dp)) {
                    FlexibleSelector(
                        options = listOf(0 to "Body", 1 to "Health Connect").toImmutableList(),
                        selected = 0,
                        onSelect = {},
                        modifier = Modifier.fillMaxWidth(),
                        tagFor = { "seg_$it" },
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    private fun setConnected() {
        rule.setContent {
            FrankTheme {
                Box(Modifier.width(300.dp)) {
                    ConnectedSelector(
                        options = listOf(0 to "Lunch", 1 to "Afternoon snack").toImmutableList(),
                        selected = 0,
                        onSelect = {},
                        modifier = Modifier.fillMaxWidth(),
                        tagFor = { "opt_$it" },
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    @Test
    fun `reduced motion keeps every option's bounds static under a press`() {
        setAnimatorScale(0f)
        try {
            setFlexible()
            val before = listOf(bounds("seg_0"), bounds("seg_1"))
            rule.mainClock.autoAdvance = false
            try {
                rule.onNodeWithTag("seg_1").performTouchInput { down(center) }
                repeat(12) {
                    rule.mainClock.advanceTimeByFrame()
                    rule.waitForIdle()
                }
                val during = listOf(bounds("seg_0"), bounds("seg_1"))
                before.zip(during).forEachIndexed { index, (a, b) ->
                    assertTrue(
                        "option $index moved under reduced motion: before=$a while=$b",
                        abs(a.left - b.left) <= 0.5f &&
                            abs(a.width - b.width) <= 0.5f &&
                            abs(a.height - b.height) <= 0.5f,
                    )
                }
            } finally {
                rule.mainClock.autoAdvance = true
            }
        } finally {
            setAnimatorScale(1f)
        }
    }

    @Test
    fun `a press animates widths while the neighbour keeps its label size`() {
        setFlexible()
        val before = listOf(bounds("seg_0"), bounds("seg_1"))
        val labelBefore = labelBounds("Health Connect")
        rule.mainClock.autoAdvance = false
        try {
            rule.onNodeWithTag("seg_0").performTouchInput { down(center) }
            var pressedMax = before[0].width
            var neighbourMin = before[1].width
            repeat(30) {
                rule.mainClock.advanceTimeByFrame()
                rule.waitForIdle()
                val current = listOf(bounds("seg_0"), bounds("seg_1"))
                pressedMax = maxOf(pressedMax, current[0].width)
                neighbourMin = minOf(neighbourMin, current[1].width)
                val label = labelBounds("Health Connect")
                assertTrue(
                    "neighbour label resized during the squeeze: before=$labelBefore now=$label",
                    abs(label.width - labelBefore.width) <= 0.5f &&
                        abs(label.height - labelBefore.height) <= 0.5f,
                )
                assertTrue(
                    "neighbour label escaped its chip: label=$label chip=${current[1]}",
                    label.left >= current[1].left - 0.5f &&
                        label.right <= current[1].right + 0.5f,
                )
            }
            assertTrue(
                "pressed option must expand: before=${before[0].width} max=$pressedMax",
                pressedMax > before[0].width + 1f,
            )
            assertTrue(
                "neighbour must compress: before=${before[1].width} min=$neighbourMin",
                neighbourMin < before[1].width - 1f,
            )
            rule.onNodeWithTag("seg_0").performTouchInput { cancel() }
            repeat(80) {
                rule.mainClock.advanceTimeByFrame()
                rule.waitForIdle()
            }
            val restored = listOf(bounds("seg_0"), bounds("seg_1"))
            assertTrue(
                "pressed option must settle back: before=${before[0]} after=${restored[0]}",
                abs(restored[0].width - before[0].width) <= 1f,
            )
            assertTrue(
                "neighbour must settle back: before=${before[1]} after=${restored[1]}",
                abs(restored[1].width - before[1].width) <= 1f,
            )
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `a connected chip press keeps the hugging neighbour label inside its chip`() {
        setConnected()
        val chipBefore = bounds("opt_1")
        val labelBefore = visibleLabelIn("Afternoon snack", chipBefore)
        rule.mainClock.autoAdvance = false
        try {
            rule.onNodeWithTag("opt_0").performTouchInput { down(center) }
            var neighbourMin = chipBefore.width
            repeat(30) {
                rule.mainClock.advanceTimeByFrame()
                rule.waitForIdle()
                val chip = bounds("opt_1")
                val label = visibleLabelIn("Afternoon snack", chip)
                neighbourMin = minOf(neighbourMin, chip.width)
                assertTrue(
                    "hugging neighbour label resized during press: before=$labelBefore now=$label",
                    abs(label.width - labelBefore.width) <= 0.5f &&
                        abs(label.height - labelBefore.height) <= 0.5f,
                )
                assertTrue(
                    "hugging neighbour label escaped its chip: label=$label chip=$chip",
                    label.left >= chip.left - 0.5f && label.right <= chip.right + 0.5f,
                )
            }
            assertTrue(
                "hugging neighbour chip must compress: before=${chipBefore.width} min=$neighbourMin",
                neighbourMin < chipBefore.width - 1f,
            )
            rule.onNodeWithTag("opt_0").performTouchInput { cancel() }
            repeat(80) {
                rule.mainClock.advanceTimeByFrame()
                rule.waitForIdle()
                val chip = bounds("opt_1")
                val label = visibleLabelIn("Afternoon snack", chip)
                assertTrue(
                    "hugging neighbour label escaped its chip during release: label=$label chip=$chip",
                    label.left >= chip.left - 0.5f && label.right <= chip.right + 0.5f,
                )
            }
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }
}
