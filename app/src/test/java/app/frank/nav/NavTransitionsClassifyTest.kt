package app.frank.nav

import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.navigation3.ListDetailSceneStrategy
import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneStrategyScope
import androidx.navigation3.scene.SinglePaneSceneStrategy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure classifier cases for [classifyNavTransition] plus the tab-owner metadata
 * merge. Plain JVM: scenes are hand-built, nothing composes.
 */
class NavTransitionsClassifyTest {

    private fun entry(
        key: NavKey,
        vararg metadata: Pair<String, Any>,
    ): NavEntry<NavKey> = NavEntry(key = key, contentKey = key, metadata = metadata.toMap()) { }

    private fun owned(key: NavKey, tab: NavKey, vararg metadata: Pair<String, Any>) =
        entry(key, *metadata, TAB_OWNER_METADATA_KEY to tab)

    private fun scene(
        key: Any,
        entries: List<NavEntry<NavKey>>,
    ): Scene<NavKey> = object : Scene<NavKey> {
        override val key: Any = key
        override val entries: List<NavEntry<NavKey>> = entries
        override val previousEntries: List<NavEntry<NavKey>> = emptyList()
        override val content: @Composable () -> Unit get() = { error("not composed in tests") }
    }

    /** SinglePaneScene's shape: keyed by the top entry's content key. */
    private fun singlePane(entry: NavEntry<NavKey>): Scene<NavKey> = scene(entry.contentKey, listOf(entry))

    @Test
    fun `push within a tab is FORWARD`() {
        // Compact shape: single-pane scenes keyed by their top entry, exactly how
        // SinglePaneSceneStrategy keys them in production.
        val initial = singlePane(owned(ChatListRoute, ChatListRoute, TAB_ROOT_METADATA_KEY to true))
        val target = singlePane(owned(ChatRoute("a"), ChatListRoute))
        assertEquals(NavTransitionKind.FORWARD, classifyNavTransition(initial, target))
    }

    @Test
    fun `pop falls to the FORWARD default when only the top entry shows`() {
        // A single-pane pop is direction-ambiguous on its own; NavDisplay picks the
        // pop spec by z-order, so the kind stays hierarchical either way.
        val initial = singlePane(owned(ChatRoute("a"), ChatListRoute))
        val target = singlePane(owned(ChatListRoute, ChatListRoute, TAB_ROOT_METADATA_KEY to true))
        assertEquals(NavTransitionKind.FORWARD, classifyNavTransition(initial, target))
    }

    @Test
    fun `settings to appearance is FORWARD`() {
        val initial = singlePane(owned(SettingsRoute, SettingsRoute, TAB_ROOT_METADATA_KEY to true))
        val target = singlePane(owned(AppearanceRoute, SettingsRoute))
        assertEquals(NavTransitionKind.FORWARD, classifyNavTransition(initial, target))
    }

    @Test
    fun `a shrinking visible stack is BACKWARD`() {
        // Scenes that expose more than their top entry (pane-visible shapes) carry
        // the direction themselves.
        val initial = scene(
            "s-detail",
            listOf(
                owned(ChatListRoute, ChatListRoute, TAB_ROOT_METADATA_KEY to true),
                owned(ChatRoute("a"), ChatListRoute),
            ),
        )
        val target = scene(
            "s-list",
            listOf(owned(ChatListRoute, ChatListRoute, TAB_ROOT_METADATA_KEY to true)),
        )
        assertEquals(NavTransitionKind.BACKWARD, classifyNavTransition(initial, target))
    }

    @Test
    fun `a growing visible stack is FORWARD`() {
        val initial = scene(
            "s-list",
            listOf(owned(ChatListRoute, ChatListRoute, TAB_ROOT_METADATA_KEY to true)),
        )
        val target = scene(
            "s-detail",
            listOf(
                owned(ChatListRoute, ChatListRoute, TAB_ROOT_METADATA_KEY to true),
                owned(ChatRoute("a"), ChatListRoute),
            ),
        )
        assertEquals(NavTransitionKind.FORWARD, classifyNavTransition(initial, target))
    }

    @Test
    fun `tab switch both directions is TOP_LEVEL`() {
        val health = singlePane(owned(HealthRoute, HealthRoute, TAB_ROOT_METADATA_KEY to true))
        val chats = singlePane(owned(ChatListRoute, ChatListRoute, TAB_ROOT_METADATA_KEY to true))
        assertEquals(NavTransitionKind.TOP_LEVEL, classifyNavTransition(health, chats))
        assertEquals(NavTransitionKind.TOP_LEVEL, classifyNavTransition(chats, health))
    }

