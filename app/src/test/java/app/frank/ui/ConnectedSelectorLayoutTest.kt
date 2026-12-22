package app.frank.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.math.abs
import kotlinx.collections.immutable.toImmutableList
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Width-fit contract of [ConnectedSelector]: at any window width every option
 * chip stays fully inside the window — the group re-flows into stacked
 * connected rows instead of clipping the trailing chip at the screen edge (the
 * defect the 720px Add-meal screenshots show, identical in EN and RU). When the
 * options fit, the group stays one row. Rows are packed from the emphasized
 * label width, so selecting an option must not reflow the group either.
 *
 * `-mdpi` pins 1dp to 1px so the assertions read in dp.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w320dp-h640dp-mdpi")
class ConnectedSelectorLayoutTest {

    @get:Rule
    val rule = createComposeRule()

    // Long enough that four chips provably cannot share one 320dp row; the
    // compact Add-meal group ("Breakfast…Snack") wraps the same way at 360dp.
    private val labels = listOf("Breakfast", "Lunch", "Dinner", "Afternoon snack")

    private fun chipBounds(i: Int): Rect =
        rule.onNodeWithTag("opt_$i").fetchSemanticsNode().boundsInRoot

    private fun assertAllChipsWithinWindow(screenW: Float) {
        labels.indices.forEach { i ->
            val b = chipBounds(i)
            assertTrue("chip $i escapes the window: [$b], screen=$screenW", b.left >= 0f && b.right <= screenW)
            assertTrue("chip $i has no width (dropped or unplaced): [$b]", b.width > 0f && b.height > 0f)
        }
    }

    @Test
    fun `compact width reflows into stacked rows instead of clipping`() {
        rule.setContent {
            FrankTheme {
                ConnectedSelector(
                    options = labels.mapIndexed { i, label -> i to label }.toImmutableList(),
                    selected = 0,
                    onSelect = {},
                    tagFor = { "opt_$it" },
                )
            }
        }
        rule.waitForIdle()

        assertAllChipsWithinWindow(320f)
        val tops = labels.indices.map { chipBounds(it).top }
        assertTrue("expected stacked rows, all chips on one row: $tops", tops.distinct().size > 1)
    }

    @Test
    @Config(qualifiers = "w600dp-h640dp-mdpi")
    fun `wide width keeps one row`() {
        rule.setContent {
            FrankTheme {
                ConnectedSelector(
                    options = labels.mapIndexed { i, label -> i to label }.toImmutableList(),
                    selected = 0,
                    onSelect = {},
                    tagFor = { "opt_$it" },
                )
            }
        }
        rule.waitForIdle()

        assertAllChipsWithinWindow(600f)
        val tops = labels.indices.map { chipBounds(it).top }
        assertTrue(
            "expected a single connected row at 600dp, chips stacked: $tops",
            tops.maxOf { it } - tops.minOf { it } <= 1f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-mdpi", fontScale = 1.3f)
    fun `large font scale keeps every chip inside the window`() {
        rule.setContent {
            FrankTheme {
                ConnectedSelector(
                    options = labels.mapIndexed { i, label -> i to label }.toImmutableList(),
                    selected = 0,
                    onSelect = {},
                    tagFor = { "opt_$it" },
                )
            }
        }
        rule.waitForIdle()

        assertAllChipsWithinWindow(360f)
    }

    @Test
    @Config(qualifiers = "w200dp-h640dp-mdpi")
    fun `a chip wider than the window is clamped, not dropped`() {
        rule.setContent {
            FrankTheme {
                ConnectedSelector(
                    options = listOf(
                        "long" to "An extraordinarily long option label that cannot fit on one row",
                        "short" to "Short",
                    ).toImmutableList(),
                    selected = "long",
                    onSelect = {},
                    tagFor = { "opt_$it" },
                )
            }
        }
        rule.waitForIdle()

        listOf("opt_long", "opt_short").forEach { tag ->
            val b = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            assertTrue("$tag escapes the window: [$b]", b.left >= 0f && b.right <= 200f)
            assertTrue("$tag has no width (dropped or unplaced): [$b]", b.width > 0f && b.height > 0f)
        }
    }

    /**
     * Sweeps every container width across the pack boundaries: the probe pack
     * and ButtonGroup's intrinsic fit test must agree at each width, otherwise
     * a trailing chip would be routed into the empty overflow menu and vanish.
     */
    private fun sweepWidths(minWidthDp: Int, maxWidthDp: Int) {
        val options = listOf("All", "Breakfast", "Lunch", "Dinner", "Snack")
        var widthDp by mutableStateOf(minWidthDp)
        rule.setContent {
            FrankTheme {
                Box(Modifier.width(widthDp.dp)) {
                    ConnectedSelector(
                        options = options.mapIndexed { i, label -> i to label }.toImmutableList(),
                        selected = 0,
                        onSelect = {},
                        tagFor = { "opt_$it" },
                    )
                }
            }
        }
        rule.waitForIdle()
        for (w in minWidthDp..maxWidthDp) {
            widthDp = w
            rule.waitForIdle()
            options.indices.forEach { i ->
                val b = chipBounds(i)
                assertTrue(
                    "chip $i dropped or escaped at width=${w}dp: [$b]",
                    b.width > 0f && b.height > 0f && b.left >= -0.5f && b.right <= w + 0.5f,
                )
            }
        }
    }

    @Test
    fun `every narrow width keeps every option present and inside the row`() {
        sweepWidths(64, 320)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-mdpi", fontScale = 1.3f)
    fun `every narrow width at large font scale keeps every option present and inside the row`() {
        sweepWidths(64, 360)
    }

    @Test
    fun `selecting an option does not reflow the rows`() {
        var selected by mutableStateOf(0)
        rule.setContent {
            FrankTheme {
                ConnectedSelector(
                    options = labels.mapIndexed { i, label -> i to label }.toImmutableList(),
                    selected = selected,
                    onSelect = { selected = it },
                    tagFor = { "opt_$it" },
                )
            }
        }
        rule.waitForIdle()

        val before = labels.indices.map { chipBounds(it) }
        rule.onNodeWithTag("opt_3").performClick()
        rule.waitForIdle()
        val after = labels.indices.map { chipBounds(it) }
        // Rows were packed at the emphasized (selected) width, so the weight
        // bump on the newly selected chip must not move any chip to another
        // row. Sibling chips inside a row may still shift a few px, exactly as
        // they did in the previous single-row implementation, when the chip
        // before them loses the emphasis weight.
        labels.indices.forEach { i ->
            assertTrue(
                "selection reflowed chip $i to another row: before=${before[i]} after=${after[i]}",
                abs(after[i].top - before[i].top) <= 1f,
            )
        }
    }
}
