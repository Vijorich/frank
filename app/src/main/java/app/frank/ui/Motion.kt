package app.frank.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.TargetedFlingBehavior
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.TopAppBarState
import androidx.compose.material3.WavyProgressIndicatorDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** Step travel for in-screen flows: one eighth of the container width. Restrained
 *  on purpose — the wizard and provider steps change one branch, not a screen. */
private const val StepTravelDivisor = 8

/** Committed determinate progress uses Material's component-owned specs. Direct
 *  manipulation passes [animate] = false; reduced motion snaps to the target.
 *  Hero and summary surfaces opt into [enterFromZero] only when an in-place
 *  empty -> data transition creates the meter (see [rememberEntryPulse]), so a
 *  newly shown progress bar fills from zero instead of spawning already full;
 *  later target changes retarget from the displayed value. The request is
 *  latched for that composition. Default callers keep the committed first frame
 *  so a screen remounted by navigation (including the shared-element health/
 *  diary hero), lazy rows and widgets never replay an entry.
 *
 *  Returns the [State] rather than a read [Float]: the M3 indicators take their
 *  progress lambda and read it in the draw phase, so a caller that forwards the
 *  state (`progress = { state.value }`) never recomposes the indicator subtree
 *  while the spring runs. */
@Composable
internal fun animateDeterminateProgress(
    targetValue: Float,
    wavy: Boolean = false,
    animate: Boolean = true,
    enterFromZero: Boolean = false,
): State<Float> {
    val target = targetValue.coerceIn(0f, 1f)
    // Direct manipulation writes land immediately: no animation slot at all.
    if (!animate) return rememberUpdatedState(target)
    val reducedMotion = LocalReducedMotion.current
    if (reducedMotion) return rememberUpdatedState(target)
    val spec = when {
        wavy -> WavyProgressIndicatorDefaults.ProgressAnimationSpec
        else -> ProgressIndicatorDefaults.ProgressAnimationSpec
    }
    // The entry request is latched for this composition: a caller's one-shot
    // transition pulse may fall back to false on the next recomposition while
    // the fill is still running, and switching branches mid-fill would snap it.
    val fromZero = remember { enterFromZero }
    if (!fromZero) {
        return animateFloatAsState(
            targetValue = target,
            animationSpec = spec,
            label = "determinateProgress",
        )
    }
    val progress = remember { mutableStateOf(0f) }
    val latestSpec by rememberUpdatedState(spec)
    LaunchedEffect(target) {
        animate(
            initialValue = progress.value,
            targetValue = target,
            animationSpec = latestSpec,
        ) { value, _ -> progress.value = value }
    }
    return progress
}

/**
 * Latches true when [present] transitions from false to true inside a retained
 * composition, and resets when it returns to false. Initial composition returns
 * false even when [present] is already true, so a screen remounted by navigation
 * (or a lazy row returning to the viewport) never replays an entry-from-zero
 * animation; an in-place state transition that brings the element into existence
 * does. The latch stays true for that presence so subtrees composed on a later
 * transition frame (AnimatedContent's incoming hero, a disclosure's content)
 * still see the entry request; consumers remember their initial entry decision.
 */
@Stable
private class EntryPulseState(var present: Boolean) {
    var armed: Boolean = false
}

@Composable
internal fun rememberEntryPulse(present: Boolean): Boolean {
    val state = remember { EntryPulseState(present) }
    if (present != state.present) {
        state.present = present
        state.armed = present
    }
    return present && state.armed
}

/**
 * Chart data-change morph (DESIGN.md §3.5 "Chart data change"): a committed
 * data change — a new record, the day rollover, a smoothing-strength or unit
 * switch — morphs the chart drawing on the default spatial token, the same
 * class as the dirty save bar: a committed state change. Vico's difference
 * animation interpolates each point's value and the layer opacity between the
 * old and new model; this is only the spec, the host draws. Reduced motion
 * removes the animation slot entirely rather than scaling it: the model swap
 * runs off an animation clock that is not guaranteed to be scaled. The entry
 * reveal stays off — charts sit in lazy lists with a fresh model producer per
 * composition, so a reveal would replay on every viewport re-entry, and
 * scrolling never re-runs a data transaction, so the panel stays still while
 * the list around it scrolls (user decision 2026-12-05, replacing the earlier
 * static-chart decision).
 */
@Composable
internal fun chartDataChangeSpec(): AnimationSpec<Float>? =
    if (LocalReducedMotion.current) null
    else MaterialTheme.motionScheme.defaultSpatialSpec<Float>()

/**
 * Chart first-appearance reveal (DESIGN.md §3.5 "Chart data change"): only a
 * true empty -> data transition supplies [enterFromZero] (see
 * [rememberOneShotEntryPulse]); every other caller keeps the committed first
 * frame. Reduced motion removes the slot so the swap snaps.
 */
@Composable
internal fun chartEntrySpec(enterFromZero: Boolean): AnimationSpec<Float>? =
    if (enterFromZero) chartDataChangeSpec() else null

/**
 * One-shot entry pulse for surfaces that are composed only once data exists
 * (charts): arms on a false -> true transition inside a retained composition,
 * stays unarmed on initial composition, and is consumed once by the surface
 * that plays the reveal, so a re-composed/remounted host cannot replay it.
 */
