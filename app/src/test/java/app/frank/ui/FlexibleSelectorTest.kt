package app.frank.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import kotlinx.collections.immutable.toImmutableList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FlexibleSelectorTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `segments stretch equally across the given width`() {
        rule.setContent {
            FrankTheme {
                Box(Modifier.width(300.dp)) {
                    FlexibleSelector(
                        options = listOf(1 to "1", 2 to "2", 3 to "3").toImmutableList(),
                        selected = 1,
                        onSelect = {},
                        modifier = Modifier.fillMaxWidth(),
                        tagFor = { "seg_$it" },
                    )
                }
            }
        }
        val widths = listOf(1, 2, 3).map { value ->
            rule.onNodeWithTag("seg_$value").fetchSemanticsNode().size.width.toFloat()
        }
        assertTrue(widths.zipWithNext().all { (a, b) -> abs(a - b) <= 2f })
        val gapPx = with(rule.density) { ButtonGroupDefaults.ConnectedSpaceBetween.toPx() }
        val expected = with(rule.density) { 300.dp.toPx() }
        val total = widths.sum() + 2 * gapPx
        assertEquals(expected, total, 2f)
    }

    @Test
    fun `tapping a preset selects it`() {
        var picked: Int? = null
        rule.setContent {
            FrankTheme {
                FlexibleSelector(
                    options = listOf(250 to "250", 500 to "500").toImmutableList(),
                    selected = 250,
                    onSelect = { picked = it },
                    tagFor = { "seg_$it" },
                )
            }
        }
        rule.onNodeWithTag("seg_250").assertIsSelected()
        rule.onNodeWithTag("seg_500").performClick()
        assertEquals(500, picked)
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h640dp-mdpi", fontScale = 1f)
    fun `labels stay on one line at default font`() {
        setTwoWordSelector()

        listOf("One two", "Four five").forEach { label ->
            val layout = textLayout(label)
            assertEquals(
                "$label scale=${rule.density.fontScale} size=${layout.size}",
                1,
                layout.lineCount,
            )
            assertEquals(
                "$label was truncated",
                label.length,
                layout.getLineEnd(0, visibleEnd = true),
            )
        }
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h640dp-mdpi", fontScale = 2f)
    fun `labels wrap to two lines at 200 percent without overflow or unequal widths`() {
        setTwoWordSelector()

        listOf("One two", "Four five").forEach { label ->
            val layout = textLayout(label)
            assertEquals(label, 2, layout.lineCount)
            assertEquals(
                "$label was truncated",
                label.length,
                layout.getLineEnd(layout.lineCount - 1, visibleEnd = true),
            )
        }
        val firstWidth = rule.onNodeWithTag("seg_1").fetchSemanticsNode().size.width
        val secondWidth = rule.onNodeWithTag("seg_2").fetchSemanticsNode().size.width
        assertEquals(firstWidth.toFloat(), secondWidth.toFloat(), 2f)
    }

    private fun setTwoWordSelector() {
        rule.setContent {
            FrankTheme {
                Box(Modifier.width(240.dp)) {
                    FlexibleSelector(
                        options = listOf(1 to "One two", 2 to "Four five").toImmutableList(),
                        selected = 1,
                        onSelect = {},
                        modifier = Modifier.fillMaxWidth(),
                        tagFor = { "seg_$it" },
                    )
                }
            }
        }
    }

    private fun textLayout(text: String): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        rule.onNodeWithText(text, useUnmergedTree = true)
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(layouts)
        assertTrue("No text layout for $text", layouts.isNotEmpty())
        return layouts.single()
    }
}