    @Test
    fun `top level travel follows tab order`() {
        val chats = singlePane(owned(ChatListRoute, ChatListRoute))
        val health = singlePane(owned(HealthRoute, HealthRoute))
        val settings = singlePane(owned(SettingsRoute, SettingsRoute))

        assertEquals(TopLevelTravel.BACKWARD, topLevelTravel(health, chats))
        assertEquals(TopLevelTravel.FORWARD, topLevelTravel(chats, health))
        assertEquals(TopLevelTravel.FORWARD, topLevelTravel(chats, settings))
        assertEquals(TopLevelTravel.BACKWARD, topLevelTravel(settings, chats))
        assertEquals(TopLevelTravel.NONE, topLevelTravel(health, health))
    }

    @Test
    fun `same route in two tabs keeps owner order direction`() {
        val goalsOnChats = singlePane(owned(GoalsRoute, ChatListRoute))
        val goalsOnHealth = singlePane(owned(GoalsRoute, HealthRoute))
        assertEquals(TopLevelTravel.FORWARD, topLevelTravel(goalsOnChats, goalsOnHealth))
        assertEquals(TopLevelTravel.BACKWARD, topLevelTravel(goalsOnHealth, goalsOnChats))
    }

    @Test
    fun `onboarding completion has no peer travel`() {
        val wizard = singlePane(
            owned(OnboardingRoute, HealthRoute, ONBOARDING_METADATA_KEY to true)
        )
        val health = singlePane(owned(HealthRoute, HealthRoute, TAB_ROOT_METADATA_KEY to true))
        assertEquals(TopLevelTravel.NONE, topLevelTravel(wizard, health))
    }

    @Test
    fun `back to the start tab is TOP_LEVEL`() {
        // A pop from the Chats tab root toward Health: owners differ, so the pop
        // reads as a peer-level return, not a hierarchical pop.
        val chats = singlePane(owned(ChatListRoute, ChatListRoute, TAB_ROOT_METADATA_KEY to true))
        val health = singlePane(owned(HealthRoute, HealthRoute, TAB_ROOT_METADATA_KEY to true))
        assertEquals(NavTransitionKind.TOP_LEVEL, classifyNavTransition(chats, health))
    }

    @Test
    fun `onboarding completion is TOP_LEVEL`() {
        // The wizard's marker rides its entry even though the scene exposes only
        // that top entry at compact widths.
        val wizard = singlePane(owned(OnboardingRoute, HealthRoute, ONBOARDING_METADATA_KEY to true))
        val home = singlePane(owned(HealthRoute, HealthRoute, TAB_ROOT_METADATA_KEY to true))
        assertEquals(NavTransitionKind.TOP_LEVEL, classifyNavTransition(wizard, home))
    }

    @Test
    fun `deep link landing in another tab is TOP_LEVEL`() {
        val chats = singlePane(owned(ChatListRoute, ChatListRoute, TAB_ROOT_METADATA_KEY to true))
        val goals = singlePane(owned(GoalsRoute, HealthRoute))
        assertEquals(NavTransitionKind.TOP_LEVEL, classifyNavTransition(chats, goals))
    }

    @Test
    fun `same scene key and class is NONE`() {
        // Opening another chat in the wide list-detail scene never re-keys the
        // scaffold, so AnimatedContent does not run.
        val a = scene("chats", listOf(owned(ChatListRoute, ChatListRoute), owned(ChatRoute("a"), ChatListRoute)))
        val b = scene("chats", listOf(owned(ChatListRoute, ChatListRoute), owned(ChatRoute("b"), ChatListRoute)))
        assertEquals(NavTransitionKind.NONE, classifyNavTransition(a, b))
    }

    @Test
    fun `unchanged scene is NONE`() {
        // A start-stack-only change (a hidden tab's stack moves) never touches the
        // displayed scene.
        val chats = singlePane(owned(ChatListRoute, ChatListRoute))
        assertEquals(NavTransitionKind.NONE, classifyNavTransition(chats, chats))
    }

    @Test
    fun `pane regroup on resize is LAYOUT`() {
        // Compact shows the chat as a single pane; expanding grows the list pane
        // back beside it. The top entry is unchanged, only the grouping moved.
        val compact = singlePane(owned(ChatRoute("a"), ChatListRoute))
        val expanded = scene("chats", listOf(owned(ChatListRoute, ChatListRoute), owned(ChatRoute("a"), ChatListRoute)))
        assertEquals(NavTransitionKind.LAYOUT, classifyNavTransition(compact, expanded))
    }