@Stable
class OneShotEntryPulse internal constructor(
    initialPresent: Boolean,
) {
    private var present: Boolean = initialPresent
    private var armed: Boolean = false

    internal fun update(currentPresent: Boolean) {
        if (currentPresent != present) {
            present = currentPresent
            armed = currentPresent
        }
    }

    fun consume(): Boolean {
        if (!armed) return false
        armed = false
        return true
    }
}

@Composable
internal fun rememberOneShotEntryPulse(present: Boolean): OneShotEntryPulse {
    val pulse = remember { OneShotEntryPulse(present) }
    pulse.update(present)
    return pulse
}

/**
 * Selector chevron rotation (DESIGN.md §3.5 "Selector chevrons"): the trailing
 * dropdown chevron turns 180 degrees while its menu/dialog is open on the fast
 * spatial token; reduced motion snaps it.
 */
@Composable
internal fun rememberSelectorChevronRotation(expanded: Boolean): Float {
    val target = if (expanded) 180f else 0f
    if (LocalReducedMotion.current) return target
    return animateFloatAsState(
        targetValue = target,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "selectorChevron",
    ).value
}

/**
 * Capsule height and corner transition (DESIGN.md §3.5 "Chat composer height"):
 * a non-overshooting emphasized tween, the same curve as the text-field label
 * motion, so typing-driven capsule growth never bounces the transcript. Callers
 * snap under reduced motion.
 */
internal fun <T> emphasizedTweenSpec(): FiniteAnimationSpec<T> =
    tween(durationMillis = 200, easing = EmphasizedCubic)

/** Material shape morph progress (DESIGN.md §3.5 "Persona avatar morph"):
 *  0 = Circle, 1 = Flower; starts committed on first composition, morphs on
 *  state changes on the fast spatial token, and snaps under reduced motion. */
@Composable
internal fun materialShapeMorphProgress(active: Boolean): State<Float> {
    val target = if (active) 1f else 0f
    if (LocalReducedMotion.current) return rememberUpdatedState(target)
    return animateFloatAsState(
        targetValue = target,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "materialShapeMorph",
    )
}

/**
 * Keyed list-row motion (DESIGN.md §3.5): a row that moves in its keyed list
 * animates its placement on the fast spatial token and fades on the effects
 * token. Reduced motion removes placement motion; the fades stay explicit so
 * the row's contract is independent of the animation clock.
 */
@Composable
internal fun LazyItemScope.animatedListItem(
    fade: Boolean = true,
    placement: Boolean = true,
): Modifier {
    val specs = itemMotionSpecs(fade = fade, placement = placement)
    return Modifier.animateItem(
        fadeInSpec = specs.fadeIn,
        placementSpec = specs.placement,
        fadeOutSpec = specs.fadeOut,
    )
}

/** The list and grid twins share one spec resolver so their tokens cannot drift. */
private class ItemMotionSpecs(
    val fadeIn: FiniteAnimationSpec<Float>?,
    val fadeOut: FiniteAnimationSpec<Float>?,
    val placement: FiniteAnimationSpec<IntOffset>?,
)

@Composable
private fun itemMotionSpecs(fade: Boolean, placement: Boolean): ItemMotionSpecs {
    val scheme = MaterialTheme.motionScheme
    val animatePlacement = placement && !LocalReducedMotion.current
    return ItemMotionSpecs(
        fadeIn = if (fade) scheme.defaultEffectsSpec() else null,
        fadeOut = if (fade) scheme.defaultEffectsSpec() else null,
        placement = if (animatePlacement) scheme.fastSpatialSpec() else null,
    )
}

/**
 * Vertical disclosure under a row or header (DESIGN.md §3.5): content unfolds
 * from its top edge on the spatial token and fades on the effects token, so the
 * controlling row never moves. Reduced motion swaps the content in place; the
 * explicit branch keeps that contract independent of the animation clock.
 *
 * This is also the one realization for conditional stacked settings rows
 * (Reminders, Automatic backups): a row revealed by a controlling toggle or mode
 * change unfolds the same way, clipped to its growing size. Callers assign the
 * row's shape from the final group count and let it snap immediately, and content
 * that changes size for its own reasons (added time rows, picker previews) is not
 * animated here: only the reveal and collapse move.
 *
 * GAP OWNERSHIP (DESIGN.md §3.5 "Disclosures", user decision 2026-12-07): the
 * vertical gap separating this row from its neighbours rides INSIDE the clipped
 * bounds — pass it as [leadingGap]/[trailingGap]. Never arrange the parent's own
 * gap around a disclosure child and never put vertical padding on [modifier]:
 * both sit outside the animated layout, survive the whole collapse and snap away
 * in one frame exactly when the node is disposed (the phantom-padding jerk).
 */
