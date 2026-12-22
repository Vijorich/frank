package app.frank.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MediumExtendedFloatingActionButton
import androidx.compose.material3.SmallExtendedFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp

/**
 * The app's single-action floating action button: ONE component for every screen that
 * adds something. Extended (icon + label) at rest, collapsing to its icon while the
 * content scrolls — the label is the affordance a first-time user needs, the icon is
 * what a scrolling user wants out of the way. It collapses only on scroll the
 * scrollable actually consumed: a page whose content fits the viewport (or an
 * overscroll at an edge) keeps the extended label.
 *
 * The collapse is the Material extended FAB's own `expanded` animation (label width and
 * alpha): the container narrows to the round FAB size in place, so with the Scaffold's
 * end alignment the right edge stays put and the pill retracts toward it. Swapping two
 * FAB composables instead made the button jump sideways.
 *
 * The app's only FAB pattern is this single-action component. Multi-action speed-dials
 * were removed from the diary: the water row is always visible, so a single tap can
 * express the diary's primary action (Add meal) without a menu.
 *
 * Size is adaptive: the compact-window FAB is the small extended size, which keeps a
 * phone-width screen from being half covered by chrome; medium/expanded windows use the
 * medium extended size. The width-class branch only changes on a window resize, never
 * during the scroll collapse, so the pill still retracts in place.
 *
 * Screens feed it a [FabExpandState] and attach its connection to their scrollable:
 *
 * ```kotlin
 * RoutedScreen(title = title, onBack = onBack, fab = { state ->
 *     AppFab(label = …, icon = ImageVector.vectorResource(R.drawable.add), onClick = …, state = state)
 * }) { padding -> … }
 * ```
 *
 * [RoutedScreen] attaches [FabExpandState.nestedScrollConnection] itself, so a routed
 * screen that uses the shell cannot ship a FAB that forgets its scroll link.
 */
@Composable
fun AppFab(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    state: FabExpandState = rememberFabExpandState(),
) {
    val compact = LocalWidthClass.current == WidthClass.COMPACT
    val textContent: @Composable () -> Unit = { Text(label) }
    // The extended FAB clears its label from the semantics tree (it animates away),
    // so the icon carries the accessible name in BOTH states.
    val iconContent: @Composable () -> Unit = {
        Icon(
            icon,
            contentDescription = label,
            modifier = Modifier.size(
                if (compact) Dimens.iconMedium else FloatingActionButtonDefaults.MediumIconSize,
            ),
        )
    }
    if (compact) {
        SmallExtendedFloatingActionButton(
            text = textContent,
            icon = iconContent,
            onClick = onClick,
            modifier = modifier,
            expanded = state.expanded,
        )
    } else {
        MediumExtendedFloatingActionButton(
            text = textContent,
            icon = iconContent,
            onClick = onClick,
            modifier = modifier,
            expanded = state.expanded,
        )
    }
}

/** Collapse state of an [AppFab], driven by the scrollable's consumed deltas. */
@Stable
class FabExpandState internal constructor(private val thresholdPx: Float) {
    internal var expanded by mutableStateOf(true)
        private set

    /** Consumed travel accumulated in the current scroll direction; reset once it
     *  crosses the threshold or the direction reverses. */
    private var travel = 0f

    internal val nestedScrollConnection: NestedScrollConnection = object : NestedScrollConnection {
        // Post-scroll: the delta the scrollable actually consumed. Content moving
        // up (finger up, consumed.y negative) collapses the label; any consumed
        // scroll back up expands it again. A non-scrollable page (content shorter
        // than the viewport) or an overscroll at an edge consumes nothing, so the
        // FAB must stay put; a pre-scroll observer would see the whole drag even
        // though the content never moved.
        override fun onPostScroll(
            consumed: Offset,
            available: Offset,
            source: NestedScrollSource,
        ): Offset {
            val dy = consumed.y
            if (dy == 0f) return Offset.Zero
            travel = if (dy < 0f) {
                if (travel < 0f) travel + dy else dy
            } else {
                if (travel > 0f) travel + dy else dy
            }
            if (travel <= -thresholdPx) {
                expanded = false
                travel = 0f
            } else if (travel >= thresholdPx) {
                expanded = true
                travel = 0f
            }
            // Observe only: the scrollable keeps every pixel.
            return Offset.Zero
        }
    }
}

/** [FabExpandState] wired to the caller's density; [collapseThreshold] is the drag that
 *  counts as a real scroll instead of a touch wobble. */
@Composable
fun rememberFabExpandState(collapseThreshold: Dp = Dimens.space8): FabExpandState {
    val density = LocalDensity.current
    return remember(density, collapseThreshold) {
        FabExpandState(with(density) { collapseThreshold.toPx() })
    }
}
