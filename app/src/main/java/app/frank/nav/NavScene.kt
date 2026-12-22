package app.frank.nav

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuite
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteItem
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.scene.NavigationBackHandler
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.scene.rememberNavigationEventState
import androidx.navigation3.scene.rememberSceneState
import androidx.navigation3.ui.NavDisplay
import androidx.navigationevent.NavigationEventTransitionState
import app.frank.settings.NavLabelMode
import app.frank.ui.LocalReducedMotion
import kotlin.math.roundToInt

/**
 * The app-chrome suite and the scene display's content area. The suite belongs to
 * the three top-level roots, not to nested screens. One shared instance stays
 * outside the scene transition, so a tab switch animates its selection in place.
 * [NavigationSuiteItem] picks the Expressive item for the current type:
 * ShortNavigationBarItem (top icons on compact widths, start icons on short or
 * tabletop windows) or WideNavigationRailItem. Labels always render when present,
 * so the Appearance setting offers all labels or none (DESIGN.md §2.2).
 */
@Composable
internal fun NavSuite(
    destinations: List<TopLevelDestination>,
    navigationState: NavigationState,
    navigator: Navigator,
    navLabelMode: NavLabelMode,
    windowAdaptiveInfo: WindowAdaptiveInfo,
    content: @Composable () -> Unit,
) {
    val adaptiveSuiteType = remember(windowAdaptiveInfo) {
        NavigationSuiteScaffoldDefaults.navigationSuiteType(windowAdaptiveInfo)
    }
    val currentStack = navigationState.backStacks[navigationState.topLevelRoute]
    val showsSuite = navigationState.currentKey in DEFAULT_TOP_LEVEL_ROUTES &&
        currentStack?.size == 1

    NavSuiteOverlay(
        suiteType = adaptiveSuiteType,
        showsSuite = showsSuite,
        navigationSuite = { renderItems ->
            NavigationSuite(
                navigationSuiteType = adaptiveSuiteType,
                verticalArrangement = Arrangement.Center,
            ) {
                if (renderItems) {
                    destinations.forEach { destination ->
                        val selected =
                            navigationState.topLevelRoute == destination.route
                        NavigationSuiteItem(
                            navigationSuiteType = adaptiveSuiteType,
                            selected = selected,
                            onClick = { navigator.navigate(destination.route) },
                            icon = { DestinationIcon(destination, selected, navLabelMode) },
                            label = destination.label(navLabelMode),
                        )
                    }
                }
            }
        },
        content = content,
    )
}

/**
 * The suite as a pure overlay: the content area is always full-size and the bar
 * or rail draws on top of it, translating away on Material's own suite spring.
 * Suite visibility therefore has no layout consequence at all — no screen's
 * geometry ever changes mid-transition (user decision 2026-12-07, replacing the
 * 2026-12-03 scaffold snap). The scaffold's state-driven content slot resized
 * the outgoing root's scroll viewport while the scene slid over it, and the
 * scroll clamp on a bottom-pinned list visibly shifted the content and moved
 * the scroll position; the slot approach could never deliver that decision's
 * own "preserve root scroll" intent. With the overlay the scroll viewport is
 * constant for a screen's whole lifetime.
 *
 * The price of the overlay is paid once, statically: the tab roots reserve the
 * suite's footprint through [LocalNavSuiteReserve] (seeded with the component's
 * container tokens, corrected to the measured size after the first layout, so
 * font scales that grow the bar past 64dp still clear it). Reduced motion snaps
 * the translation, like every other navigation surface.
 */
