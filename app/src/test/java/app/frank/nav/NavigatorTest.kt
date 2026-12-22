package app.frank.nav

import androidx.compose.runtime.mutableStateOf
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import app.frank.providers.ConnectionsSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigatorTest {

    private fun state(withOnboarding: Boolean = false): NavigationState {
        val startStack = if (withOnboarding) {
            NavBackStack(ChatListRoute, OnboardingRoute)
        } else {
            NavBackStack<NavKey>(ChatListRoute)
        }
        return NavigationState(
            startRoute = ChatListRoute,
            topLevelRoute = mutableStateOf(ChatListRoute),
            backStacks = mapOf(
                ChatListRoute to startStack,
                HealthRoute to NavBackStack(HealthRoute),
                SettingsRoute to NavBackStack(SettingsRoute),
            ),
        )
    }

    @Test
    fun `in app navigation pushes onto the current tab stack`() {
        val s = state()
        val nav = Navigator(s)
        nav.navigate(ChatRoute("c1"))
        nav.navigate(ChatRoute("c2"))
        assertEquals(ChatListRoute, s.topLevelRoute)
        assertEquals(
            listOf(ChatListRoute, ChatRoute("c1"), ChatRoute("c2")),
            s.backStacks[ChatListRoute]!!.toList(),
        )
    }

    @Test
    fun `navigation moves an existing route to top without duplicate keys`() {
        val s = state()
        val nav = Navigator(s)
        nav.navigate(ChatRoute("c1"))
        nav.navigate(ChatRoute("c2"))
        nav.navigate(ChatRoute("c1"))
        assertEquals(
            listOf(ChatListRoute, ChatRoute("c2"), ChatRoute("c1")),
            s.backStacks[ChatListRoute]!!.toList(),
        )
        nav.navigate(ChatRoute("c1"))
        assertEquals(
            listOf(ChatListRoute, ChatRoute("c2"), ChatRoute("c1")),
            s.backStacks[ChatListRoute]!!.toList(),
        )
    }

    @Test
    fun `in app connections navigation from settings stays on settings`() {
        val s = state()
        val nav = Navigator(s)
        nav.navigate(SettingsRoute)
        nav.navigate(PersonasRoute)
        nav.navigate(PersonaEditRoute(null))
        assertEquals(SettingsRoute, s.topLevelRoute)
        assertEquals(
            listOf(SettingsRoute, PersonasRoute, PersonaEditRoute(null)),
            s.backStacks[SettingsRoute]!!.toList(),
        )
    }

    @Test
    fun `appearance route lands on the settings tab`() {
        val s = state()
        val nav = Navigator(s)
        nav.navigate(SettingsRoute)
        nav.land(AppearanceRoute)
        assertEquals(SettingsRoute, s.topLevelRoute)
        assertEquals(
            listOf(SettingsRoute, AppearanceRoute),
            s.backStacks[SettingsRoute]!!.toList(),
        )
    }

    @Test
    fun `appearance route pushes from settings and pops back`() {
        val s = state()
        val nav = Navigator(s)
        nav.navigate(SettingsRoute)
        nav.navigate(AppearanceRoute)
        assertEquals(
            listOf(SettingsRoute, AppearanceRoute),
            s.backStacks[SettingsRoute]!!.toList(),
        )
        nav.goBack()
        assertEquals(SettingsRoute, s.currentKey)
    }

    @Test
    fun `back from an in app push returns to the origin screen`() {
        val s = state()
        val nav = Navigator(s)
        nav.navigate(ChatRoute("c1"))
        nav.navigate(ChatRoute("c2"))
        nav.goBack()
        assertEquals(ChatRoute("c1"), s.currentKey)
        assertEquals(ChatListRoute, s.topLevelRoute)
    }

    @Test
    fun `open chat defers while onboarding active`() {
        val s = state(withOnboarding = true)
        val nav = Navigator(s)
        nav.openChat("abc")
        assertEquals(OnboardingRoute, s.currentKey)
        assertEquals(listOf(ChatListRoute, OnboardingRoute), s.backStacks[ChatListRoute]!!.toList())
        nav.completeOnboarding()
        assertEquals(ChatListRoute, s.topLevelRoute)
        assertEquals(ChatRoute("abc"), s.currentKey)
    }

    @Test
    fun `open chat pushes directly when onboarding done`() {
        val s = state()
        val nav = Navigator(s)
        nav.openChat("abc")
        assertEquals(ChatRoute("abc"), s.currentKey)
        nav.openChat("abc")
        assertEquals(
            listOf(ChatListRoute, ChatRoute("abc")),
            s.backStacks[ChatListRoute]!!.toList()
        )
    }

    @Test
    fun `navigate ignores while onboarding active`() {
        val s = state(withOnboarding = true)
        val nav = Navigator(s)
        nav.navigate(ChatRoute("c1"))
        nav.navigate(SettingsRoute)
        nav.navigate(ChatListRoute)
        assertEquals(OnboardingRoute, s.currentKey)
        assertEquals(ChatListRoute, s.topLevelRoute)
        assertEquals(listOf(ChatListRoute, OnboardingRoute), s.backStacks[ChatListRoute]!!.toList())
    }

    @Test
    fun `deep link parked while onboarding active replays on completion`() {
        val s = state(withOnboarding = true)
        val nav = Navigator(s)
        AppDeepLinks.navigate(nav, AppDeepLinks.Target.Weight)
        AppDeepLinks.navigate(nav, AppDeepLinks.Target.Settings)
        // The wizard owns the screen; the target is parked, not dropped.
        assertEquals(OnboardingRoute, s.currentKey)
        assertEquals(ChatListRoute, s.topLevelRoute)
        assertEquals(listOf(HealthRoute), s.backStacks[HealthRoute]!!.toList())

        nav.completeOnboarding()
        // Last target wins, mirroring a burst of chat opens arriving mid-wizard.
        assertEquals(SettingsRoute, s.topLevelRoute)
        assertEquals(SettingsRoute, s.currentKey)
    }

    @Test
    fun `deep link to a pushed route replays onto its owning tab`() {
        val s = state(withOnboarding = true)
        val nav = Navigator(s)
        AppDeepLinks.navigate(nav, AppDeepLinks.Target.Weight)
        nav.completeOnboarding()
        assertEquals(HealthRoute, s.topLevelRoute)
        assertEquals(MeasurementsRoute(autoAdd = true), s.currentKey)
    }

    @Test
    fun `back from pushed chat pops to chat list`() {
        val s = state()
        val nav = Navigator(s)
        nav.navigate(ChatRoute("c1"))
        nav.goBack()
        assertEquals(ChatListRoute, s.currentKey)
        assertEquals(ChatListRoute, s.topLevelRoute)
    }

    @Test
    fun `go back pops chat route and notifies listener`() {
        val s = state()
        val popped = mutableListOf<String>()
        val nav = Navigator(s, onChatRoutePopped = { popped += it })
        nav.navigate(ChatRoute("c1"))
        nav.goBack()
        assertEquals(listOf("c1"), popped)
        assertEquals(ChatListRoute, s.currentKey)
    }

    @Test
    fun `go back from non chat screen does not notify chat listener`() {
        val s = state()
        val popped = mutableListOf<String>()
        val nav = Navigator(s, onChatRoutePopped = { popped += it })
        nav.navigate(SettingsRoute)
        nav.navigate(PersonasRoute)
        nav.goBack()
        assertTrue(popped.isEmpty())
        assertEquals(SettingsRoute, s.currentKey)
    }

    @Test
    fun `top level switch resets target stack to root`() {
        val s = state()
        val nav = Navigator(s)
        nav.navigate(ChatRoute("c1"))
        nav.navigate(SettingsRoute)
        assertEquals(SettingsRoute, s.topLevelRoute)
        nav.navigate(ChatListRoute)
        assertEquals(listOf(ChatListRoute), s.backStacks[ChatListRoute]!!.toList())
        assertEquals(ChatListRoute, s.currentKey)
    }

    @Test
    fun `navigate to tab pops its stack back to root`() {
        val s = state()
        val nav = Navigator(s)
        nav.navigate(HealthRoute)
        nav.navigate(MeasurementsRoute())
        nav.navigate(SettingsRoute)
        assertEquals(SettingsRoute, s.currentKey)
        nav.navigate(HealthRoute)
        assertEquals(HealthRoute, s.currentKey)
        assertEquals(listOf(HealthRoute), s.backStacks[HealthRoute]!!.toList())
    }

    @Test
    fun `models picker closes only when opened from chat`() {
        var backs = 0
        // Settings and deep links use the default: stay on the models screen.
        ModelsPickerRoute().onModelPicked { backs++ }
        assertEquals(0, backs)
        ModelsPickerRoute(closeOnPick = true).onModelPicked { backs++ }
        assertEquals(1, backs)
    }

    @Test
    fun `resetting chat tab notifies listener for popped chats`() {
        val s = state()
        val popped = mutableListOf<String>()
        val nav = Navigator(s, onChatRoutePopped = { popped += it })
        nav.navigate(ChatRoute("c1"))
        nav.navigate(SettingsRoute)
        nav.navigate(ChatListRoute)
        assertEquals(listOf("c1"), popped)
        assertEquals(ChatListRoute, s.currentKey)
    }

    @Test
    fun `deep link lands on its owning tab and pops that stack to root`() {
        val s = state()
        val nav = Navigator(s)
        nav.navigate(SettingsRoute)
        nav.navigate(PersonasRoute)
        AppDeepLinks.navigate(nav, AppDeepLinks.Target.Connections(ConnectionsSection.PROVIDERS))
        assertEquals(SettingsRoute, s.topLevelRoute)
        assertEquals(
            listOf(SettingsRoute, ProvidersListRoute),
            s.backStacks[SettingsRoute]!!.toList(),
        )
    }

    @Test
    fun `health screens land on the health tab`() {
        val s = state()
        val nav = Navigator(s)
        nav.navigate(ChatRoute("c1"))
        AppDeepLinks.navigate(nav, AppDeepLinks.Target.Goals)
        assertEquals(HealthRoute, s.topLevelRoute)
        assertEquals(listOf(HealthRoute, GoalsRoute), s.backStacks[HealthRoute]!!.toList())
        AppDeepLinks.navigate(nav, AppDeepLinks.Target.Analytics)
        assertEquals(
            listOf(HealthRoute, AnalyticsRoute),
            s.backStacks[HealthRoute]!!.toList(),
        )
    }

    @Test
    fun `deep link to settings on fresh stack shows settings`() {
        val s = state()
        val nav = Navigator(s)
        AppDeepLinks.navigate(nav, AppDeepLinks.Target.Settings)
        assertEquals(SettingsRoute, s.topLevelRoute)
        assertEquals(SettingsRoute, s.currentKey)
        assertEquals(listOf(SettingsRoute), s.backStacks[SettingsRoute]!!.toList())
    }

    @Test
    fun `app deep link resolve validates paths`() {
        assertEquals(AppDeepLinks.Target.Settings, AppDeepLinks.resolve("/settings"))
        assertEquals(AppDeepLinks.Target.Personas, AppDeepLinks.resolve("/personas"))
        assertEquals(
            AppDeepLinks.Target.Connections(ConnectionsSection.PROVIDERS),
            AppDeepLinks.resolve("/providers"),
        )
        assertEquals(
            AppDeepLinks.Target.Connections(ConnectionsSection.MODELS),
            AppDeepLinks.resolve("/models"),
        )
        assertEquals(AppDeepLinks.Target.Health, AppDeepLinks.resolve("/health"))
        assertEquals(AppDeepLinks.Target.HealthConnect, AppDeepLinks.resolve("/healthconnect"))
        assertEquals(AppDeepLinks.Target.Nutrition, AppDeepLinks.resolve("/nutrition"))
        assertEquals(AppDeepLinks.Target.Water, AppDeepLinks.resolve("/water"))
        assertEquals(AppDeepLinks.Target.Meal, AppDeepLinks.resolve("/meal"))
        assertEquals(AppDeepLinks.Target.Goals, AppDeepLinks.resolve("/goals"))
        assertEquals(AppDeepLinks.Target.Analytics, AppDeepLinks.resolve("/analytics"))
        assertEquals(AppDeepLinks.Target.Measurements, AppDeepLinks.resolve("/measurements"))
        assertEquals(AppDeepLinks.Target.Reminders, AppDeepLinks.resolve("/reminders"))
        assertEquals(AppDeepLinks.Target.Weight, AppDeepLinks.resolve("/weight"))
        assertEquals(AppDeepLinks.Target.ChatList(), AppDeepLinks.resolve("/chats"))
        assertEquals(null, AppDeepLinks.resolve("/hack"))
        assertEquals(null, AppDeepLinks.resolve("/settings/extra"))
        assertEquals(null, AppDeepLinks.resolve(""))
        assertEquals(null, AppDeepLinks.resolve(null))
    }

    @Test
    fun `weight deep link lands on health and opens the add dialog`() {
        val s = state()
        val nav = Navigator(s)
        AppDeepLinks.navigate(nav, AppDeepLinks.Target.Weight)
        assertEquals(HealthRoute, s.topLevelRoute)
        assertEquals(MeasurementsRoute(autoAdd = true), s.currentKey)
        assertEquals(
            listOf(HealthRoute, MeasurementsRoute(autoAdd = true)),
            s.backStacks[HealthRoute]!!.toList(),
        )
    }

    @Test
    fun `normal weight navigation does not auto open the dialog`() {
        val s = state()
        Navigator(s).navigate(MeasurementsRoute())
        assertEquals(MeasurementsRoute(), s.currentKey)
        assertEquals(false, (s.currentKey as MeasurementsRoute).autoAdd)
    }

    @Test
    fun `submitted targets are stashed once for the cold start collector`() {
        AppDeepLinks.consumePending()
        AppDeepLinks.submit(AppDeepLinks.Target.Weight)
        assertEquals(AppDeepLinks.Target.Weight, AppDeepLinks.consumePending())
        assertEquals(null, AppDeepLinks.consumePending())
    }
}
