package app.frank.ui

import android.content.Context
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.math.abs
import kotlinx.collections.immutable.toImmutableList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Static-slot contract of [SelectionEmphasisText] (DESIGN.md §3.5 "Selection
 * emphasis"): the label reserves the emphasized weight's measured bounds, so a
 * selection's weight step never resizes the label and never reflows a sibling
 * — through a connected group, a scrollable filter row, and in reduced motion,
 * where the step carries no animation clock at all. `-mdpi` pins 1dp to 1px so
 * the assertions read in dp.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-mdpi")
class SelectionEmphasisSlotTest {

    @get:Rule
    val rule = createComposeRule()

    private fun bounds(tag: String): Rect =
        rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun setAnimatorScale(scale: Float) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        Settings.Global.putFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            scale,
        )
    }

    @Test
    fun `the slot equals the emphasized width and holds it through a selection step`() {
        var selected by mutableStateOf(false)
        rule.setContent {
            FrankTheme {
                Column {
                    // The emphasized weight's own layout is the contract: the
                    // slot must equal it unselected and stay there selected.
                    Text(
                        "Calories",
                        style = FrankTextStyles.selectionEmphasis(true),
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.testTag("emphasized"),
                    )
                    SelectionEmphasisText(
                        text = "Calories",
                        selected = selected,
                        modifier = Modifier.testTag("slot"),
                    )
                }
            }
        }
        rule.waitForIdle()
        val emphasized = bounds("emphasized")
        assertEquals(
            "the slot must be the emphasized width while unselected",
            emphasized.width,
            bounds("slot").width,
            0.5f,
        )
        rule.runOnIdle { selected = true }
        rule.waitForIdle()
        val after = bounds("slot")
        assertEquals(
            "the slot must not move when the weight steps up",
            emphasized.left,
            after.left,
            0.5f,
        )
        assertEquals(
            "the slot must not resize when the weight steps up",
            emphasized.width,
            after.width,
            0.5f,
        )
    }

    @Test
    fun `a connected chip keeps its exact bounds while the selection travels`() {
        var selected by mutableStateOf(0)
        val options = listOf(0 to "Breakfast", 1 to "Lunch", 2 to "Dinner")
        rule.setContent {
            FrankTheme {
                ConnectedSelector(
                    options = options.toImmutableList(),
                    selected = selected,
                    onSelect = { selected = it },
                    tagFor = { "opt_$it" },
                )
            }
        }
        rule.waitForIdle()
        val before = options.map { bounds("opt_${it.first}") }
        rule.onNodeWithTag("opt_1").performClick()
        rule.waitForIdle()
        val after = options.map { bounds("opt_${it.first}") }
        options.forEachIndexed { index, (value, label) ->
            assertEquals(
                "chip $label ($value) moved on selection",
                before[index].left,
                after[index].left,
                0.5f,
            )
            assertEquals(
                "chip $label ($value) resized on selection",
                before[index].width,
                after[index].width,
                0.5f,
            )
        }
    }

    @Test
    @Config(qualifiers = "w600dp-h640dp-mdpi")
    fun `a filter chip keeps its exact bounds while the selection travels`() {
        var selected by mutableStateOf("All")
        val options = listOf("All", "High protein", "Low carb", "Vegetarian")
        rule.setContent {
            FrankTheme {
                ChipGroup(
                    options = options.toImmutableList(),
                    selected = selected,
                    optionLabel = { it },
                    onSelect = { selected = it },
                    tagFor = { "chip_$it" },
                )
            }
        }
        rule.waitForIdle()
        val before = options.map { bounds("chip_$it") }
        rule.onNodeWithTag("chip_Low carb").performClick()
        rule.waitForIdle()
        val after = options.map { bounds("chip_$it") }
        options.forEachIndexed { index, label ->
            assertEquals(
                "chip $label moved on selection",
                before[index].left,
                after[index].left,
                0.5f,
            )
            assertEquals(
                "chip $label resized on selection",
                before[index].width,
                after[index].width,
                0.5f,
            )
        }
    }

    @Test
    fun `animated weight family matches the static emphasized metrics at its endpoint`() {
        rule.setContent {
            FrankTheme {
                Column {
                    Text(
                        "Calories",
                        style = FrankTextStyles.selectionEmphasis(true),
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.testTag("static"),
                    )
                    Text(
                        "Calories",
                        style = FrankTextStyles.selectionEmphasisWeight(500),
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.testTag("weighted"),
                    )
                }
            }
        }
        rule.waitForIdle()
        val static = bounds("static")
        val weighted = bounds("weighted")
        assertEquals(
            "animated weight family must match the static emphasized width",
            static.width,
            weighted.width,
            0.5f,
        )
        assertEquals(
            "animated weight family must match the static emphasized height",
            static.height,
            weighted.height,
            0.5f,
        )
    }

    @Test
    fun `reduced motion keeps the same static slot`() {
        setAnimatorScale(0f)
        try {
            var selected by mutableStateOf(false)
            rule.setContent {
                FrankTheme {
                    SelectionEmphasisText(
                        text = "Calories",
                        selected = selected,
                        modifier = Modifier.testTag("slot"),
                    )
                }
            }
            rule.waitForIdle()
            val before = bounds("slot")
            assertTrue(before.width > 0f)
            rule.runOnIdle { selected = true }
            rule.waitForIdle()
            val after = bounds("slot")
            assertTrue(
                "the slot must stay static under reduced motion " +
                    "(before=[$before] after=[$after])",
                abs(before.left - after.left) <= 0.5f &&
                    abs(before.width - after.width) <= 0.5f &&
                    abs(before.top - after.top) <= 0.5f,
            )
        } finally {
            setAnimatorScale(1f)
        }
    }
}
