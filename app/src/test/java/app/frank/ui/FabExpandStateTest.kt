package app.frank.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The collapsing FAB must react to real scrolling only: a consumed downward scroll
 * collapses the label, a consumed upward one brings it back, a wobble shorter than
 * the threshold (a finger settling on the list) changes nothing, and a drag the
 * scrollable does not consume (a page whose content fits the viewport, or an
 * overscroll at an edge) never collapses it.
 */
class FabExpandStateTest {

    /** One nested-scroll pass: the scrollable consumes [consumedY] of the drag. */
    private fun FabExpandState.scrollBy(dy: Float, consumedY: Float = dy) {
        nestedScrollConnection.onPreScroll(Offset(0f, dy), NestedScrollSource.UserInput)
        nestedScrollConnection.onPostScroll(
            consumed = Offset(0f, consumedY),
            available = Offset(0f, dy - consumedY),
            source = NestedScrollSource.UserInput,
        )
    }

    @Test
    fun `scrolling down collapses and scrolling up expands`() {
        val state = FabExpandState(thresholdPx = 8f)

        state.scrollBy(-40f)
        assertFalse("a downward scroll must collapse the label", state.expanded)

        state.scrollBy(40f)
        assertTrue("an upward scroll must expand it again", state.expanded)
    }

    @Test
    fun `a sub-threshold wobble changes nothing`() {
        val state = FabExpandState(thresholdPx = 8f)

        state.scrollBy(-4f)

        assertTrue(state.expanded)
    }

    @Test
    fun `slow consumed scrolls accumulate to the threshold`() {
        val state = FabExpandState(thresholdPx = 8f)

        state.scrollBy(-3f)
        state.scrollBy(-3f)
        assertTrue("halfway to the threshold must not collapse yet", state.expanded)
        state.scrollBy(-3f)
        assertFalse("accumulated consumed scroll must collapse the label", state.expanded)
    }

    @Test
    fun `a drag the scrollable does not consume never collapses the label`() {
        val state = FabExpandState(thresholdPx = 8f)

        state.scrollBy(dy = -120f, consumedY = 0f)

        assertTrue("unconsumed drag must leave the FAB expanded", state.expanded)
    }

    @Test
    fun `the connection never consumes the scroll`() {
        val state = FabExpandState(thresholdPx = 8f)

        val preConsumed = state.nestedScrollConnection
            .onPreScroll(Offset(0f, -40f), NestedScrollSource.UserInput)
        val postConsumed = state.nestedScrollConnection
            .onPostScroll(Offset(0f, -40f), Offset.Zero, NestedScrollSource.UserInput)

        assertTrue(
            "the list keeps every pixel",
            preConsumed == Offset.Zero && postConsumed == Offset.Zero,
        )
    }
}
