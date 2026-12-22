package app.frank.nav

import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneStrategy
import kotlin.reflect.KClass

/** Marks the entries of the bar's own destinations. */
internal const val TAB_ROOT_METADATA_KEY = "app.frank.nav.tabRoot"

internal val TAB_ROOT_METADATA: Map<String, Any> = mapOf(TAB_ROOT_METADATA_KEY to true)

/** Marks each entry with the route of the tab whose back stack owns it: one route
 *  can sit in two tabs, so the transition classifier reads membership from this,
 *  not from the route's class. */
internal const val TAB_OWNER_METADATA_KEY = "app.frank.nav.tabOwner"

/** Marks the two routes whose scene change is the energy-hero container pair (the
 *  Health hub and the Diary): the transition classifier reads the pair off entry
 *  metadata because Navigation 3's default contentKey is a derived string, not
 *  the route object. */
internal const val ENERGY_HERO_ROUTE_METADATA_KEY = "app.frank.nav.energyHeroRoute"

internal val ENERGY_HERO_ROUTE_METADATA: Map<String, Any> =
    mapOf(ENERGY_HERO_ROUTE_METADATA_KEY to true)

/**
 * Re-tags [entry] with its owning tab's route. The stack key rides along because
 * [NavEntry.key] is private and the wrapper needs it for the primary constructor;
 * provider metadata (pane roles included) survives, tab owner last so it never
 * shadows a library key.
 */
internal fun withTabOwnerMetadata(
    stackKey: NavKey,
    entry: NavEntry<NavKey>,
    tabRoute: NavKey,
): NavEntry<NavKey> = NavEntry(
    key = stackKey,
    contentKey = entry.contentKey,
    metadata = entry.metadata + (TAB_OWNER_METADATA_KEY to tabRoute),
) { entry.Content() }

/** Scene identity includes the owning tab. The same route can sit on two tab
 *  stacks; without the owner, Navigation 3 reuses the scene key and skips its
 *  transition entirely. */
internal data class TabOwnerSceneKey(
    val sceneClass: KClass<*>,
    val sceneKey: Any,
    val owner: NavKey,
)

private class TabOwnerScene(
    val inner: Scene<NavKey>,
    val owner: NavKey,
) : Scene<NavKey> {

    override val key: Any = TabOwnerSceneKey(inner::class, inner.key, owner)
    override val entries: List<NavEntry<NavKey>> get() = inner.entries
    override val previousEntries: List<NavEntry<NavKey>> get() = inner.previousEntries
    override val metadata: Map<String, Any> get() = inner.metadata
    override val content: @Composable () -> Unit get() = inner.content

    override fun equals(other: Any?): Boolean =
        other is TabOwnerScene && inner == other.inner && owner == other.owner

    override fun hashCode(): Int = 31 * inner.hashCode() + owner.hashCode()

    override fun toString(): String = "TabOwnerScene(owner=$owner, inner=$inner)"
}

/** Wraps a scene strategy so every scene key carries its tab owner. */
internal fun ownerAwareSceneStrategy(
    delegate: SceneStrategy<NavKey>,
): SceneStrategy<NavKey> = SceneStrategy { entries ->
    with(delegate) { calculateScene(entries) }?.let { scene ->
        val owner = scene.entries.lastOrNull()
            ?.metadata?.get(TAB_OWNER_METADATA_KEY) as? NavKey
        if (owner == null) scene else TabOwnerScene(scene, owner)
    }
}
