package app.frank.nav

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirective
import androidx.compose.material3.adaptive.navigation3.rememberListDetailSceneStrategy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.scene.SinglePaneSceneStrategy
import app.frank.App
import app.frank.chat.ChatScreenDeps
import app.frank.chatvm.ChatListDeps
import app.frank.chatvm.dropEmptyChatOnLeave
import app.frank.onboarding.OnboardingPrefs
import app.frank.settings.NavLabelMode
import app.frank.settings.StartDestination
import app.frank.settings.UiPrefs
import app.frank.ui.LocalReducedMotion
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toPersistentSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Deps seam for [AppNav], following the screen-deps convention: production resolves
 *  through [AppNavDeps.fromGraph], tests and previews build it by hand. */
data class AppNavDeps(
    val chatListDeps: ChatListDeps,
    val chatScreenDeps: ChatScreenDeps,
    val onboardingDone: StateFlow<Boolean>,
    val uiPrefs: UiPrefs? = null,
    /** Persists the AI features master switch and runs its side effects; the
     *  production wiring lives in [fromGraph]. */
    val onSetAiFeaturesEnabled: ((Boolean) -> Unit)? = null,
    /** Process-lifetime scope for work that must outlive an activity recreation
     *  (the empty-chat cleanup). Robolectric's test application swaps the real one. */
    val cleanupScope: CoroutineScope = App.appScope,
) {
    companion object {
        fun fromGraph(): AppNavDeps = AppNavDeps(
            chatListDeps = App.graph.chatListDeps,
            chatScreenDeps = App.graph.chatScreenDeps,
            onboardingDone = OnboardingPrefs.isDone,
            uiPrefs = App.graph.uiPrefs,
            onSetAiFeaturesEnabled = { enabled ->
                App.graph.uiPrefs.setAiFeaturesEnabled(enabled)
                applyAiFeaturesSwitchEffects(
                    enabled = enabled,
                    providerIds = App.graph.registry.connections.value.map { it.first.id },
                    cancelRuns = { App.graph.chatListDeps.runManager?.dropAll() },
                    refresh = { id -> App.appScope.launch { App.graph.registry.refresh(id) } },
                )
            },
        )
    }
}

/** Applies the side effects of the AI features master switch: cancels live
 *  chat runs when it turns off, and revalidates provider connections when it
 *  turns back on (AI may have started the process switched off, so the
 *  one-time auto connector skipped its provider refresh). */
internal fun applyAiFeaturesSwitchEffects(
    enabled: Boolean,
    providerIds: List<String>,
    cancelRuns: () -> Unit,
    refresh: (String) -> Unit,
) {
    if (enabled) {
        providerIds.forEach(refresh)
    } else {
        cancelRuns()
    }
}

