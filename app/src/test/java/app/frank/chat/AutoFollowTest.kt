package app.frank.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AtBottomTest {

    @Test
    fun `last item flush with the viewport end is at bottom`() {
        assertTrue(
            atBottom(
                lastVisibleIndex = 5,
                itemCount = 6,
                bottomGapPx = 0,
                tolerancePx = 144
            )
        )
    }

    @Test
    fun `last item with small bottom gap still at bottom`() {
        assertTrue(
            atBottom(
                lastVisibleIndex = 5,
                itemCount = 6,
                bottomGapPx = 48,
                tolerancePx = 144
            )
        )
        assertTrue(
            atBottom(
                lastVisibleIndex = 5,
                itemCount = 6,
                bottomGapPx = 144,
                tolerancePx = 144
            )
        )
    }

    @Test
    fun `last item past the tolerance is not at bottom`() {
        assertFalse(
            atBottom(
                lastVisibleIndex = 5,
                itemCount = 6,
                bottomGapPx = 145,
                tolerancePx = 144
            )
        )
        assertFalse(
            atBottom(
                lastVisibleIndex = 5,
                itemCount = 6,
                bottomGapPx = 800,
                tolerancePx = 144
            )
        )
    }

    @Test
    fun `a last item overflowing the content viewport is not at bottom`() {
        assertFalse(
            atBottom(
                lastVisibleIndex = 5,
                itemCount = 6,
                bottomGapPx = -1,
                tolerancePx = 144
            )
        )
    }

    @Test
    fun `content shorter than the viewport is at bottom`() {
        assertTrue(
            atBottom(
                lastVisibleIndex = 5,
                itemCount = 6,
                bottomGapPx = 800,
                tolerancePx = 144,
                canScrollForward = false,
            )
        )
        assertFalse(
            atBottom(
                lastVisibleIndex = 4,
                itemCount = 6,
                bottomGapPx = 0,
                tolerancePx = 144,
                canScrollForward = false,
            )
        )
    }

    @Test
    fun `any index short of the last is not at bottom`() {
        assertFalse(
            atBottom(
                lastVisibleIndex = 4,
                itemCount = 6,
                bottomGapPx = 0,
                tolerancePx = 144
            )
        )
        assertFalse(
            atBottom(
                lastVisibleIndex = 0,
                itemCount = 6,
                bottomGapPx = 0,
                tolerancePx = 144
            )
        )
    }
}