@Composable
internal fun VerticalDisclosure(
    visible: Boolean,
    modifier: Modifier = Modifier,
    leadingGap: Dp = 0.dp,
    trailingGap: Dp = 0.dp,
    content: @Composable () -> Unit,
) {
    val reducedMotion = LocalReducedMotion.current
    val scheme = MaterialTheme.motionScheme
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = if (reducedMotion) {
            EnterTransition.None
        } else {
            expandVertically(
                animationSpec = scheme.defaultSpatialSpec(),
                expandFrom = Alignment.Top,
            ) + fadeIn(animationSpec = scheme.defaultEffectsSpec())
        },
        exit = if (reducedMotion) {
            ExitTransition.None
        } else {
            shrinkVertically(
                animationSpec = scheme.defaultSpatialSpec(),
                shrinkTowards = Alignment.Top,
            ) + fadeOut(animationSpec = scheme.defaultEffectsSpec())
        },
    ) {
        if (leadingGap == 0.dp && trailingGap == 0.dp) {
            content()
        } else {
            // The gap is part of the clipped bounds: it grows and collapses with
            // the row instead of surviving the collapse in the parent's layout.
            Column {
                if (leadingGap > 0.dp) Spacer(Modifier.height(leadingGap))
                content()
                if (trailingGap > 0.dp) Spacer(Modifier.height(trailingGap))
            }
        }
    }
}

/**
 * Directional change for an in-screen step body (DESIGN.md §3.5): the incoming
 * step enters from the end and the outgoing step leaves toward the start;
 * backward reverses both. A sized slot follows on the same spatial token,
 * unclipped — never on AnimatedContent's own default size spring (slow,
 * untokenized, clipping). Reduced motion snaps the slot and fades the handoff;
 * the explicit branch keeps the contract independent of the animation clock.
 */
@Composable
internal fun stepContentTransform(forward: Boolean): ContentTransform {
    val scheme = MaterialTheme.motionScheme
    val effects = scheme.defaultEffectsSpec<Float>()
    if (LocalReducedMotion.current) {
        // Snapped explicitly: AnimatedContent's default size spring runs on a
        // clock that is not guaranteed to be scaled.
        return ContentTransform(
            targetContentEnter = fadeIn(effects),
            initialContentExit = fadeOut(effects),
            sizeTransform = SizeTransform(clip = false) { _, _ -> snap() },
        )
    }
    val spatial = scheme.defaultSpatialSpec<IntOffset>()
    val sizeSpec = scheme.defaultSpatialSpec<IntSize>()
    val enterOffset = { full: Int -> (if (forward) full else -full) / StepTravelDivisor }
    return ContentTransform(
        targetContentEnter = slideInHorizontally(spatial, initialOffsetX = enterOffset) +
            fadeIn(effects),
        initialContentExit = slideOutHorizontally(spatial, targetOffsetX = { -enterOffset(it) }) +
            fadeOut(effects),
        sizeTransform = SizeTransform(clip = false) { _, _ -> sizeSpec },
    )
}

/**
 * Dirty save bar entry and exit (DESIGN.md §3.5 "Dirty save bar"): the bar rises
 * from the bottom edge on the spatial token and fades on the effects token; it
 * leaves the same way. At animator scale 0 it swaps in place, and the exit
 * carries no semantics. The bar stays mounted through [visible] while saving —
 * this only owns the visibility wrapper, the caller owns that state decision.
 *
 * A host that scrolls its content under the bar reserves the matching tail
 * through [dirtySaveBarClearance].
 */
@Composable
internal fun SaveBarDisclosure(
    visible: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val reducedMotion = LocalReducedMotion.current
    val scheme = MaterialTheme.motionScheme
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = if (reducedMotion) {
            EnterTransition.None
        } else {
            expandVertically(
                animationSpec = scheme.defaultSpatialSpec(),
                expandFrom = Alignment.Bottom,
            ) + fadeIn(animationSpec = scheme.defaultEffectsSpec())
        },
        exit = if (reducedMotion) {
            ExitTransition.None
        } else {
            shrinkVertically(
                animationSpec = scheme.defaultSpatialSpec(),
                shrinkTowards = Alignment.Bottom,
            ) + fadeOut(animationSpec = scheme.defaultEffectsSpec())
        },
    ) {
        content()
    }
}

/**
 * Scroll-tail clearance for a host whose content scrolls under the
 * [DirtySaveBar]: it follows the bar's entrance on the same spatial token so the
 * tail and the bar never move apart. Animator scale 0 snaps both.
 *
 * The animated clearance is read in the layout phase, so the tail follows the
 * bar without recomposing the screen around it on every animation frame. It forces
 * an exact height: apply it to the tail spacer, not to content.
 */
@Composable
fun Modifier.dirtySaveBarClearance(dirty: Boolean): Modifier {
    val target = if (dirty) Dimens.dirtySaveBarClearance else Dimens.space24
    if (LocalReducedMotion.current) return this.height(target)
    val clearance = animateDpAsState(
        targetValue = target,
        animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
        label = "dirtySaveBarClearance",
    )
    return this.layout { measurable, constraints ->
        val height = clearance.value.roundToPx()
            .coerceIn(constraints.minHeight, constraints.maxHeight)
        val placeable = measurable.measure(
            constraints.copy(minHeight = height, maxHeight = height),
        )
        layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
    }
}

/**
 * Focus inset of a contained search field (DESIGN.md §3.5 "Search focus"):
 * focus or a nonempty query moves the margins from `24.dp` to `12.dp` on
 * `fastSpatialSpec()`; an empty unfocused field returns on the same token.
 * Animator scale 0 snaps the margin. Shape, results, focus and keyboard
 * behavior stay with the bar.
 *
 * The inline `AppSearchBar` consumes it; the product search uses the M3
 * SearchBar container's own layout instead of a manual inset.
 * It returns the animated [State] rather than a read [Dp]: the bar reads the
 * value inside its own `Modifier.layout`, so the tween never recomposes the
 * field.
 */
