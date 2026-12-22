@file:OptIn(ExperimentalSharedTransitionApi::class)

package app.frank.nav

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.scene.Scene
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import app.frank.ui.LocalReducedMotion
import kotlin.math.roundToInt

/**
 * The navigation motion vocabulary: timing and motion constants, transition
 * kinds and the pure classifier. Every number names its source; the sources were
 * verified in the 2026-11-16 predictive-back research pass and are restated per
 * constant.
 *
 * AOSP: frameworks/base activity transitions, 15-release..17-release (byte-identical).
 * Android: predictive back design, back-gesture progress curve. The preview itself
 * runs the timed pop transitions (user decision 2026-12-04); the former
 * fade-and-scale full-screen preview was retired along with its constants.
 * M3: md.sys.motion tokens; MDC: FadeThroughProvider.
 */
internal object NavMotionSpec {
    /** AOSP activity open/close duration; M3 motionDurationLong1 carries the same
     *  450 ms on the emphasized easing. */
    const val DURATION_MS = 450

    /** Timed hierarchy travel: incoming half-width, outgoing quarter-width, and
     *  a half-duration top-screen fade with no delay. Project decision, not M3. */
    const val HIERARCHICAL_FADE_MS = 225
    const val FORWARD_ENTER_FRACTION = 0.5f
    const val FORWARD_EXIT_FRACTION = 0.25f

    /** Android predictive back and MDC FadeThroughProvider split progress at
     *  0.35; on the 450 ms curve that is 158 ms out and 292 ms in. */
    const val FADE_THROUGH_THRESHOLD = 0.35f
    const val FADE_THROUGH_OUT_MS = 158
    const val FADE_THROUGH_IN_MS = 292

    /** Directional top-level tab travel: PixelPlayer's 380 ms pair at half the
     *  surface width, with a 190 ms opacity handoff. Project decision, not M3. */
    const val TAB_SWITCH_DURATION_MS = 380
    const val TAB_SWITCH_FADE_MS = 190
    const val TAB_SWITCH_SLIDE_FRACTION = 0.5f

    /** Energy-hero container pair: the incoming scene rises from 8% behind the
     *  reading plane while the outgoing one recedes by the same amount, so the pop
     *  retraces the push exactly. Project decision 2026-12-08 (not in M3). */
    const val HERO_SCENE_SCALE = 0.92f

    /** Reduced-motion replacement: fades only, short enough to read as instant
     *  feedback rather than a transition. Project decision (not in M3). */
    const val REDUCED_FADE_MS = 150
}

/**
 * M3 md.sys.motion.easing.emphasized as two cubic segments starting at (0, 0):
 * (control1, control2, endpoint) per segment. AOSP's fast_out_extra_slow_in is the
 * same curve, so navigation and the platform read identically.
 *
 * This two-segment path is the canonical Android token (MDC-Android's
 * motionEasingEmphasizedInterpolator). Compose Material 3's EasingEmphasized and
 * the web token are the single-cubic approximation cubic-bezier(0.2, 0, 0, 1):
 * do not "simplify" this constant to it.
 */
internal val EmphasizedSegments: List<CubicSegment> = listOf(
    CubicSegment(0.05f, 0f, 0.133333f, 0.06f, 0.166666f, 0.4f),
    CubicSegment(0.208333f, 0.82f, 0.25f, 1f, 1f, 1f),
)

/** Android 16 back-gesture progress mapping: PathInterpolator(0.1, 0.1, 0, 1). */
internal val BackGestureSegments: List<CubicSegment> = listOf(
    CubicSegment(0.1f, 0.1f, 0f, 1f, 1f, 1f),
)

/** One cubic bezier segment of an easing curve, from the previous endpoint. */
internal data class CubicSegment(
    val controlX1: Float,
    val controlY1: Float,
    val controlX2: Float,
    val controlY2: Float,
    val endX: Float,
    val endY: Float,
)

/** Marks the first-run wizard's entry: its completion is the app's top-level
 *  moment (fade through), not a hierarchical pop, even though it pops off the
 *  start tab's stack. */
