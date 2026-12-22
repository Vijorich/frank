package app.frank.nutritionui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import app.frank.ui.panePagerFlingBehavior
import app.frank.ui.rememberPanePagerStep

/**
 * The screen-level pager behind the diary's day swipe and the measurements'
 * metric-pane swipe: a native [HorizontalPager] with one pre-composed neighbor
 * per side, so the page a drag slides in is already composed and laid out —
 * nothing builds itself mid-gesture, which is what made hand-rolled pagers lag
 * and jump. Direction gating is the page count: a side with no page (tomorrow
 * from today, the first/last metric) cannot be crossed; it only gives the
 * platform's edge stretch.
 *
 * Only the page at [PagerState.currentPage] — the one that flips at the drag's
 * halfway point and flips back when the drag reverses — publishes semantics.
 * Off-screen neighbors are cleared, so screen readers and tests only ever see
 * the page that is actually shown and every page-local tag and text stays
 * unique while its page is not displayed.
 *
 * Programmatic page steps ride [rememberPanePagerStep] and the fling settle is
 * [panePagerFlingBehavior], which swaps its snap spec for `snap()` under reduced
 * motion (DESIGN.md pane-pager contract); the drag itself stays
 * finger-controlled in every mode.
 */
@Composable
internal fun PanePager(
    state: PagerState,
    modifier: Modifier = Modifier,
    key: ((page: Int) -> Any)? = null,
    content: @Composable (page: Int) -> Unit,
) {
    HorizontalPager(
        state = state,
        key = key,
        beyondViewportPageCount = 1,
        flingBehavior = panePagerFlingBehavior(state),
        modifier = modifier,
    ) { page ->
        val displayed = page == state.currentPage
        Box(
            Modifier
                .fillMaxSize()
                .then(if (displayed) Modifier else Modifier.clearAndSetSemantics {}),
        ) {
            content(page)
        }
    }
}