@Composable
internal fun searchBarFocusMargin(active: Boolean): State<Dp> {
    val target = if (active) Dimens.searchBarFocusedMargin else Dimens.space24
    if (LocalReducedMotion.current) return rememberUpdatedState(target)
    return animateDpAsState(
        targetValue = target,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "searchBarFocusMargin",
    )
}

/**
 * Fling settle of the shared pane pager (DESIGN.md §3.5 pane-pager "Fling
 * settle" and "Reduced motion" rows): a released drag or fling
 * settles on its target page with the platform snap spring; under reduced
 * motion the snap spec is `snap()`, so the settle lands in one step instead of
 * decaying into the page. The drag itself stays finger-controlled.
 */
@Composable
internal fun panePagerFlingBehavior(state: PagerState): TargetedFlingBehavior =
    if (LocalReducedMotion.current) {
        PagerDefaults.flingBehavior(state = state, snapAnimationSpec = snap())
    } else {
        PagerDefaults.flingBehavior(state = state)
    }

/**
 * Programmatic step of the pane pager (DESIGN.md §3.5 pane-pager "Target
 * step" and "Reduced motion" rows): animates the existing pager to
 * its target on the pager's own fling-settle spring, which stays interruptible,
 * and jumps instead under reduced motion.
 *
 * The instance survives recomposition and reads the animator-scale flag
 * through state, so an effect that owns a step (a pill selection collector)
 * still hears a mid-session animator-scale toggle instead of the value
 * captured when it launched.
 */
@Stable
internal class PanePagerStep internal constructor(
    private val reducedMotion: State<Boolean>,
    private val spec: State<AnimationSpec<Float>>,
) {
    suspend fun step(state: PagerState, targetPage: Int) {
        // The explicit jump keeps the contract independent of how the
        // composition's MotionDurationScale is wired: the reduced-motion flag is
        // the app's own setting read, so it must hold even where the animation
        // clock is not scaled.
        if (reducedMotion.value) state.scrollToPage(targetPage)
        else state.animateScrollToPage(targetPage, animationSpec = spec.value)
    }
}

@Composable
internal fun rememberPanePagerStep(): PanePagerStep {
    val reducedMotion = rememberUpdatedState(LocalReducedMotion.current)
    // Source: foundation's `PagerDefaults.flingBehavior` default snapAnimationSpec —
    // spring(StiffnessMediumLow), no bounce — the exact spec a released drag or
    // fling settles on, so a chevron step reads as a swipe settle (user decision
    // 2026-12-03: the fast spatial token's bounce read as heavy).
    val spec = rememberUpdatedState(spring<Float>(stiffness = Spring.StiffnessMediumLow))
    return remember { PanePagerStep(reducedMotion, spec) }
}

/**
 * `canScroll` gate for Material's top app bar scroll behaviors: the bar (and its
 * scrolled colour state) may only react while the attached scrollable has
 * content to scroll in either direction, or while the bar is still collapsed.
 * Material's default is `{ true }`, so a page whose content fits the viewport
 * still collapses the bar on a drag even though the list consumes nothing. The
 * `heightOffset < 0` clause keeps the gate open for the re-expand path: Material
 * checks `canScroll()` before every nested-scroll callback, so a bar that was
 * collapsed before the content shrank (rows deleted, a search query narrowed)
 * would otherwise be stranded collapsed with no drag able to restore it. The
 * returned lambda is remembered so the behavior is not recreated on
 * recomposition.
 */
@Composable
internal fun rememberCanScroll(
    state: ScrollableState,
    topAppBarState: TopAppBarState,
): () -> Boolean =
    remember(state, topAppBarState) {
        {
            state.canScrollForward ||
                state.canScrollBackward ||
                topAppBarState.heightOffset < 0f
        }
    }

/**
 * Tab-root reselect scroll-to-top (DESIGN.md §3.5 "Tab reselect"): re-tapping
 * the active tab animates its root content to the top AND expands its
 * collapsing top app bar together, so the screen lands on the fully expanded
 * top state. A bare `animateScrollTo(0)` / `animateScrollToItem(0)` is not
 * enough: those programmatic scrolls drive the state directly and never
 * dispatch nested-scroll deltas, so Material's `exitUntilCollapsedScrollBehavior`
 * never hears them and the bar stays collapsed over the top of the content.
 * The bar's `heightOffset` therefore rides the same spring as the content
 * scroll (foundation's default `spring()`, the spec `animateScrollTo` and
 * `animateScrollToItem` run on) so bar and content move in lockstep, and a
 * user drag cancels both together because the scroll's cancellation cancels
 * the sibling bar job through the [coroutineScope]. Reduced motion snaps the
 * scroll and the bar.
 *
 * The instance survives recomposition and reads the animator-scale flag
 * through state, matching [PanePagerStep].
 */
