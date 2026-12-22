package app.frank.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.collections.immutable.toImmutableList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Width-fit and overflow contract of [ChipGroup] (DESIGN.md §3.5 "Button group
 * press compression"): the connected prefix stays inside the window and the
 * remaining options are reachable through the app-styled overflow trigger and
 * its [AppSelectionMenu]. `-mdpi` pins 1dp to 1px so the assertions read in dp.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w320dp-h640dp-mdpi")
class ChipGroupOverflowTest {

    @get:Rule
    val rule = createComposeRule()

    private val labels = listOf("Breakfast", "Lunch", "Dinner", "Afternoon snack", "Late night snack")

    private fun roleOf(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    private fun exists(tag: String): Boolean =
        rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun bounds(tag: String) =
        rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun setGroup(
        selected: String? = "Breakfast",
        onSelect: (String) -> Unit = {},
        options: List<String> = labels,
    ) {
        rule.setContent {
            FrankTheme {
                ChipGroup(
                    options = options.toImmutableList(),
                    selected = selected,
                    optionLabel = { it },
                    onSelect = onSelect,
                    modifier = Modifier.fillMaxWidth(),
                    tagFor = { "chip_$it" },
                )
            }
        }
        rule.waitForIdle()
    }

    @Test
    @Config(qualifiers = "w600dp-h640dp-mdpi")
    fun `wide width shows every option as a connected chip and no overflow trigger`() {
        setGroup()
        labels.forEach { label ->
            val b = bounds("chip_$label")
            assertTrue("chip $label has no width: [$b]", b.width > 0f && b.height > 0f)
            rule.onNodeWithTag("chip_$label").assert(roleOf(Role.RadioButton))
        }
        rule.onNodeWithTag("chip_Breakfast").assertIsSelected()
        rule.onNodeWithTag("chip_Lunch").assertIsNotSelected()
        rule.onNodeWithTag("chipGroupOverflow").assertDoesNotExist()
    }

    @Test
    fun `narrow width keeps the visible prefix inside the window and the menu reaches the rest`() {
        var picked: String? = null
        setGroup(onSelect = { picked = it })
        val visible = labels.takeWhile { exists("chip_$it") }
        val hidden = labels.drop(visible.size)
        assertTrue("expected no chip to fit at 320dp", visible.isNotEmpty())
        assertTrue("expected overflow at 320dp, all chips fit: $visible", hidden.isNotEmpty())
        visible.forEach { label ->
            val b = bounds("chip_$label")
            assertTrue("chip $label escapes the window: [$b]", b.left >= 0f && b.right <= 320f)
            assertTrue("chip $label has no width: [$b]", b.width > 0f && b.height > 0f)
        }
        hidden.forEach { label ->
            rule.onNodeWithTag("chip_$label").assertDoesNotExist()
        }
        val trigger = bounds("chipGroupOverflow")
        assertTrue("overflow trigger escapes the window: [$trigger]", trigger.left >= 0f && trigger.right <= 320f)
        assertTrue("overflow trigger must sit on the trailing edge: [$trigger]", trigger.right >= 315f)
        assertTrue("overflow trigger has no width: [$trigger]", trigger.width > 0f)

        rule.onNodeWithTag("chipGroupOverflow").performClick()
        rule.waitForIdle()
        hidden.forEach { label ->
            rule.onNodeWithTag("chip_$label").assertExists()
        }
        rule.onNodeWithTag("chip_${hidden.last()}").performClick()
        rule.waitForIdle()
        assertEquals(hidden.last(), picked)
        rule.onNodeWithTag("chip_${hidden.last()}").assertDoesNotExist()
    }

    @Test
    fun `selecting a chip on release keeps its full label through the spring`() {
        var selected by mutableStateOf("Breakfast")
        rule.setContent {
            FrankTheme {
                ChipGroup(
                    options = listOf("All types", "Breakfast").toImmutableList(),
                    selected = selected,
                    optionLabel = { it },
                    onSelect = { selected = it },
                    modifier = Modifier.fillMaxWidth(),
                    tagFor = { "chip_$it" },
                )
            }
        }
        rule.waitForIdle()

        fun assertLabelNotEllipsized() {
            val chip = bounds("chip_All types")
            val matches = rule.onAllNodesWithText("All types", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .filter { node ->
                    val b = node.boundsInRoot
                    b.left >= chip.left - 0.5f && b.right <= chip.right + 0.5f &&
                        b.top >= chip.top - 0.5f && b.bottom <= chip.bottom + 0.5f
                }
            assertTrue("no 'All types' label inside $chip", matches.isNotEmpty())
            matches.forEach { node ->
                val layouts = mutableListOf<TextLayoutResult>()
                node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
                val layout = layouts.single()
                assertEquals("label wrapped during the press/release animation", 1, layout.lineCount)
                assertEquals(
                    "label ellipsized during the press/release animation",
                    "All types".length,
                    layout.getLineEnd(0, visibleEnd = true),
                )
            }
        }

        rule.mainClock.autoAdvance = false
        try {
            rule.onNodeWithTag("chip_All types").performTouchInput { down(center) }
            repeat(15) {
                rule.mainClock.advanceTimeByFrame()
                rule.waitForIdle()
                assertLabelNotEllipsized()
            }
            rule.onNodeWithTag("chip_All types").performTouchInput { up() }
            repeat(90) {
                rule.mainClock.advanceTimeByFrame()
                rule.waitForIdle()
                assertLabelNotEllipsized()
            }
        } finally {
            rule.mainClock.autoAdvance = true
        }
        assertEquals("All types", selected)
    }

    @Test
    fun `two short options stretch equally across the full width`() {
        setGroup(options = listOf("All", "Favorites"), selected = "All")
        val all = bounds("chip_All")
        val favorites = bounds("chip_Favorites")
        assertTrue("group does not start at the row start: [$all]", all.left <= 1f)
        assertTrue("group does not fill the row: [$favorites]", favorites.right >= 319f)
        assertEquals("row edges must meet at the seam", all.right + 2f, favorites.left, 1f)
        assertEquals("short chips do not share the width equally", all.width, favorites.width, 1f)
    }

    @Test
    fun `the overflow trigger carries the More accessible name`() {
        setGroup()
        rule.onNodeWithContentDescription("More").assertIsDisplayed()
    }

    @Test
    fun `a selected hidden option is marked chosen in the overflow menu`() {
        val last = labels.last()
        setGroup(selected = last)
        val visible = labels.takeWhile { exists("chip_$it") }
        assertTrue("expected the last option to be hidden", last !in visible)
        rule.onNodeWithTag("chipGroupOverflow").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("chip_$last").assertIsSelected()
    }

    @Test
    fun `empty options compose no trigger`() {
        setGroup(options = emptyList())
        rule.onNodeWithTag("chipGroupOverflow").assertDoesNotExist()
        rule.onNodeWithContentDescription("More").assertDoesNotExist()
    }

    @Test
    fun `a lone option fits without an overflow trigger`() {
        setGroup(options = listOf("Only"), selected = "Only")
        val b = bounds("chip_Only")
        assertTrue("lone chip has no width: [$b]", b.width > 0f)
        rule.onNodeWithTag("chipGroupOverflow").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-mdpi")
    fun `diary meal-type row keeps its leading prefix in the row at 360dp`() {
        val diary = listOf("All", "Breakfast", "Lunch", "Dinner", "Snack")
        setGroup(options = diary, selected = "All")
        val visible = diary.takeWhile { exists("chip_$it") }
        val hidden = diary.drop(visible.size)
        assertTrue("expected overflow at 360dp: visible=$visible hidden=$hidden", hidden.isNotEmpty())
        assertEquals("visible prefix changed: $visible", 3, visible.size)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-mdpi", fontScale = 2f)
    fun `large font scale keeps visible chips inside the window and hidden options reachable`() {
        var picked: String? = null
        setGroup(onSelect = { picked = it })
        val visible = labels.takeWhile { exists("chip_$it") }
        val hidden = labels.drop(visible.size)
        assertTrue("expected overflow at 200 percent", hidden.isNotEmpty())
        visible.forEach { label ->
            val b = bounds("chip_$label")
            assertTrue("chip $label escapes the window: [$b]", b.left >= 0f && b.right <= 360f)
            assertTrue("chip $label has no width: [$b]", b.width > 0f && b.height > 0f)
        }
        val trigger = bounds("chipGroupOverflow")
        assertTrue("overflow trigger escapes the window: [$trigger]", trigger.left >= 0f && trigger.right <= 360f)
        assertTrue("overflow trigger must sit on the trailing edge: [$trigger]", trigger.right >= 355f)
        rule.onNodeWithTag("chipGroupOverflow").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("chip_${hidden.last()}").performClick()
        rule.waitForIdle()
        assertEquals(hidden.last(), picked)
    }
}