internal const val ONBOARDING_METADATA_KEY = "app.frank.nav.onboarding"

internal val ONBOARDING_METADATA: Map<String, Any> = mapOf(ONBOARDING_METADATA_KEY to true)

/** What kind of motion a scene change calls for. */
internal enum class NavTransitionKind {
    /** A deeper screen arrives (push, up navigation). */
    FORWARD,

    /** The previous screen returns (pop). */
    BACKWARD,

    /** Peer content at the bar's level: tab switches, back to the start tab, the
     *  wizard's completion, deep links landing in another tab. */
    TOP_LEVEL,

    /** Same content, regrouped panes (window resize or fold): snap. */
    LAYOUT,

    /** Nothing to animate. */
    NONE,
}

/**
 * Classifies a scene change from the two scenes' entries and metadata alone, so it
 * runs in plain JVM tests without composition.
 *
 * Direction (FORWARD vs BACKWARD) is only derivable when scenes expose more than
 * their top entry (list-detail panes do; SinglePaneScene exposes one). NavDisplay
 * picks the spec by z-order and the forward and pop call sites each read their own
 * direction into the remaining hierarchical kinds, so the FORWARD default below is
 * never a misdirection in production.
 */
internal fun classifyNavTransition(
    initial: Scene<NavKey>,
    target: Scene<NavKey>,
): NavTransitionKind {
    // A tab change is top level even when both tabs show the same route. The
    // owner check must precede the equal-key and equal-top fast paths.
    val initialOwner = initial.tabOwner()
    val targetOwner = target.tabOwner()
    if (initialOwner != null && targetOwner != null && initialOwner != targetOwner) {
        return NavTransitionKind.TOP_LEVEL
    }

    // Same AnimatedSceneKey means AnimatedContent will not run at all.
    if (initial::class == target::class && initial.key == target.key) return NavTransitionKind.NONE

    // Pane regrouping keeps the stack's top entry; every real navigation moves it.
    // Covers the compact single-pane chat list growing a detail pane on resize.
    val initialTop = initial.entries.lastOrNull()?.contentKey
    val targetTop = target.entries.lastOrNull()?.contentKey
    if (initialTop == targetTop) return NavTransitionKind.LAYOUT

    if (initial.entries.any { it.metadata[ONBOARDING_METADATA_KEY] == true }) {
        return NavTransitionKind.TOP_LEVEL
    }

    val initialKeys = initial.entries.map { it.contentKey }
    val targetKeys = target.entries.map { it.contentKey }
    return when {
        initialKeys.size < targetKeys.size && initialKeys == targetKeys.take(initialKeys.size) ->
            NavTransitionKind.FORWARD
        targetKeys.size < initialKeys.size && targetKeys == initialKeys.take(targetKeys.size) ->
            NavTransitionKind.BACKWARD
        else -> NavTransitionKind.FORWARD
    }
}

private fun Scene<NavKey>.tabOwner(): NavKey? =
    entries.lastOrNull { it.metadata.containsKey(TAB_OWNER_METADATA_KEY) }
        ?.metadata?.get(TAB_OWNER_METADATA_KEY) as? NavKey

/** Direction of a peer tab change in [TOP_LEVEL_ROUTE_ORDER]. */
internal enum class TopLevelTravel {
    FORWARD,
    BACKWARD,

    /** No two distinct tab owners: onboarding completion and similar changes. */
    NONE,
}

internal fun topLevelTravel(
    initial: Scene<NavKey>,
    target: Scene<NavKey>,
): TopLevelTravel {
    val initialOwner = initial.tabOwner() ?: return TopLevelTravel.NONE
    val targetOwner = target.tabOwner() ?: return TopLevelTravel.NONE
    if (initialOwner == targetOwner) return TopLevelTravel.NONE
    val initialIndex = TOP_LEVEL_ROUTE_ORDER.indexOf(initialOwner)
    val targetIndex = TOP_LEVEL_ROUTE_ORDER.indexOf(targetOwner)
    if (initialIndex < 0 || targetIndex < 0) return TopLevelTravel.NONE
    return if (targetIndex > initialIndex) {
        TopLevelTravel.FORWARD
    } else {
        TopLevelTravel.BACKWARD
    }
}

