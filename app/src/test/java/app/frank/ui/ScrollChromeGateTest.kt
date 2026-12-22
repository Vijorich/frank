package app.frank.ui

import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.material3.TopAppBarState
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Contract of [rememberCanScroll]: the top app bar gate closes on a page whose
 * content fits the viewport, opens while there is content to scroll, and stays
 * open while the bar is collapsed so a drag can still restore it after the
 * content shrinks (rows deleted, a search query narrowed) — Material checks
 * `canScroll()` before every nested-scroll callback, so a closed gate would
 * otherwise strand the bar collapsed with no way back.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ScrollChromeGateTest {

    @get:Rule
    val rule = createComposeRule()

    private class FakeScrollableState : ScrollableState {
        override var canScrollForward: Boolean = false
        override var canScrollBackward: Boolean = false
        override val isScrollInProgress: Boolean = false
        override fun dispatchRawDelta(delta: Float): Float = 0f
        override suspend fun scroll(
            scrollPriority: MutatePriority,
            block: suspend ScrollScope.() -> Unit,
        ) = Unit
    }

    @Test
    fun `gate opens on scrollable content and on a collapsed bar`() {
        val scrollable = FakeScrollableState()
        val barState = TopAppBarState(
            initialHeightOffsetLimit = -100f,
            initialHeightOffset = 0f,
            initialContentOffset = 0f,
        )
        var gate: () -> Boolean = { false }
        rule.setContent { gate = rememberCanScroll(scrollable, barState) }
        rule.waitForIdle()

        assertFalse("a short page with an expanded bar must not collapse", gate())

        scrollable.canScrollForward = true
        assertTrue("a scrollable page may collapse its bar", gate())
        scrollable.canScrollForward = false
        scrollable.canScrollBackward = true
        assertTrue("a page scrolled down may expand its bar", gate())
        scrollable.canScrollBackward = false
        assertFalse("a short page back at rest must not react", gate())

        barState.heightOffset = -40f
        assertTrue(
            "a collapsed bar must stay able to expand after the content shrinks to fit",
            gate(),
        )
        barState.heightOffset = 0f
        assertFalse(gate())
    }
}
