package app.frank.nav

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/**
 * The overlay suite's own footprint, as window insets, for the three tab-root
 * screens to reserve (NavScene.kt renders the bar or rail on top of a
 * full-size content area, so the roots must clear its footprint themselves or
 * the bar would cover their bottom rows). Deeper screens never read it: they
 * render with the suite hidden and keep their own [ScaffoldDefaults.contentWindowInsets].
 *
 * The value is the suite's measured size (bar height on the bottom side, rail
 * width on the start side), seeded with the component's container tokens so the
 * first frame already reserves the right space. It never changes with suite
 * visibility — that is the whole point of the overlay: a screen's geometry is
 * constant for its entire lifetime, so a root list scrolled to its bottom keeps
 * its scroll across pushes and pops. Default is zero: screen tests and previews
 * compose the screens without [NavSuiteOverlay] and render full-height.
 */
internal val LocalNavSuiteReserve = staticCompositionLocalOf<WindowInsets> {
    WindowInsets(0, 0, 0, 0)
}

/**
 * [androidx.compose.material3.Scaffold] body insets for a tab-root screen: the
 * platform defaults plus the suite's footprint. The bottom bar raises the
 * scroll viewport and the FAB/snackbar floors above the bar; the rail shifts
 * the body past the rail's start edge.
 */
@Composable
internal fun tabRootContentWindowInsets(): WindowInsets =
    ScaffoldDefaults.contentWindowInsets.union(LocalNavSuiteReserve.current)

/**
 * Top-bar insets for a tab-root screen: the platform defaults plus the rail's
 * start footprint, so a top bar on a wide window begins after the rail instead
 * of running behind it. On bar windows the reserve has no start side, so this
 * is the platform default.
 */
@Composable
internal fun tabRootTopBarWindowInsets(): WindowInsets =
    TopAppBarDefaults.windowInsets.union(
        LocalNavSuiteReserve.current.only(WindowInsetsSides.Start)
    )

/** WindowInsets view over the overlay suite's measured size (see [LocalNavSuiteReserve]). */
internal class SuiteReserveInsets(
    private val size: State<IntSize>,
    private val horizontal: Boolean,
) : WindowInsets {
    override fun getLeft(density: Density, layoutDirection: LayoutDirection): Int =
        if (horizontal && layoutDirection == LayoutDirection.Ltr) size.value.width else 0

    override fun getTop(density: Density): Int = 0

    override fun getRight(density: Density, layoutDirection: LayoutDirection): Int =
        if (horizontal && layoutDirection == LayoutDirection.Rtl) size.value.width else 0

    override fun getBottom(density: Density): Int =
        if (horizontal) 0 else size.value.height
}

/** ShortNavigationBar's container height (M3's private NavigationBarTokens.ContainerHeight). */
internal val NavSuiteBarHeight = 64.dp

/** WideNavigationRail's collapsed width (M3's private NavigationRailCollapsedTokens.ContainerWidth). */
internal val NavSuiteRailWidth = 96.dp