/** M3 md.sys.motion.easing.emphasized, identical to AOSP's fast_out_extra_slow_in. */
internal val NavEmphasizedEasing: Easing = PiecewiseCubicEasing(EmphasizedSegments)

/** Android 16 back-gesture progress mapping: cubic-bezier(0.1, 0.1, 0, 1). */
internal val BackGestureEasing: Easing = PiecewiseCubicEasing(BackGestureSegments)

/**
 * A multi-segment cubic-bezier [Easing]: the same curve PathEasing would walk, as
 * plain math. PathEasing needs android.graphics.PathIterator, whose native buffer
 * the Robolectric sandbox cannot open on the test JDK; the emphasized curve's two
 * segments also have no single-cubic equivalent (Compose's CubicBezierEasing).
 * Both curves are x-monotone, which the bisection below relies on.
 */
internal class PiecewiseCubicEasing(segments: List<CubicSegment>) : Easing {

    private data class Point(val x: Float, val y: Float)

    private val curves = run {
        val list = ArrayList<List<Point>>(segments.size)
        var start = Point(0f, 0f)
        for (s in segments) {
            list.add(
                listOf(
                    start,
                    Point(s.controlX1, s.controlY1),
                    Point(s.controlX2, s.controlY2),
                    Point(s.endX, s.endY),
                )
            )
            start = Point(s.endX, s.endY)
        }
        list
    }

    override fun transform(fraction: Float): Float {
        if (fraction <= 0f) return 0f
        if (fraction >= 1f) return curves.last()[3].y
        val curve = curves.firstOrNull { c -> c[0].x <= fraction && fraction <= c[3].x }
            ?: curves.last()
        var lo = 0f
        var hi = 1f
        var t = 0.5f
        repeat(ITERATIONS) {
            if (bezier(curve, t).x < fraction) lo = t else hi = t
            t = (lo + hi) / 2f
        }
        return bezier(curve, t).y
    }

    private fun bezier(c: List<Point>, t: Float): Point {
        fun axis(pick: (Point) -> Float): Float {
            val u = 1 - t
            return u * u * u * pick(c[0]) +
                3 * u * u * t * pick(c[1]) +
                3 * u * t * t * pick(c[2]) +
                t * t * t * pick(c[3])
        }
        return Point(axis { it.x }, axis { it.y })
    }

    private companion object {
        const val ITERATIONS = 24
    }
}

/** Composition-provided motion flags, created once in [AppNav]. */
internal class NavMotion(val reducedMotion: Boolean)

/** Fraction of the surface width, sign preserved for Start/End and RTL. */
private fun scaledToFraction(fraction: Float): (Int) -> Int = { fullSlide ->
    (fullSlide * fraction).roundToInt()
}

private fun emphasizedSlide() =
    tween<IntOffset>(NavMotionSpec.DURATION_MS, easing = NavEmphasizedEasing)

/** Timed hierarchy fades from the first frame, on the same curve as the slide. */
private fun hierarchicalFade() = tween<Float>(
    NavMotionSpec.HIERARCHICAL_FADE_MS,
    easing = NavEmphasizedEasing,
)

private fun reducedFade() =
    tween<Float>(NavMotionSpec.REDUCED_FADE_MS, easing = LinearEasing)

private fun reducedTransform() =
    fadeIn(reducedFade()) togetherWith fadeOut(reducedFade())

/**
 * C1 forward: the pushed screen slides in over the top from half a surface width
 * and fades in from the first frame; the screen underneath parallaxes a quarter
 * width without fading. Both run 450 ms on the emphasized path.
 */
internal fun AnimatedContentTransitionScope<Scene<NavKey>>.forwardTransform(
    motion: NavMotion,
): ContentTransform {
    if (motion.reducedMotion) return reducedTransform()
    val enter = slideIntoContainer(
        SlideDirection.Start,
        emphasizedSlide(),
        scaledToFraction(NavMotionSpec.FORWARD_ENTER_FRACTION),
    ) + fadeIn(hierarchicalFade())
    val exit = slideOutOfContainer(
        SlideDirection.Start,
        emphasizedSlide(),
        scaledToFraction(NavMotionSpec.FORWARD_EXIT_FRACTION),
    )
    return enter togetherWith exit
}

