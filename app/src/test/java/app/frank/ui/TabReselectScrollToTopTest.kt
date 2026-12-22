package app.frank.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MediumFlexibleTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.TopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The tab-root reselect path must land on the fully expanded top state
 * (content offset 0 AND top app bar heightOffset 0) and must animate there
 * instead of teleporting. Programmatic scrolls bypass nested-scroll dispatch,
 * so the bar has to be driven alongside the scroll.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
class TabReselectScrollToTopTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `scroll root reselect animates content and app bar to the top`() {
        val reselects = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        lateinit var scrollState: ScrollState
        lateinit var barState: TopAppBarState
        rule.setContent {
            ScrollRoot(reselects) { state, bar ->
                scrollState = state
                barState = bar
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag("scrollContent").performTouchInput { swipeUp() }
        rule.waitForIdle()
        assertTrue("swipe must scroll the content", scrollState.value > 0)
        assertTrue("swipe must collapse the app bar", barState.heightOffset < 0f)

        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { reselects.tryEmit(Unit) }
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeByFrame()
        assertTrue(
            "reselect must animate, not teleport (scroll=${scrollState.value}, " +
                "bar=${barState.heightOffset})",
            scrollState.value > 0 || barState.heightOffset < 0f,
        )

        rule.mainClock.advanceTimeBy(3_000)
        rule.waitForIdle()
        assertEquals("content must land at the top", 0, scrollState.value)
        assertEquals("app bar must land fully expanded", 0f, barState.heightOffset, 0.5f)
        assertEquals("bar overlap offset must clear", 0f, barState.contentOffset, 0.5f)
    }

    @Test
    fun `lazy list reselect animates content and app bar to the top`() {
        val reselects = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        lateinit var listState: LazyListState
        lateinit var barState: TopAppBarState
        rule.setContent {
            LazyRoot(reselects) { state, bar ->
                listState = state
                barState = bar
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("lazyContent").performTouchInput { swipeUp() }
        rule.waitForIdle()
        assertTrue(
            "swipe must scroll the list",
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0,
        )
        assertTrue("swipe must collapse the app bar", barState.heightOffset < 0f)

        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { reselects.tryEmit(Unit) }
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeByFrame()
        assertTrue(
            "reselect must animate, not teleport (index=${listState.firstVisibleItemIndex}, " +
                "offset=${listState.firstVisibleItemScrollOffset}, bar=${barState.heightOffset})",
            listState.firstVisibleItemIndex > 0 ||
                listState.firstVisibleItemScrollOffset > 0 ||
                barState.heightOffset < 0f,
        )

        rule.mainClock.advanceTimeBy(3_000)
        rule.waitForIdle()
        assertEquals("list must land on the first item", 0, listState.firstVisibleItemIndex)
        assertEquals("list must land at offset 0", 0, listState.firstVisibleItemScrollOffset)
        assertEquals("app bar must land fully expanded", 0f, barState.heightOffset, 0.5f)
        assertEquals("bar overlap offset must clear", 0f, barState.contentOffset, 0.5f)
    }

    @Test
    fun `reduced motion snaps content and app bar to the top`() {
        val reselects = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        lateinit var scrollState: ScrollState
        lateinit var barState: TopAppBarState
        rule.setContent {
            CompositionLocalProvider(LocalReducedMotion provides true) {
                ScrollRoot(reselects) { state, bar ->
                    scrollState = state
                    barState = bar
                }
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag("scrollContent").performTouchInput { swipeUp() }
        rule.waitForIdle()
        assertTrue(scrollState.value > 0)
        assertTrue(barState.heightOffset < 0f)

        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { reselects.tryEmit(Unit) }
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeByFrame()
        assertEquals("reduced motion snaps the scroll", 0, scrollState.value)
        assertEquals("reduced motion snaps the bar", 0f, barState.heightOffset, 0.5f)
        assertEquals(0f, barState.contentOffset, 0.5f)
    }

    @Composable
    private fun ScrollRoot(
        reselects: Flow<Unit>,
        onReady: (ScrollState, TopAppBarState) -> Unit,
    ) {
        val scrollState = rememberScrollState()
        val behavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
        val scrollToTop = rememberTabReselectScrollToTop()
        LaunchedEffect(reselects) {
            reselects.collectLatest { scrollToTop.scrollToTop(scrollState, behavior) }
        }
        onReady(scrollState, behavior.state)
        RootScaffold(behavior) { padding ->
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(scrollState)
                    .testTag("scrollContent"),
            ) {
                repeat(40) { i ->
                    Text(
                        "Row $i",
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp),
                    )
                }
            }
        }
    }

    @Composable
    private fun LazyRoot(
        reselects: Flow<Unit>,
        onReady: (LazyListState, TopAppBarState) -> Unit,
    ) {
        val listState = rememberLazyListState()
        val behavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
        val scrollToTop = rememberTabReselectScrollToTop()
        LaunchedEffect(reselects) {
            reselects.collectLatest { scrollToTop.scrollToTop(listState, behavior) }
        }
        onReady(listState, behavior.state)
        RootScaffold(behavior) { padding ->
            LazyColumn(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .testTag("lazyContent"),
                state = listState,
            ) {
                items((0 until 40).toList()) { i ->
                    Text(
                        "Row $i",
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp),
                    )
                }
            }
        }
    }

    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    @Composable
    private fun RootScaffold(
        behavior: TopAppBarScrollBehavior,
        content: @Composable (padding: androidx.compose.foundation.layout.PaddingValues) -> Unit,
    ) {
        Scaffold(
            modifier = Modifier.nestedScroll(behavior.nestedScrollConnection),
            topBar = {
                MediumFlexibleTopAppBar(
                    title = { Text("Title") },
                    scrollBehavior = behavior,
                )
            },
            content = content,
        )
    }
}