@Composable
internal fun NavSuiteOverlay(
    suiteType: NavigationSuiteType,
    showsSuite: Boolean,
    navigationSuite: @Composable (renderItems: Boolean) -> Unit,
    content: @Composable () -> Unit,
) {
    val isBar = suiteType.isBar()
    // Seed the reserve with the container tokens plus the visual-bar insets, so
    // the roots reserve the right footprint from the first frame; the suite's
    // own measure corrects it right after (the seed can only undershoot at
    // accessibility font scales that grow items past the 64dp container, and
    // never while a transition is running).
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    // The suite's own insets are systemBarsForVisualComponents (internal to M3):
    // systemBars union displayCutout. Read the PHYSICAL start side — the rail
    // overlays the start edge, which is physical right under RTL.
    val visualBars = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val barsStartPx = if (layoutDirection == LayoutDirection.Rtl) {
        visualBars.getRight(density, layoutDirection)
    } else {
        visualBars.getLeft(density, layoutDirection)
    }
    val seed = remember(suiteType, density, layoutDirection) {
        if (isBar) {
            IntSize(
                width = 0,
                height = with(density) { NavSuiteBarHeight.roundToPx() } +
                    visualBars.getBottom(density),
            )
        } else {
            IntSize(
                width = with(density) { NavSuiteRailWidth.roundToPx() } + barsStartPx,
                height = 0,
            )
        }
    }
    val suiteSize = remember(suiteType) { mutableStateOf(seed) }
    val reserve = remember(suiteType) { SuiteReserveInsets(suiteSize, horizontal = !isBar) }

    // The suite's own spring (the navigationsuite component's private spec:
    // damping 0.9, stiffness 700). Over the overlay it no longer composes with
    // the scene slide into the old diagonal sweep — the slot no longer grows,
    // the slide alone carries the transition.
    val fraction = remember { Animatable(if (showsSuite) 1f else 0f) }
    val reducedMotion = LocalReducedMotion.current
    LaunchedEffect(showsSuite, reducedMotion) {
        val target = if (showsSuite) 1f else 0f
        if (reducedMotion || fraction.value == target) {
            fraction.snapTo(target)
        } else {
            fraction.animateTo(target, SuiteVisibilitySpring)
        }
    }

    // Keep the items while the suite could still be seen, then remove them so a
    // hidden suite leaves no TalkBack destinations behind. Derived, so the animated
    // fraction invalidates this composable only when the answer flips, not on every
    // frame of the show/hide.
    // A trivial two-read check on a fast-changing Animatable: computedStateOf
    // invalidates cheaper than derivedStateOf (no cached value to write back).
    val suiteInMotion by remember {
        computedStateOf { fraction.value > 0f || fraction.isRunning }
    }
    val renderItems = showsSuite || suiteInMotion

    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalNavSuiteReserve provides reserve) {
            content()
        }
        Box(
            Modifier
                .align(if (isBar) Alignment.BottomStart else Alignment.CenterStart)
                .onSizeChanged { suiteSize.value = it }
                .offset {
                    // Offset placement is direction-relative, so the rail slides
                    // off its start edge on RTL windows too.
                    val hidden = 1f - fraction.value
                    if (isBar) {
                        IntOffset(0, (suiteSize.value.height * hidden).roundToInt())
                    } else {
                        IntOffset(-(suiteSize.value.width * hidden).roundToInt(), 0)
                    }
                },
        ) {
            navigationSuite(renderItems)
        }
    }
}

/** The suite is a bottom bar for these types; everything else lays out at the start. */
private fun NavigationSuiteType.isBar(): Boolean =
    this == NavigationSuiteType.ShortNavigationBarCompact ||
        this == NavigationSuiteType.ShortNavigationBarMedium ||
        this == NavigationSuiteType.NavigationBar