/**
 * C1 backward: the previous screen returns from a quarter width at the start
 * while the popped screen leaves toward the end over half a width and fades out.
 * (NavDisplay assigns scene z-order itself: pop runs the incoming scene below the
 * outgoing one, so transforms here only choose enter/exit; a targetContentZIndex
 * set on the returned transform is discarded.)
 */
internal fun AnimatedContentTransitionScope<Scene<NavKey>>.backwardTransform(
    motion: NavMotion,
): ContentTransform {
    if (motion.reducedMotion) return reducedTransform()
    val enter = slideIntoContainer(
        SlideDirection.End,
        emphasizedSlide(),
        scaledToFraction(NavMotionSpec.FORWARD_EXIT_FRACTION),
    )
    val exit = slideOutOfContainer(
        SlideDirection.End,
        emphasizedSlide(),
        scaledToFraction(NavMotionSpec.FORWARD_ENTER_FRACTION),
    ) + fadeOut(hierarchicalFade())
    return enter togetherWith exit
}

/**
 * C2 top level: peer tab changes travel on the tab order with a 50% slide and a
 * 190 ms opacity handoff. Changes without two distinct tab owners, such as the
 * wizard completion, keep a strict 158 ms out then 292 ms in fade. The directional
 * values are a project decision inspired by PixelPlayer, not M3 top-level guidance.
 */
internal fun AnimatedContentTransitionScope<Scene<NavKey>>.topLevelTransform(
    motion: NavMotion,
): ContentTransform = when (topLevelTravel(initialState, targetState)) {
    TopLevelTravel.FORWARD -> directionalTopLevelTransform(motion, SlideDirection.Start)
    TopLevelTravel.BACKWARD -> directionalTopLevelTransform(motion, SlideDirection.End)
    TopLevelTravel.NONE -> fadeThroughTransform(motion)
}

private fun AnimatedContentTransitionScope<Scene<NavKey>>.directionalTopLevelTransform(
    motion: NavMotion,
    towards: SlideDirection,
): ContentTransform {
    if (motion.reducedMotion) return reducedTransform()
    val slide = tween<IntOffset>(
        NavMotionSpec.TAB_SWITCH_DURATION_MS,
        easing = NavEmphasizedEasing,
    )
    val fade = tween<Float>(
        NavMotionSpec.TAB_SWITCH_FADE_MS,
        easing = NavEmphasizedEasing,
    )
    val distance = scaledToFraction(NavMotionSpec.TAB_SWITCH_SLIDE_FRACTION)
    val enter = slideIntoContainer(towards, slide, distance) + fadeIn(fade)
    val exit = slideOutOfContainer(towards, slide, distance) + fadeOut(fade)
    return enter togetherWith exit
}

/** MDC's 0.35 split as a strict sequence: the outgoing fade finishes before the
 *  incoming one starts. Used only when there is no tab direction to carry the eye. */
internal fun AnimatedContentTransitionScope<Scene<NavKey>>.fadeThroughTransform(
    motion: NavMotion,
): ContentTransform {
    if (motion.reducedMotion) return reducedTransform()
    val enter = fadeIn(
        tween<Float>(
            NavMotionSpec.FADE_THROUGH_IN_MS,
            delayMillis = NavMotionSpec.FADE_THROUGH_OUT_MS,
            easing = NavEmphasizedEasing,
        )
    )
    val exit = fadeOut(
        tween<Float>(NavMotionSpec.FADE_THROUGH_OUT_MS, easing = NavEmphasizedEasing)
    )
    return enter togetherWith exit
}