@Stable
internal class TabReselectScrollToTop internal constructor(
    private val reducedMotion: State<Boolean>,
    private val spec: State<AnimationSpec<Float>>,
) {
    /** `verticalScroll` roots (Settings, Health). */
    suspend fun scrollToTop(
        scrollState: ScrollState,
        scrollBehavior: TopAppBarScrollBehavior? = null,
    ) {
        if (reducedMotion.value) {
            scrollState.scrollTo(0)
            scrollBehavior?.expandImmediately()
            return
        }
        coroutineScope {
            if (scrollBehavior != null) {
                launch { scrollBehavior.expand(spec.value) }
            }
            scrollState.animateScrollTo(0, spec.value)
        }
    }

    /** `LazyColumn` roots (Chats). */
    suspend fun scrollToTop(
        listState: LazyListState,
        scrollBehavior: TopAppBarScrollBehavior? = null,
    ) {
        if (reducedMotion.value) {
            listState.scrollToItem(0)
            scrollBehavior?.expandImmediately()
            return
        }
        coroutineScope {
            if (scrollBehavior != null) {
                launch { scrollBehavior.expand(spec.value) }
            }
            listState.animateScrollToItem(0)
        }
    }
}

@Composable
internal fun rememberTabReselectScrollToTop(): TabReselectScrollToTop {
    val reducedMotion = rememberUpdatedState(LocalReducedMotion.current)
    // Foundation's default animate-scroll spring (non-bouncy, medium stiffness):
    // `ScrollState.animateScrollTo` and `LazyListState.animateScrollToItem` (which
    // takes no spec parameter) both run on it, so the bar's heightOffset expands
    // in lockstep with the content scroll.
    val spec = rememberUpdatedState(spring<Float>())
    return remember { TabReselectScrollToTop(reducedMotion, spec) }
}

private suspend fun TopAppBarScrollBehavior.expand(spec: AnimationSpec<Float>) {
    val barState = state
    if (barState.heightOffset != 0f) {
        animate(
            initialValue = barState.heightOffset,
            targetValue = 0f,
            animationSpec = spec,
        ) { value, _ -> barState.heightOffset = value }
    }
    // Fully expanded with the content at the top: nothing is scrolled under the
    // bar, so clear the accumulated offset that drives overlappedFraction.
    barState.contentOffset = 0f
}

private fun TopAppBarScrollBehavior.expandImmediately() {
    state.heightOffset = 0f
    state.contentOffset = 0f
}

/**
 * Release settle for a directly manipulated row or ruler (DESIGN.md §3.5
 * "Ruler release and steps", "Shopping-list drag"): the committed value and order are
 * written immediately by the caller, and only the drawing catches up — the
 * remaining visual distance eases to the target on the fast spatial token. A
 * new gesture or a typed edit cancels the job and resumes from the displayed
 * position; reduced motion draws the snapped position at once, so the caller
 * takes that branch before launching a settle. The ruler also reuses this
 * helper for its programmatic +/− steps and typed parses, with zero initial
 * velocity, so a step or a typed commit settles exactly like a release.
 *
 * [initialVelocity] carries the release velocity of the gesture so a flick
 * settles like a flick instead of stopping dead and easing in; callers cap it
 * to the residual distance's plausible range.
 */
@Stable
internal class DragReleaseSettle internal constructor(
    private val spec: AnimationSpec<Float>,
) {
    /** Animates the drawing from [from] to [to], reporting every frame's position. */
    suspend fun animate(
        from: Float,
        to: Float,
        initialVelocity: Float = 0f,
        onFrame: (Float) -> Unit,
    ) {
        animate(from, to, animationSpec = spec, initialVelocity = initialVelocity) { value, _ ->
            onFrame(value)
        }
    }
}

@Composable
internal fun rememberDragReleaseSettle(): DragReleaseSettle {
    val spec = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    return remember(spec) { DragReleaseSettle(spec) }
}

/**
 * Keyed grid-cell motion (DESIGN.md §3.5 "Keyed list rows", grids): the
 * grid twin of [animatedListItem], sharing its spec resolver. A cell that
 * moves in its keyed grid animates placement on the fast spatial token and
 * fades on the effects token; reduced motion removes placement motion.
 */
@Composable
internal fun LazyGridItemScope.animatedGridItem(
    fade: Boolean = true,
    placement: Boolean = true,
): Modifier {
    val specs = itemMotionSpecs(fade = fade, placement = placement)
    return Modifier.animateItem(
        fadeInSpec = specs.fadeIn,
        placementSpec = specs.placement,
        fadeOutSpec = specs.fadeOut,
    )
}

/** One sheen pass across a busy row, in milliseconds. Slow enough to read as a
 *  sweep rather than a flicker, short enough that a sub-second wait still shows
 *  movement. */
private const val BusySheenPassMs = 1_100

/** Width of the travelling band, as a fraction of the row's width. */
private const val BusySheenBandRatio = 0.6f

/** Peak tone of the band: a hint over the row's own surface, never a wash. The
 *  reduced-motion tint uses the same value: it is the whole state there, so it has
 *  to be as readable as the band's peak. */
private const val BusySheenAlpha = 0.10f

/**
 * Row busy sweep (DESIGN.md §3.5 "Row busy sweep"): the row a tap is waiting on
 * sheens — one soft band of the row's own foreground travels across it once per
 * [BusySheenPassMs] while [active]. The sweep is drawn over the row's own pixels,
 * so a row needs no indicator, no trailing slot and no extra width for it, and it
 * stops the moment the wait ends. The band starts at the leading edge and mirrors
 * in RTL.
 *
 * The clip is the row's resting shape, not the pressed/selected shape Material
 * morphs to: the wait is brief and the busy row's tap is already a no-op, so the
 * sweep pins the resting silhouette instead of tracking the morph.
 *
 * The band rides an infinite transition, which is policed away under the test clock:
 * a capture lands at the pass's start with the band still off the leading edge
 * (measured: the captured row's pixels are flat). A row's busy state therefore must
 * never be evidenced by a picture alone — the state is the tap gate plus the row's
 * own state description.
 *
 * Reduced motion leaves the row still under the same tint instead of sweeping: the
 * band's motion is decoration, the tint is the state.
 */
