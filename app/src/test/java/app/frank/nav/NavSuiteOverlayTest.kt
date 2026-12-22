package app.frank.nav

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuite
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class NavSuiteOverlayTest {

    @get:Rule
    val rule = createComposeRule()

    /** The roots must reserve exactly the bar the overlay really renders — the
     * token seed alone is not enough at font scales that grow items past the
     * 64dp container, and this pins the token against library drift too. */
    @Test
    fun `bar reserve equals the real short navigation bar height`() {
        var reserveBottom = -1
        var barHeight = -1
        rule.setContent {
            val density = LocalDensity.current
            NavSuiteOverlay(
                suiteType = NavigationSuiteType.ShortNavigationBarCompact,
                showsSuite = true,
                navigationSuite = {
                    Box(Modifier.onSizeChanged { barHeight = it.height }) {
                        NavigationSuite(
                            navigationSuiteType = NavigationSuiteType.ShortNavigationBarCompact,
                        ) {}
                    }
                },
            ) {
                reserveBottom = LocalNavSuiteReserve.current.getBottom(density)
                Box(Modifier.fillMaxSize())
            }
        }
        rule.waitForIdle()
        // Robolectric reports no system bars, so the bar is its bare container height.
        assertEquals(with(rule.density) { 64.dp.toPx() }.toInt(), reserveBottom)
        assertEquals(barHeight, reserveBottom)
    }

    @Test
    fun `rail reserve equals the real collapsed rail width`() {
        var reserveStart = -1
        var railWidth = -1
        rule.setContent {
            val density = LocalDensity.current
            val layoutDirection = LocalLayoutDirection.current
            NavSuiteOverlay(
                suiteType = NavigationSuiteType.WideNavigationRailCollapsed,
                showsSuite = true,
                navigationSuite = {
                    Box(Modifier.onSizeChanged { railWidth = it.width }) {
                        NavigationSuite(
                            navigationSuiteType = NavigationSuiteType.WideNavigationRailCollapsed,
                        ) {}
                    }
                },
            ) {
                reserveStart = LocalNavSuiteReserve.current.getLeft(density, layoutDirection)
                Box(Modifier.fillMaxSize())
            }
        }
        rule.waitForIdle()
        assertEquals(railWidth, reserveStart)
        assertTrue(
            "rail wider than its collapsed token: $railWidth",
            railWidth >= with(rule.density) { 96.dp.toPx() }.toInt(),
        )
    }

    /** The seed only approximates (tokens + insets); the suite's own measure is
     *  authoritative. This pins the correction path: a suite taller than the
     *  seed (an accessibility font scale growing items past the 64dp container)
     *  must raise the reserve to the measured height. */
    @Test
    fun `reserve corrects to the measured suite size`() {
        var reserveBottom = -1
        rule.setContent {
            val density = LocalDensity.current
            NavSuiteOverlay(
                suiteType = NavigationSuiteType.ShortNavigationBarCompact,
                showsSuite = true,
                navigationSuite = { Box(Modifier.fillMaxWidth().height(100.dp)) },
            ) {
                reserveBottom = LocalNavSuiteReserve.current.getBottom(density)
                Box(Modifier.fillMaxSize())
            }
        }
        rule.waitForIdle()
        assertEquals(with(rule.density) { 100.dp.toPx() }.toInt(), reserveBottom)
    }

    /** The overlay contract: suite visibility never resizes the content area, so
     * a root list's scroll viewport is constant for the screen's lifetime. */
    @Test
    fun `content area keeps one size across suite hide and show`() {
        var showsSuite by mutableStateOf(true)
        val observed = mutableListOf<IntSize>()
        rule.setContent {
            NavSuiteOverlay(
                suiteType = NavigationSuiteType.ShortNavigationBarCompact,
                showsSuite = showsSuite,
                navigationSuite = {
                    NavigationSuite(
                        navigationSuiteType = NavigationSuiteType.ShortNavigationBarCompact,
                    ) {}
                },
            ) {
                Box(Modifier.fillMaxSize().onSizeChanged { observed.add(it) })
            }
        }
        rule.waitForIdle()
        showsSuite = false
        rule.waitForIdle()
        showsSuite = true
        rule.waitForIdle()
        assertTrue(observed.isNotEmpty())
        assertEquals(1, observed.distinct().size)
    }
}