/**
 * The energy-hero container pair (hub → Diary and back): no scene travels, the
 * hero's own bounds morph is the motion, so both scenes cross-fade and zoom on
 * the emphasized path. The incoming scene rises from [NavMotionSpec.HERO_SCENE_SCALE]
 * to full size while the outgoing one recedes to it, so a pop retraces the push
 * exactly and the open reads as stepping one level deeper rather than a flat
 * dissolve. The fades and the zoom span the full 450 ms window so the bounds
 * morph never outlives the scene transition, while the curve's early settle does
 * the reading: the outgoing scene is gone within ~150 ms and the incoming one
 * resolves while the hero still travels. The push dives in through the hero; the
 * pop — timed or gesture-driven — surfaces back into the hub (user decision
 * 2026-12-04, zoom added 2026-12-08).
 */
internal fun AnimatedContentTransitionScope<Scene<NavKey>>.energyHeroTransform(
    motion: NavMotion,
): ContentTransform {
    if (motion.reducedMotion) return reducedTransform()
    val sceneTween = tween<Float>(NavMotionSpec.DURATION_MS, easing = NavEmphasizedEasing)
    val enter = fadeIn(sceneTween) +
        scaleIn(sceneTween, initialScale = NavMotionSpec.HERO_SCENE_SCALE)
    val exit = fadeOut(sceneTween) +
        scaleOut(sceneTween, targetScale = NavMotionSpec.HERO_SCENE_SCALE)
    return enter togetherWith exit
}

/** Resize, fold and same-scene regrouping: jump cut. */
internal fun snapTransform(): ContentTransform =
    ContentTransform(EnterTransition.None, ExitTransition.None)

/** AppNav's SharedTransitionLayout scope, ambient so the hero pair can opt in
 *  without threading a scope parameter through every entry. Null outside AppNav
 *  (previews, screen tests): the hero modifier is a no-op there. */
internal val LocalNavSharedTransitionScope = staticCompositionLocalOf<SharedTransitionScope?> { null }

/** True while NavDisplay owns an in-progress predictive back gesture. */
internal val LocalNavPredictiveBackActive = compositionLocalOf { false }

/** Shared elements use the scene curve of the active navigation path. */
internal fun navSharedElementEasing(predictiveBack: Boolean): Easing =
    if (predictiveBack) BackGestureEasing else NavEmphasizedEasing

/** The one shared element pair: the Health hub's energy hero and the Diary's today
 *  panel carry as one element between the two scenes. */
internal const val ENERGY_HERO_KEY = "energyHero"

/** True when both scenes' top entries carry the hero-pair route marker: the
 *  change is the hub↔Diary container pair regardless of direction — the calling
 *  spec (forward or pop) already knows which leg it is. The pair rides entry
 *  metadata because Navigation 3's default contentKey is a derived string, not
 *  the route object. */
internal fun isEnergyHeroPair(initial: Scene<NavKey>, target: Scene<NavKey>): Boolean =
    initial.topEntryIsHeroRoute() && target.topEntryIsHeroRoute()

private fun Scene<NavKey>.topEntryIsHeroRoute(): Boolean =
    entries.lastOrNull()?.metadata?.get(ENERGY_HERO_ROUTE_METADATA_KEY) == true

/**
 * Marks one end of the energy-hero pair. [enabled] carries the Diary side's page
 * binding: only the today page may claim the key, and an unmatched element is a
 * no-op, so a hidden Diary panel simply runs the plain forward transition.
 */
@Composable
internal fun Modifier.energyHeroElement(enabled: Boolean = true): Modifier {
    if (!enabled || LocalReducedMotion.current) return this
    val scope = LocalNavSharedTransitionScope.current ?: return this
    val animatedScope = LocalNavAnimatedContentScope.current
    val easing = navSharedElementEasing(LocalNavPredictiveBackActive.current)
    return with(scope) {
        sharedElement(
            rememberSharedContentState(ENERGY_HERO_KEY),
            animatedVisibilityScope = animatedScope,
            // Match the scene curve: emphasized for timed navigation and the
            // back-gesture curve while predictive progress drives the scene.
            boundsTransform = { _, _ ->
                tween(NavMotionSpec.DURATION_MS, easing = easing)
            },
        )
    }
}