@Composable
internal fun Modifier.busySheen(active: Boolean, shape: Shape): Modifier {
    if (!active) return this
    val tint = MaterialTheme.colorScheme.onSurface
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    if (LocalReducedMotion.current) {
        return this
            .clip(shape)
            .drawWithContent {
                drawContent()
                drawRect(tint.copy(alpha = BusySheenAlpha))
            }
    }
    val transition = rememberInfiniteTransition(label = "busySheen")
    val phase = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(BusySheenPassMs, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "busySheenPhase",
    )
    return this
        .clip(shape)
        .drawWithCache {
            // One band gradient per tint and row size: the draw phase only slides
            // the band, so no brush, colour list or offset pair is allocated per
            // frame.
            val band = size.width * BusySheenBandRatio
            val brush = Brush.linearGradient(
                colors = listOf(
                    tint.copy(alpha = 0f),
                    tint.copy(alpha = BusySheenAlpha),
                    tint.copy(alpha = 0f),
                ),
                start = Offset(0f, 0f),
                end = Offset(band, 0f),
            )
            onDrawWithContent {
                drawContent()
                // Read in the draw phase: the band moves without recomposing the row.
                val progress = if (rtl) 1f - phase.value else phase.value
                val start = -band + (size.width + band) * progress
                translate(left = start) {
                    drawRect(brush = brush, size = Size(band, size.height))
                }
            }
        }
}

/**
 * Whole-content swap on the effects token (DESIGN.md §3.5 "Content swap"):
 * same-slot alternatives - empty state ↔ content, availability panes,
 * loading ↔ grid - crossfade on the effects token. `Crossfade` composes both
 * sides in a Box sized to the larger content during the swap, so sized swaps
 * whose outgoing and incoming heights differ use [effectsContentTransform]
 * instead. Reduced motion swaps in place.
 */
@Composable
internal fun <T> EffectsCrossfade(
    targetState: T,
    modifier: Modifier = Modifier,
    label: String = "effectsCrossfade",
    content: @Composable (T) -> Unit,
) {
    Crossfade(
        targetState = targetState,
        modifier = modifier,
        animationSpec = if (LocalReducedMotion.current) {
            snap<Float>()
        } else {
            MaterialTheme.motionScheme.fastEffectsSpec()
        },
        label = label,
    ) { state -> content(state) }
}

/**
 * Same-slot alternative swap on the effects token (DESIGN.md §3.5 "Content
 * swap", sized slots): for `AnimatedContent` bodies whose sizes differ
 * (composer trailing action, status chips, chat row titles, the models star,
 * the diary hero block, the diary's Today action) the incoming content fades
 * in while the outgoing fades out, and the shared slot's size follows on the
 * fast spatial token, unclipped — never on AnimatedContent's own default size
 * spring, whose slow untokenized settle clipped the swap and shoved
 * neighbouring actions (user decision 2026-12-03). Reduced motion snaps the
 * fades and the size transform both: that default size spring runs on a clock
 * that is not guaranteed to be scaled, so the transform is snapped explicitly
 * rather than left to complete on its own.
 */
@Composable
internal fun effectsContentTransform(): ContentTransform {
    val effects = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    if (LocalReducedMotion.current) {
        return ContentTransform(
            targetContentEnter = fadeIn(snap<Float>()),
            initialContentExit = fadeOut(snap<Float>()),
            sizeTransform = SizeTransform(clip = false) { _, _ -> snap() },
        )
    }
    val spatial = MaterialTheme.motionScheme.fastSpatialSpec<IntSize>()
    return ContentTransform(
        targetContentEnter = fadeIn(effects),
        initialContentExit = fadeOut(effects),
        sizeTransform = SizeTransform(clip = false) { _, _ -> spatial },
    )
}

/**
 * Sized content swap whose slot is the surface's own bounds (the vibrant time
 * picker's dial ↔ input swap): crossfade on the effects token while the slot
 * follows on a non-overshooting fast-spatial spring, clipped to the slot.
 * [effectsContentTransform]'s expressive spatial spring overshoots and is
 * unclipped, which is right for an in-layout slot between fixed neighbours but
 * makes a dialog surface bounce past its resting height and lets the outgoing
 * body draw over the actions below it. Reduced motion snaps both.
 */
@Composable
internal fun dialogContentTransform(): ContentTransform {
    val effects = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    if (LocalReducedMotion.current) {
        return ContentTransform(
            targetContentEnter = fadeIn(snap<Float>()),
            initialContentExit = fadeOut(snap<Float>()),
            sizeTransform = SizeTransform(clip = true) { _, _ -> snap() },
        )
    }
    val spatial = spring<IntSize>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = DialogSizeStiffness,
    )
    return ContentTransform(
        targetContentEnter = fadeIn(effects),
        initialContentExit = fadeOut(effects),
        sizeTransform = SizeTransform(clip = true) { _, _ -> spatial },
    )
}

