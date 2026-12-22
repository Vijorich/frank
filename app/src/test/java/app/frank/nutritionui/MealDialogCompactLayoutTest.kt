package app.frank.nutritionui

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.nutrition.TestRepos
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.ZoneOffset

/**
 * Compact-width layout contracts of the Add meal dialog, from the 720px
 * screenshots (identical in EN and RU, so geometry-driven): the meal-type field
 * must stay inside the dialog's 16dp gutters and on one line — its options used
 * to be chips that split onto a second row, which is why it is a field plus menu
 * now — and the Search/Scan acquisition pair must keep one shared height while
 * the icon-only scan trigger leaves the width to the search pill. The 2000dp
 * viewport keeps the scrolled form composed; semantics bounds of off-viewport
 * nodes read clipped, which would fake a pass.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h2000dp-mdpi")
class MealDialogCompactLayoutTest {

    @get:Rule
    val rule = createComposeRule()

    private fun openDialog() {
        rule.setContent {
            MealDialog(
                repo = TestRepos.nutrition(),
                zone = ZoneOffset.UTC,
                date = "2026-09-10",
                existing = null,
                onDismiss = {},
            )
        }
        rule.waitForIdle()
    }

    private fun bounds(tag: String): Rect =
        rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun boundsUnmerged(tag: String): Rect =
        rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    /** One field is ~56dp tall at mdpi; the former chip row reached two chip
     *  lines plus their gap, so anything past a single field fails here. */
    private fun assertSingleLineField(tag: String, label: String = tag) {
        val b = bounds(tag)
        assertTrue("$label escapes the compact dialog gutters: [$b]", b.left >= 16f && b.right <= 344f)
        assertTrue("$label is not laid out: [$b]", b.width > 0f)
        assertTrue("$label is taller than one field line: [$b]", b.height <= 72f)
    }

    @Test
    fun `the meal type field stays on one line inside the gutters`() {
        openDialog()
        assertSingleLineField("mealTypeField", "meal type field")
    }

    @Test
    @Config(sdk = [34], qualifiers = "ru-rRU-w360dp-h2000dp-mdpi")
    fun `the russian meal type field stays on one line inside the gutters`() {
        openDialog()
        // Russian labels are the long case that broke the connected chip row.
        assertSingleLineField("mealTypeField", "RU meal type field")
    }

    @Test
    fun `the meal type menu lists every option on tagged rows`() {
        openDialog()
        rule.onNodeWithTag("mealTypeField").performClick()
        rule.waitForIdle()
        listOf("breakfast", "lunch", "dinner", "snack").forEach { type ->
            rule.onNodeWithTag("mealType-$type").assertIsDisplayed()
        }
    }

    @Test
    fun `the date and time fields share one connected column`() {
        openDialog()
        val date = bounds("mealDateField")
        val time = bounds("mealTimeField")
        assertTrue("date field escapes the compact dialog gutters: [$date]", date.left >= 16f && date.right <= 344f)
        assertTrue("time field escapes the compact dialog gutters: [$time]", time.left >= 16f && time.right <= 344f)
        // A connected group stacks its fields a few dp apart; a plain column
        // would leave the section gap (16dp) here.
        val gap = time.top - date.bottom
        assertTrue(
            "date and time must stack in one connected group: date=${date.bottom} time=${time.top}",
            gap >= 0f && gap <= 8f,
        )
        assertTrue(
            "date and time must share the group's edges: date.left=${date.left} time.left=${time.left}",
            abs(date.left - time.left) <= 1f && abs(date.right - time.right) <= 1f,
        )
    }

    @Test
    fun `search and scan share one height when a label wraps`() {
        openDialog()
        val search = bounds("mealSearchProducts")
        val scan = bounds("mealAcquireMenu")
        assertTrue(
            "acquisition pills must share one height: search=${search.height} scan=${scan.height}",
            abs(search.height - scan.height) <= 1f,
        )
        // The invisible 56dp collapsed SearchBar anchor overflows the row; it
        // must not grow the pair past its own 48dp button height (`-mdpi` pins
        // 1dp to 1px).
        assertEquals(
            "the search anchor must not grow the acquisition pair",
            48f,
            search.height,
            0.5f,
        )
    }

    @Test
    fun `holding search animates the pair while the camera glyph keeps its size`() {
        openDialog()
        val scanBefore = bounds("mealAcquireMenu")
        val iconBefore = boundsUnmerged("mealAcquireIcon")
        rule.mainClock.autoAdvance = false
        try {
            rule.onNodeWithTag("mealSearchProducts").performTouchInput { down(center) }
            var minScanWidth = scanBefore.width
            repeat(30) {
                rule.mainClock.advanceTimeByFrame()
                rule.waitForIdle()
                val scan = bounds("mealAcquireMenu")
                val icon = boundsUnmerged("mealAcquireIcon")
                minScanWidth = minOf(minScanWidth, scan.width)
                assertTrue(
                    "camera glyph resized while search is held: before=$iconBefore now=$icon",
                    abs(icon.width - iconBefore.width) <= 0.5f &&
                        abs(icon.height - iconBefore.height) <= 0.5f,
                )
            }
            assertTrue(
                "camera trigger must compress while search is held: " +
                    "before=${scanBefore.width} min=$minScanWidth",
                minScanWidth < scanBefore.width - 1f,
            )
        } finally {
            rule.onNodeWithTag("mealSearchProducts").performTouchInput { cancel() }
            rule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `the icon-only scan trigger is compact and leaves the row to search`() {
        openDialog()
        val search = bounds("mealSearchProducts")
        val scan = bounds("mealAcquireMenu")
        // An icon-only trigger keeps a 48dp+ hit target but must not claim half
        // the row: the search pill owns the label and the remaining width.
        assertTrue("scan trigger too narrow for a touch target: ${scan.width}", scan.width >= 48f)
        assertTrue("scan trigger still claims a half row: ${scan.width}", scan.width <= 64f)
        assertTrue(
            "search pill must be the wider half: search=${search.width} scan=${scan.width}",
            search.width > scan.width * 2,
        )
        assertTrue(
            "scan trigger escapes the compact dialog gutters: [$scan]",
            scan.left >= 16f && scan.right <= 344f,
        )
    }

    @Test
    fun `the icon-only scan trigger keeps its accessible name`() {
        openDialog()
        rule.onNodeWithContentDescription("Scan").assertIsDisplayed()
    }

    @Test
    fun `the empty foods line is gone from the dialog`() {
        openDialog()
        // The acquisition actions above already explain how to fill the section;
        // the hint only repeated them and cost a row above the meal type.
        rule.onNodeWithText("No foods added yet").assertDoesNotExist()
        rule.onNodeWithTag("mealSearchProducts").assertIsDisplayed()
    }
}
