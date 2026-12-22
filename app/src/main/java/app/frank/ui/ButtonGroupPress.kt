package app.frank.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Constraints

/**
 * Whether any of a button group's option interaction sources is currently
 * pressed. The group uses this to pin its children's content layout at the
 * resting width while ButtonGroup's `animateWidth` expands the pressed item and
 * compresses its neighbours.
 */
@Composable
internal fun rememberButtonGroupPressed(sources: List<MutableInteractionSource>): Boolean {
    val states = sources.map { it.collectIsPressedAsState() }
    return states.any { it.value }
}

/** Last resting content width, locked while a press animation is in flight. */
private class RestingContentWidth {
    var restMaxWidth: Int = -1
    var locked: Boolean = false
    var lastMeasuredWidth: Int = -1
}

/**
 * Keeps a button-group item's content laid out at its resting width while the
 * container width animates (DESIGN.md §3.5 "Button group press compression").
 *
 * ButtonGroup's `animateWidth` gives a child `minWidth == maxWidth == animated
 * width`; without this wrapper, squeezing a neighbour by its end content padding
 * also shrinks its content constraints, which ellipsizes labels and scales
 * down icons. Here the child is measured with the resting content max width
 * (captured while the group is idle and held through the press and its release
 * settle) and reports its natural width, so the Row's centre arrangement keeps
 * the content at its resting size inside the animated container. The Row's
 * centre arrangement splits the transient overhang evenly into the button's
 * horizontal padding, which absorbs the FastSpatial spring's small overshoot.
 */
@Composable
internal fun StableButtonGroupContent(
    pressed: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val configuration = LocalConfiguration.current
    val state = remember(configuration) { RestingContentWidth() }
    if (pressed) {
        state.locked = true
    }
    // Keep the resting pin through the whole release spring, not only while
    // pressed: a selection applied on release can switch the label to its
    // emphasized weight while the item is still settling, and an early unlock
    // lets the overshoot compress that label into an ellipsis. Once the item's
    // animated max width has stayed stable for a few idle frames, adopt it as
    // the new resting width and unlock. The settle wait is bounded (240 frames,
    // ~4s at 60Hz) so a permanently animating or detached item cannot keep a
    // per-frame loop alive.
    LaunchedEffect(pressed, state) {
        if (!pressed && state.locked) {
            var stableFrames = 0
            var previousWidth = state.lastMeasuredWidth
            var frames = 0
            while (stableFrames < 3 && frames < 240) {
                withFrameNanos { }
                frames++
                val current = state.lastMeasuredWidth
                if (current >= 0 && current == previousWidth) {
                    stableFrames++
                } else {
                    stableFrames = 0
                    previousWidth = current
                }
            }
            if (state.lastMeasuredWidth >= 0) {
                state.restMaxWidth = state.lastMeasuredWidth
            }
            state.locked = false
        }
    }
    Layout(content = content, modifier = modifier) { measurables, constraints ->
        val currentMax = constraints.maxWidth
        if (currentMax == Constraints.Infinity) {
            val placeable = measurables.single().measure(constraints.copy(minWidth = 0))
            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
        } else {
            state.lastMeasuredWidth = currentMax
            if (!state.locked) {
                state.restMaxWidth = currentMax
            } else if (state.restMaxWidth < 0) {
                state.restMaxWidth = currentMax
            }
            val targetMax = if (state.locked && state.restMaxWidth >= 0) {
                state.restMaxWidth
            } else {
                currentMax
            }
            val placeable = measurables.single().measure(
                constraints.copy(minWidth = 0, maxWidth = targetMax)
            )
            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
        }
    }
}