/** Expressive fast-spatial stiffness without its bounce: the dialog's own bounds follow this slot. */
private const val DialogSizeStiffness = 800f

/**
 * Icon action swap (DESIGN.md §3.5 "Icon action slots"): an icon-only action
 * that changes or appears in place fades on the effects token and scales
 * 0.8 → 1.0 on the fast spatial token, while the shared slot's size follows on
 * fast spatial, unclipped. The scale keeps a one-glyph change legible at the
 * same 48dp size; text and panel swaps stay on [effectsContentTransform]
 * without it. Reduced motion snaps the fade, the scale and the size.
 */
@Composable
internal fun iconContentTransform(): ContentTransform {
    val effects = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    if (LocalReducedMotion.current) {
        return ContentTransform(
            targetContentEnter = fadeIn(snap<Float>()) +
                scaleIn(snap<Float>(), initialScale = IconActionScale),
            initialContentExit = fadeOut(snap<Float>()) +
                scaleOut(snap<Float>(), targetScale = IconActionScale),
            sizeTransform = SizeTransform(clip = false) { _, _ -> snap() },
        )
    }
    val spatial = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    val size = MaterialTheme.motionScheme.fastSpatialSpec<IntSize>()
    return ContentTransform(
        targetContentEnter = fadeIn(effects) +
            scaleIn(spatial, initialScale = IconActionScale),
        initialContentExit = fadeOut(effects) +
            scaleOut(spatial, targetScale = IconActionScale),
        sizeTransform = SizeTransform(clip = false) { _, _ -> size },
    )
}

private const val IconActionScale = 0.8f

/**
 * Conditional icon slot (DESIGN.md §3.5 "Icon action slots"): an action that
 * appears or disappears beside a field or row keeps its slot in the layout and
 * lets that slot's size follow on fast spatial, so the neighbouring text field
 * and actions ride the change instead of jumping. [hidden] is the resting
 * content (none by default; pass the layout's own spacer when it had one).
 * The hidden side leaves the semantics tree immediately, even while its
 * outgoing pixels fade, so a disappearing clear/remove action is never a stale
 * TalkBack destination or test hit. Reduced motion snaps the whole swap.
 */
@Composable
internal fun ConditionalActionSlot(
    visible: Boolean,
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.CenterEnd,
    hidden: @Composable () -> Unit = {},
    content: @Composable () -> Unit,
) {
    val transform = iconContentTransform()
    AnimatedContent(
        targetState = visible,
        transitionSpec = { transform },
        contentAlignment = alignment,
        modifier = modifier.then(
            if (visible) Modifier else Modifier.clearAndSetSemantics {},
        ),
        label = "conditionalActionSlot",
    ) { shown ->
        if (shown) content() else hidden()
    }
}

/**
 * Constant-cell content swap alpha (DESIGN.md §3.5 "Content swap", constant
 * cell): the cell is always composed at its final size and position, so only
 * this alpha changes on the effects token — no slot ever grows and no sibling
 * ever shifts. Callers clear semantics and guard taps on the hidden side and
 * read the state inside `graphicsLayer`, so the alpha runs in the draw phase.
 * Reduced motion swaps alpha immediately.
 */
@Composable
internal fun persistentSwapAlpha(visible: Boolean): State<Float> {
    if (LocalReducedMotion.current) return rememberUpdatedState(if (visible) 1f else 0f)
    return animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "persistentSwapAlpha",
    )
}

/**
 * Floating-action reveal (DESIGN.md §3.5 "Jump-to-bottom action"): the chat's
 * jump-to-bottom action scales on the fast spatial token and fades on the
 * effects token, so it does not pop into the transcript's focal corner.
 * Reduced motion swaps it in place.
 */
@Composable
internal fun FloatingActionReveal(
    visible: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val reducedMotion = LocalReducedMotion.current
    val scheme = MaterialTheme.motionScheme
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = if (reducedMotion) EnterTransition.None else revealEnter(scheme),
        exit = if (reducedMotion) ExitTransition.None else revealExit(scheme),
    ) {
        content()
    }
}

/**
 * Selection toolbar reveal (DESIGN.md §3.5 "Selection toolbar"): the chat
 * selection toolbar scales 0.8 -> 1.0 on the fast spatial token and fades on
 * the effects token, reversing on dismiss; reduced motion swaps in place.
 * Unlike [FloatingActionReveal] this overload takes the transition state so
 * the caller can keep its popup mounted until the exit finishes.
 */
@Composable
internal fun SelectionToolbarReveal(
    visibleState: MutableTransitionState<Boolean>,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val reducedMotion = LocalReducedMotion.current
    val scheme = MaterialTheme.motionScheme
    AnimatedVisibility(
        visibleState = visibleState,
        modifier = modifier,
        enter = if (reducedMotion) EnterTransition.None else revealEnter(scheme),
        exit = if (reducedMotion) ExitTransition.None else revealExit(scheme),
    ) {
        content()
    }
}

private fun revealEnter(scheme: MotionScheme): EnterTransition =
    scaleIn(
        animationSpec = scheme.fastSpatialSpec<Float>(),
        initialScale = RevealScale,
    ) + fadeIn(animationSpec = scheme.fastEffectsSpec())