    @Test
    fun `hub to diary is the energy hero pair in both directions`() {
        // The pair rides entry metadata: both scenes' top entries carry the marker,
        // and the calling spec (forward or pop) already knows the leg.
        val hub = singlePane(
            owned(
                HealthRoute,
                HealthRoute,
                TAB_ROOT_METADATA_KEY to true,
                ENERGY_HERO_ROUTE_METADATA_KEY to true,
            )
        )
        val diary = singlePane(owned(NutritionRoute(), HealthRoute, ENERGY_HERO_ROUTE_METADATA_KEY to true))
        assertTrue(isEnergyHeroPair(hub, diary))
        assertTrue(isEnergyHeroPair(diary, hub))
    }

    @Test
    fun `the diary opened from anywhere else is not the hero pair`() {
        // The marker rides the route, not the class: a flagged Diary pushed from a
        // chat, a search or analytics pairs with an unmarked parent, so the plain
        // hierarchical transition keeps running.
        val chat = singlePane(owned(ChatRoute("a"), ChatListRoute))
        val search = singlePane(owned(DiarySearchRoute, HealthRoute))
        val diaryOnChats = singlePane(
            owned(NutritionRoute(), ChatListRoute, ENERGY_HERO_ROUTE_METADATA_KEY to true)
        )
        val diaryFromSearch = singlePane(
            owned(NutritionRoute("2026-12-04"), HealthRoute, ENERGY_HERO_ROUTE_METADATA_KEY to true)
        )
        assertFalse(isEnergyHeroPair(chat, diaryOnChats))
        assertFalse(isEnergyHeroPair(search, diaryFromSearch))
        assertFalse(isEnergyHeroPair(diaryOnChats, chat))
        assertFalse(isEnergyHeroPair(diaryFromSearch, search))
    }

    @Test
    fun `same route class in two tabs classifies by tab owner`() {
        // Two diary instances with different arguments: the route class matches,
        // the owners do not, so this is a tab change rather than a push.
        val onHealth = singlePane(owned(NutritionRoute("2026-11-08"), HealthRoute))
        val asOtherTab = singlePane(owned(NutritionRoute(), ChatListRoute))
        assertEquals(NavTransitionKind.TOP_LEVEL, classifyNavTransition(onHealth, asOtherTab))
    }

    @Test
    fun `identical route in two tabs is TOP_LEVEL before the equal-key fast paths`() {
        val onHealth = singlePane(owned(GoalsRoute, HealthRoute))
        val onChats = singlePane(owned(GoalsRoute, ChatListRoute))
        assertEquals(NavTransitionKind.TOP_LEVEL, classifyNavTransition(onChats, onHealth))
    }

    @Test
    fun `owner-aware scene keys distinguish the same route in two tabs`() {
        val strategy = ownerAwareSceneStrategy(SinglePaneSceneStrategy())
        val scope = SceneStrategyScope<NavKey>()
        fun sceneFor(owner: NavKey): Scene<NavKey> =
            with(strategy) {
                with(scope) {
                    requireNotNull(calculateScene(listOf(owned(GoalsRoute, owner))))
                }
            }

        val onHealth = sceneFor(HealthRoute)
        val onChats = sceneFor(ChatListRoute)
        assertNotEquals(onHealth.key, onChats.key)
        assertEquals(onHealth.key, sceneFor(HealthRoute).key)
        assertEquals(NavTransitionKind.TOP_LEVEL, classifyNavTransition(onChats, onHealth))
    }

    @OptIn(ExperimentalMaterial3AdaptiveApi::class)
    @Test
    fun `tab owner attach keeps pane and tab root metadata`() {
        // The real shape under test: a provider entry carrying list-pane metadata
        // (the chats scene key) plus the tab root marker.
        val pane = ListDetailSceneStrategy.listPane(sceneKey = "chats")
        val providerEntry = NavEntry<NavKey>(
            key = ChatListRoute,
            contentKey = ChatListRoute,
            metadata = pane + TAB_ROOT_METADATA,
        ) { }
        val tagged = withTabOwnerMetadata(ChatListRoute, providerEntry, ChatListRoute)

        assertTrue(pane.keys.all { tagged.metadata.containsKey(it) })
        assertTrue(tagged.metadata.containsKey(TAB_ROOT_METADATA_KEY))
        assertEquals(ChatListRoute, tagged.metadata[TAB_OWNER_METADATA_KEY])
        assertEquals(providerEntry.contentKey, tagged.contentKey)
    }
}
