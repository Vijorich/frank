package app.frank.nav

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey

class Navigator(
    val state: NavigationState,
    private val onChatRoutePopped: (String) -> Unit = {},
) {

    private var pendingOpenChatId: String? by state.pendingOpenChat

    /** Deep link parked while the wizard owns the screen; [completeOnboarding] replays it. */
    private var pendingLandRoute: NavKey? by state.pendingLandRoute

    /** The first-run wizard owns the screen until it is finished: deep links,
     *  widgets and tab switches must not yank the user out of it mid-run. */
    private fun onboardingActive(): Boolean =
        state.backStacks[state.startRoute]?.any { it is OnboardingRoute } == true

    fun openChat(chatId: String) {
        if (onboardingActive()) {
            pendingOpenChatId = chatId
            return
        }
        val stack = state.backStacks[ChatListRoute] ?: return
        state.topLevelRoute = ChatListRoute
        stack.removeAll { it is ChatRoute && it.id == chatId }
        stack.add(ChatRoute(chatId))
    }

    /** A top-level root that is currently unavailable (the chats tab with AI
     *  features off) is neither a tab switch nor a pushable route. */
    private fun rootUnavailable(route: NavKey): Boolean =
        route in TOP_LEVEL_ROUTE_ORDER && route !in state.backStacks

    fun navigate(route: NavKey) {
        if (onboardingActive()) return
        if (rootUnavailable(route)) return
        if (route in state.backStacks.keys) {
            val stack = state.backStacks[route] ?: return
            // Re-tap of the active root is not a tab switch: keep the screen and
            // scroll it back to the top (M3 navigation bar).
            val reselect = state.topLevelRoute == route && stack.size == 1
            popStackToRoot(stack)
            state.topLevelRoute = route
            if (reselect) state.reselect.tryEmit(Unit)
        } else {
            val stack = state.backStacks[state.topLevelRoute] ?: return
            if (stack.lastOrNull() == route) return
            stack.removeAll { it == route }
            stack.add(route)
        }
    }

    fun land(route: NavKey) {
        if (onboardingActive()) {
            // Park it instead of dropping it: the requested screen must come up once
            // the wizard finishes, not the chat list.
            pendingLandRoute = route
            return
        }
        if (rootUnavailable(route)) return
        if (route in state.backStacks.keys) {
            popStackToRoot(state.backStacks[route] ?: return)
            state.topLevelRoute = route
            return
        }
        val home = homeTabOf(route) ?: state.topLevelRoute
        val stack = state.backStacks[home] ?: return
        popStackToRoot(stack)
        stack.add(route)
        state.topLevelRoute = home
    }

    private fun homeTabOf(route: NavKey): NavKey? = when {
        // The diary pushes onto Health: it has no tab of its own.
        route is NutritionRoute -> HealthRoute
        route is ProvidersListRoute ||
            route is ModelsPickerRoute ||
            route is AddProviderRoute ||
            route is ProviderDetailRoute ||
            route is PersonasRoute ||
            route is PersonaEditRoute ||
            route is AppearanceRoute ||
            route is CoachRoute ||
            route is CoachMemoryRoute ||
            route is AboutRoute ||
            route is PrivacyPolicyRoute ||
            route is TermsRoute ||
            route is DiaryDataRoute ||
            route is BackupRoute ||
            route is RemindersRoute -> SettingsRoute

        route is ProfileDetailRoute ||
            route is GoalsRoute ||
            route is AnalyticsRoute ||
            route is MeasurementsRoute ||
            route is HealthConnectRoute ||
            route is MenuPlanRoute ||
            route is ShoppingListRoute ||
            route is RecipesRoute ||
            route is RecipeDetailRoute -> HealthRoute

        else -> null
    }

    private fun popStackToRoot(stack: NavBackStack<NavKey>) {
        val root = stack.firstOrNull() ?: return
        val removed = stack.filter { it != root }
        if (removed.isEmpty()) return
        stack.removeAll { it != root }
        removed.filterIsInstance<ChatRoute>().forEach { onChatRoutePopped(it.id) }
    }

    fun goBack() {
        val currentStack = state.backStacks[state.topLevelRoute]
            ?: error("Stack for ${state.topLevelRoute} not found")
        val currentRoute = currentStack.lastOrNull() ?: return

        if (currentRoute == state.topLevelRoute) {
            state.topLevelRoute = state.startRoute
        } else {
            val removed = currentStack.removeLastOrNull()
            if (removed is ChatRoute) onChatRoutePopped(removed.id)
        }
    }

    fun completeOnboarding() {
        state.backStacks[state.startRoute]?.remove(OnboardingRoute)
        state.topLevelRoute = state.startRoute
        pendingLandRoute?.let { route ->
            pendingLandRoute = null
            land(route)
        }
        pendingOpenChatId?.let { id ->
            pendingOpenChatId = null
            openChat(id)
        }
    }
}