@OptIn(ExperimentalMaterial3AdaptiveApi::class, ExperimentalSharedTransitionApi::class)
@Composable
fun AppNav(
    modifier: Modifier = Modifier,
    // Deps seam, like every screen: tests and previews build it by hand instead of
    // reaching into the mutable App.graph.
    deps: AppNavDeps = AppNavDeps.fromGraph(),
) {
    // Seeded at startup (OnboardingPrefs.seed): no blocking DataStore read inside
    // composition on every activity recreation.
    val onboardingDone by deps.onboardingDone.collectAsStateWithLifecycle()
    val needsOnboarding = !onboardingDone

    val uiPrefs = deps.uiPrefs
    val startDestination = if (uiPrefs != null) {
        val v by uiPrefs.startDestination.collectAsStateWithLifecycle()
        v
    } else {
        StartDestination.HEALTH
    }
    val navLabelMode = if (uiPrefs != null) {
        val v by uiPrefs.navLabels.collectAsStateWithLifecycle()
        v
    } else {
        NavLabelMode.ALL
    }
    val aiFeaturesEnabled = if (uiPrefs != null) {
        val v by uiPrefs.aiFeaturesEnabled.collectAsStateWithLifecycle()
        v
    } else {
        true
    }

    val destinations = if (aiFeaturesEnabled) {
        TOP_LEVEL_DESTINATIONS
    } else {
        TOP_LEVEL_DESTINATIONS.filterNot { it.route == ChatListRoute }
    }
    val topLevelRoutes = remember { DEFAULT_TOP_LEVEL_ROUTES.toPersistentSet() }
    val availableRoutes = remember(topLevelRoutes, aiFeaturesEnabled) {
        if (aiFeaturesEnabled) {
            topLevelRoutes
        } else {
            topLevelRoutes.filterNot { it == ChatListRoute }.toPersistentSet()
        }
    }

    val startRoute = remember(startDestination) {
        when (startDestination) {
            StartDestination.HEALTH -> HealthRoute
            StartDestination.CHATS -> ChatListRoute
        }
    }

    val extraStartKeys = remember(needsOnboarding) {
        if (needsOnboarding) listOf(OnboardingRoute) else emptyList()
    }

    val navigationState = rememberNavigationState(
        startRoute = startRoute,
        topLevelRoutes = topLevelRoutes,
        extraStartKeys = extraStartKeys.toImmutableList(),
        availableRoutes = availableRoutes,
    )
    // The cleanup runs on the process scope, not the composition scope: an empty
    // chat must still be dropped when the pop is immediately followed by a
    // configuration change (the composition is cancelled then).
    val cleanupScope = deps.cleanupScope
    val onChatLeft: (String) -> Unit = remember(deps.chatListDeps, cleanupScope) {
        { id -> dropEmptyChatOnLeave(deps.chatListDeps, cleanupScope, id) }
    }
    val navigator = remember(navigationState, onChatLeft) {
        Navigator(navigationState, onChatRoutePopped = onChatLeft)
    }
    val latestNavigator by rememberUpdatedState(navigator)

    LaunchedEffect(aiFeaturesEnabled) {
        if (!aiFeaturesEnabled && navigationState.topLevelRoute == ChatListRoute) {
            navigator.navigate(HealthRoute)
        }
    }

    LaunchedEffect(aiFeaturesEnabled) {
        // One zero-replay channel. The branch subscribes FIRST (an
        // UNDISPATCHED child runs to its first suspension, i.e. the subscription is
        // live), then drains the pending slot: a submit landing in the drain→subscribe
        // gap would be lost by the zero-replay flow. Delivery today relies on every
        // submitter running on Main — this no longer has to.
        fun deliver(target: AppDeepLinks.Target) {
            if (aiFeaturesEnabled || !AppDeepLinks.isAiOnly(target)) {
                AppDeepLinks.navigate(latestNavigator, target)
            } else {
                // The target only exists with AI on: land on Health rather than
                // silently ignoring a tapped link or notification action.
                AppDeepLinks.navigate(latestNavigator, AppDeepLinks.Target.Health)
            }
        }
        launch {
            coroutineScope {
                val live = launch(start = CoroutineStart.UNDISPATCHED) {
                    AppDeepLinks.requests.collect { target ->
                        AppDeepLinks.consumePending()
                        deliver(target)
                    }
                }
                AppDeepLinks.consumePending()?.let(::deliver)
                live.join()
            }
        }
    }

    val onboardingActive = navigationState.currentKey == OnboardingRoute

    val windowAdaptiveInfo = currentWindowAdaptiveInfoV2()
    val directive = remember(windowAdaptiveInfo) {
        // M3's expanded list-detail directive carries the 24dp pane spacer; keep it.
        calculatePaneScaffoldDirective(windowAdaptiveInfo)
    }
    val listDetailStrategy = rememberListDetailSceneStrategy<NavKey>(directive = directive)

    // The entry callbacks read the navigator through this State: the scene machinery can
    // cache decorated entries, and a plain capture would keep a navigator from the
    // composition that built them (stale after [rememberNavigationState] re-keys).
    val currentNavigator = rememberUpdatedState(navigator)
    val entryProvider = appEntryProvider(deps, currentNavigator, navigationState)

    val reducedMotion = LocalReducedMotion.current

    val sceneStrategies = remember(listDetailStrategy) {
        listOf(
            ownerAwareSceneStrategy(listDetailStrategy),
            ownerAwareSceneStrategy(SinglePaneSceneStrategy()),
        )
    }

    val motion = remember(reducedMotion) { NavMotion(reducedMotion) }

    // Resolved in composition: onBack is a plain callback, not composable scope.
    val activity = LocalActivity.current
    val handleBack: () -> Unit = {
        if (onboardingActive) {
            // NavDisplay's own handler sees a non-empty previousEntries under the
            // wizard (its root sits on the start tab's stack), but the wizard's
            // two in-screen back handlers always outrank it: the first screen
            // finishes the activity, later steps step back. This branch is the
            // programmatic fallback for the same contract: letting the activity
            // finish keeps incomplete onboarding re-showing on the next launch,
            // and never pops the wizard entry itself.
            activity?.finish()
        } else {
            navigator.goBack()
        }
    }

    SharedTransitionLayout(modifier = modifier) {
        val sharedScope = this
        CompositionLocalProvider(
            LocalNavSharedTransitionScope provides sharedScope,
            LocalTopLevelReselect provides navigationState.reselect,
        ) {
            NavSuite(
                destinations = destinations,
                navigationState = navigationState,
                navigator = navigator,
                navLabelMode = navLabelMode,
                windowAdaptiveInfo = windowAdaptiveInfo,
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .clipToBounds()
                        .background(MaterialTheme.colorScheme.background)
                ) {
                    SceneNavDisplay(
                        navigationState = navigationState,
                        entryProvider = entryProvider,
                        onBack = handleBack,
                        sceneStrategies = sceneStrategies,
                        sharedScope = sharedScope,
                        motion = motion,
                    )
                }
            }
        }
    }
}