private fun revealExit(scheme: MotionScheme): ExitTransition =
    scaleOut(
        animationSpec = scheme.fastSpatialSpec<Float>(),
        targetScale = RevealScale,
    ) + fadeOut(animationSpec = scheme.fastEffectsSpec())

private const val RevealScale = 0.8f

/**
 * Press-compression ratio for the app's M3 Expressive button groups (DESIGN.md §3.5
 * "Button group press compression"): [ButtonGroupDefaults.ExpandedRatio] in the
 * normal mode. ButtonGroup's `Animatable` respects the animator scale only as a
 * duration scale, so at scale 0 a press would jump straight to its expanded and
 * compressed geometry. Reduced motion therefore neutralises the geometry with
 * `0f` - the pressed item expands by zero and its neighbours compress by zero,
 * leaving the group's bounds static throughout the press.
 */
@Composable
internal fun buttonGroupExpandedRatio(): Float =
    if (LocalReducedMotion.current) 0f else ButtonGroupDefaults.ExpandedRatio

/**
 * Text-field label motion (DESIGN.md §3.5 "Text-field label"): Material floats the
 * field's label on the theme's FastSpatial token, whose expressive spring (ζ = 0.6)
 * overshoots mid-float — and since Material sizes the field from the label's animated
 * line box, the overshoot carried the label past its resting place while the height
 * pin masked the reflow around the field. This is the supported per-hierarchy
 * override: MaterialTheme(motionScheme = …) re-tokenizes only FastSpatial to a tween
 * on M3's emphasized curve (no overshoot by construction), so the label float and the
 * indicator-thickness animation both take that tween, while the field's opacity and
 * colour animations keep the ambient scheme. The caller's height pin stays armed —
 * the tween still interpolates through fractional line-box heights between the two
 * label states. Reduced motion needs no branch of its own: at animator scale 0 the
 * label transition snaps before the pin is armed (user decision 2026-12-05 replacing
 * the default label spring).
 */
@Composable
internal fun FieldLabelMotion(content: @Composable () -> Unit) {
    val ambient = MaterialTheme.motionScheme
    val scheme = remember(ambient) { FieldLabelMotionScheme(ambient) }
    MaterialTheme(motionScheme = scheme, content = content)
}

/** Delegates every token to the ambient scheme except FastSpatial, which becomes the
 *  label tween — the one token the field's label float (and indicator thickness)
 *  consumes. */
@Immutable
private class FieldLabelMotionScheme(private val delegate: MotionScheme) : MotionScheme {
    @Suppress("UNCHECKED_CAST")
    private val fastSpatial = FieldLabelTweenSpec as FiniteAnimationSpec<Any>

    override fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> = delegate.defaultSpatialSpec()
    override fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> = fastSpatial as FiniteAnimationSpec<T>
    override fun <T> slowSpatialSpec(): FiniteAnimationSpec<T> = delegate.slowSpatialSpec()
    override fun <T> defaultEffectsSpec(): FiniteAnimationSpec<T> = delegate.defaultEffectsSpec()
    override fun <T> fastEffectsSpec(): FiniteAnimationSpec<T> = delegate.fastEffectsSpec()
    override fun <T> slowEffectsSpec(): FiniteAnimationSpec<T> = delegate.slowEffectsSpec()
}

/** M3 `MotionTokens` values restated (the tokens object is internal): 200 ms
 *  (`DurationShort4`) on the emphasized cubic (0.2, 0, 0, 1), which never
 *  overshoots by construction. */
private val EmphasizedCubic = CubicBezierEasing(0.2f, 0f, 0f, 1f)

private val FieldLabelTweenSpec: FiniteAnimationSpec<Float> = emphasizedTweenSpec()

/**
 * Cold-start splash ("Forest unfurl") — a user-specified surface (2026-12-24),
 * not an M3 token; values mirror the approved Stageshow demo
 * (`examples/frank-forest-unfurl`). Each leaf waits [LeafAngleDegrees] before
 * its seat, sweeps clockwise into place over [LeafMs], turning opaque and
 * sharpening; its private glow peaks at landing ([LeafLandFraction]) and fades
 * completely by the end of its lifecycle. Right (green) leaf first, then lime,
 * then cream. After [EntryTotalMs] the splash may exit with a surface-coloured
 * bloom from the mark's centre ([ExitTotalMs]); reduced motion shows the
 * settled mark and cuts.
 */
internal object SplashMotion {
    const val LeafMs = 1300f
    const val LeafLandFraction = 0.56f
    const val LeafAngleDegrees = 120f
    const val LeafMaxBlurUnits = 6f
    const val LeafFirstDelayMs = 40f
    const val LeafStaggerMs = 100f
    const val LeafCount = 3
    val LeafEase = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val GlowDecayEase = CubicBezierEasing(0f, 0f, 0.58f, 1f)

    /** Last leaf (cream) delay + its full lifecycle; the mark is fully still. */
    const val EntryTotalMs = LeafMs + LeafFirstDelayMs + LeafStaggerMs * (LeafCount - 1)

    const val MarkFadeOutMs = 140f
    const val BloomDelayMs = 20f
    const val BloomMs = 320f
    const val FadeMs = 160f
    const val ExitFadeStartMs = BloomDelayMs + BloomMs
    const val ExitTotalMs = ExitFadeStartMs + FadeMs
    val BloomEase = CubicBezierEasing(0.3f, 0f, 0.2f, 1f)
}