/** The navigationsuite component's own visibility spring (damping 0.9, stiffness 700). */
private val SuiteVisibilitySpring = spring<Float>(
    dampingRatio = 0.9f,
    stiffness = 700f,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DestinationIcon(
    destination: TopLevelDestination,
    isSelected: Boolean,
    labelMode: NavLabelMode,
) {
    val icon: @Composable () -> Unit = {
        Icon(
            imageVector = ImageVector.vectorResource(
                id = if (isSelected) destination.filledIcon else destination.outlinedIcon
            ),
            // With a label present the item is named by its text; NONE has no text,
            // so the icon carries the destination name.
            contentDescription = if (labelMode == NavLabelMode.NONE) {
                stringResource(destination.labelRes)
            } else {
                null
            },
        )
    }
    if (labelMode != NavLabelMode.NONE) {
        icon()
        return
    }
    // Pointer devices need the hidden label on hover (DESIGN.md §2.2). The tooltip
    // wraps only the icon, so the item's own click target stays untouched.
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(
            TooltipAnchorPosition.Above
        ),
        tooltip = { PlainTooltip { Text(stringResource(destination.labelRes)) } },
        state = rememberTooltipState(),
    ) {
        icon()
    }
}

/** Null hides the whole label from layout and accessibility (NONE). Otherwise the
 *  item shows it; Expressive navigation items always render a label when present. */
@Composable
private fun TopLevelDestination.label(labelMode: NavLabelMode): (@Composable () -> Unit)? =
    if (labelMode == NavLabelMode.NONE) {
        null
    } else {
        { Text(stringResource(labelRes)) }
    }

/** NavDisplay plus the classifier-dispatched Material transitions. The low-level
 *  overload keeps the predictive-back state in this composable so shared elements
 *  can follow the active scene curve. */
@Composable
internal fun SceneNavDisplay(
    navigationState: NavigationState,
    entryProvider: (NavKey) -> NavEntry<NavKey>,
    onBack: () -> Unit,
    sceneStrategies: List<SceneStrategy<NavKey>>,
    sharedScope: SharedTransitionScope,
    motion: NavMotion,
) {
    val sceneState = rememberSceneState(
        entries = rememberNavEntries(navigationState, entryProvider),
        sceneStrategies = sceneStrategies,
        sceneDecoratorStrategies = emptyList(),
        sharedTransitionScope = sharedScope,
        onBack = onBack,
    )
    val navigationEventState = rememberNavigationEventState(sceneState)
    NavigationBackHandler(
        sceneState = sceneState,
        state = navigationEventState,
        onBackCompleted = onBack,
    )
    val predictiveBack = navigationEventState.transitionState is
        NavigationEventTransitionState.InProgress

    CompositionLocalProvider(LocalNavPredictiveBackActive provides predictiveBack) {
        // One pop contract, two entry points: the timed pop and the predictive
        // gesture run the same lambda, so the swipe preview shows the transition
        // the back button runs — slide pair, peer tab travel or the hero surface
        // (user decision 2026-12-04). NavDisplay drives it by gesture progress;
        // commit continues the tweens and cancel retraces. The contract is
        // edge-agnostic: the pop pair reads the same from either swipe edge.
        val popSpec: AnimatedContentTransitionScope<Scene<NavKey>>.() -> ContentTransform = {
            when (classifyNavTransition(initialState, targetState)) {
                NavTransitionKind.TOP_LEVEL -> topLevelTransform(motion)
                NavTransitionKind.LAYOUT, NavTransitionKind.NONE -> snapTransform()
                else -> if (isEnergyHeroPair(initialState, targetState)) {
                    energyHeroTransform(motion)
                } else {
                    backwardTransform(motion)
                }
            }
        }
        NavDisplay(
            sceneState = sceneState,
            navigationEventState = navigationEventState,
            transitionSpec = {
                when (classifyNavTransition(initialState, targetState)) {
                    NavTransitionKind.TOP_LEVEL -> topLevelTransform(motion)
                    NavTransitionKind.LAYOUT, NavTransitionKind.NONE -> snapTransform()
                    else -> if (isEnergyHeroPair(initialState, targetState)) {
                        energyHeroTransform(motion)
                    } else {
                        forwardTransform(motion)
                    }
                }
            },
            popTransitionSpec = popSpec,
            predictivePopTransitionSpec = { popSpec() },
        )
    }
}
