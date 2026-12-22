package app.frank.ui

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Menu plate candidates: a touch menu opens at the finger and flips when it would leave
 * the window; a field menu starts at the field's own edge and opens below it, so an
 * option's text sits in the column the field's value uses.
 */
class MenuAnchorCandidatesTest {

    private val anchor = IntRect(left = 40, top = 100, right = 340, bottom = 156)
    private val window = IntSize(1080, 2400)
    private val inset = 8

    @Test
    fun `touch geometry keeps the press point and flips on the other side`() {
        val candidates = menuAnchorCandidates(
            geometry = MenuGeometry.Touch,
            anchorBounds = anchor,
            windowSize = window,
            menuSize = IntSize(300, 400),
            layoutDirection = LayoutDirection.Ltr,
            tap = IntOffset(10, 20),
            inset = inset,
        )

        assertEquals(listOf(50, 50 - 300), candidates.x)
        assertEquals(listOf(120 - inset, 120 - 400 + inset), candidates.y)
    }

    @Test
    fun `field geometry starts at the field's start edge and opens below it`() {
        val candidates = menuAnchorCandidates(
            geometry = MenuGeometry.Field,
            anchorBounds = anchor,
            windowSize = window,
            menuSize = IntSize(260, 400),
            layoutDirection = LayoutDirection.Ltr,
            tap = IntOffset(999, 999),
            inset = inset,
        )

        // The tapless geometry ignores where inside the field the finger was.
        assertEquals(40, candidates.x.first())
        assertEquals(window.width - 260, candidates.x[1])
        assertEquals(anchor.bottom - inset, candidates.y.first())
        assertEquals(anchor.top - 400 + inset, candidates.y[1])
    }

    @Test
    fun `field geometry mirrors its start edge in rtl`() {
        val candidates = menuAnchorCandidates(
            geometry = MenuGeometry.Field,
            anchorBounds = anchor,
            windowSize = window,
            menuSize = IntSize(260, 400),
            layoutDirection = LayoutDirection.Rtl,
            tap = IntOffset.Zero,
            inset = inset,
        )

        // Start edge is the field's right one; the fallback pins to the window's left.
        assertEquals(anchor.right - 260, candidates.x.first())
        assertEquals(0, candidates.x[1])
    }
}
