package app.frank.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSerializable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.runtime.serialization.NavKeySerializer
import androidx.savedstate.compose.serialization.serializers.MutableStateSerializer
import app.frank.householdui.JournalMarks
import app.frank.householdui.RecipeDeleted
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.serialization.builtins.nullable

@Composable
fun rememberNavigationState(
    startRoute: NavKey,
    topLevelRoutes: ImmutableSet<NavKey>,
    extraStartKeys: ImmutableList<NavKey> = persistentListOf(),
    /** Roots currently reachable (AI features off drops the chats tab). Omitted
     *  routes get no back stack and are never a back fallback. [topLevelRoutes]
     *  stays the stable saveable identity, so toggling availability never
     *  reinitializes the selected root or a parked deep link. */
    availableRoutes: ImmutableSet<NavKey> = topLevelRoutes,
): NavigationState = run {
    val activeRoutes = remember(topLevelRoutes, availableRoutes) {
        topLevelRoutes.filterTo(linkedSetOf()) { it in availableRoutes }
    }
    val rootRoute = startRoute.takeIf { it in activeRoutes }
        ?: activeRoutes.firstOrNull()
        ?: startRoute
    val savedTopLevelRoute = rememberSerializable(
        startRoute, topLevelRoutes,
        serializer = MutableStateSerializer(NavKeySerializer())
    ) {
        mutableStateOf(rootRoute)
    }
    // A restored or retained selection can name a root that has since become
    // unavailable (the chats tab with AI features off): read and normalize it
    // back to the current root instead of crashing or yanking on re-enable.
    LaunchedEffect(activeRoutes, rootRoute) {
        if (savedTopLevelRoute.value !in activeRoutes) {
            savedTopLevelRoute.value = rootRoute
        }
    }
    val topLevelRoute = remember(savedTopLevelRoute, activeRoutes, rootRoute) {
        object : MutableState<NavKey> {
            override var value: NavKey
                get() = savedTopLevelRoute.value.takeIf { it in activeRoutes } ?: rootRoute
                set(value) {
                    savedTopLevelRoute.value = value
                }
            override fun component1(): NavKey = value
            override fun component2(): (NavKey) -> Unit = { value = it }
        }
    }

    val pendingOpenChat = rememberSaveable { mutableStateOf<String?>(null) }

    /** One-shot undo window a pushed recipe detail hands to the plan pane. Deliberately
     *  not saveable: the journal it points into is session-only. */
    val pendingPlanUndo = remember { mutableStateOf<JournalMarks?>(null) }

    /** One-shot undo payload a deleted recipe's detail hands to the recipes pane
     *  (marks + title for the snackbar). Session-only for the same reason. */
    val pendingRecipeUndo = remember { mutableStateOf<RecipeDeleted?>(null) }

    /** Deep link parked while the wizard owns the screen; Navigator replays it on
     *  completion. Saveable like the pending chat slot: a rotation mid-wizard must
     *  not drop the target. */
    val pendingLandRoute = rememberSerializable(
        startRoute, topLevelRoutes,
        serializer = MutableStateSerializer(NavKeySerializer<NavKey>().nullable),
    ) {
        mutableStateOf<NavKey?>(null)
    }

    val backStacks = activeRoutes.associateWith { key ->
        key(key) {
            if (key == rootRoute) {
                rememberNavBackStack(key, *extraStartKeys.toTypedArray())
            } else {
                rememberNavBackStack(key)
            }
        }
    }

    remember(rootRoute, backStacks) {
        NavigationState(
            startRoute = rootRoute,
            topLevelRoute = topLevelRoute,
            backStacks = backStacks,
            pendingOpenChat = pendingOpenChat,
            pendingPlanUndo = pendingPlanUndo,
            pendingRecipeUndo = pendingRecipeUndo,
            pendingLandRoute = pendingLandRoute,
        )
    }
}

class NavigationState(
    val startRoute: NavKey,
    topLevelRoute: MutableState<NavKey>,
    val backStacks: Map<NavKey, NavBackStack<NavKey>>,
    val pendingOpenChat: MutableState<String?> = mutableStateOf(null),
    val pendingPlanUndo: MutableState<JournalMarks?> = mutableStateOf(null),
    val pendingRecipeUndo: MutableState<RecipeDeleted?> = mutableStateOf(null),
    val pendingLandRoute: MutableState<NavKey?> = mutableStateOf(null),
) {

    var topLevelRoute: NavKey by topLevelRoute

    /** One-shot "the active root was tapped again" signal. The visible root
     *  scrolls to its top; nothing else listens. */
    val reselect = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    val currentKey: NavKey?
        get() = backStacks[topLevelRoute]?.lastOrNull()
}

/** Decorated entries for the back stack(s) currently in use — the NavDisplay input.
 *  A plain function taking [state] (not a member/extension): [NavigationState] is not a
 *  stable value type, so composable members on it would trip ComposeUnstableReceiver. */
@Composable
fun rememberNavEntries(
    state: NavigationState,
    entryProvider: (NavKey) -> NavEntry<NavKey>,
): SnapshotStateList<NavEntry<NavKey>> = run {
    val decoratedByTab = state.backStacks.entries.associate { (tabRoute, stack) ->
        // Key per tab: every stack owns its saveable-state holder and
        // ViewModelStoreProvider, so identical content keys in two stacks (for
        // example a pushed detail reachable from two different tabs) never
        // share or clear each other's screen state.
        tabRoute to key(tabRoute) {
            val decorators = listOf(
                rememberSaveableStateHolderNavEntryDecorator<NavKey>(),
                rememberViewModelStoreNavEntryDecorator<NavKey>(),
            )
            rememberDecoratedNavEntries(
                backStack = stack,
                entryDecorators = decorators,
                entryProvider = entryProvider
            )
        }
    }

    val stacksInUse = if (state.topLevelRoute == state.startRoute) {
        listOf(state.startRoute)
    } else {
        listOf(state.startRoute, state.topLevelRoute)
    }
    val stacks = stacksInUse.map { tabRoute -> tabRoute to state.backStacks.getValue(tabRoute) }
    // Key on the stacks' own keys, not on the decorated lists: Navigation 3
    // re-wraps each decorated entry on every recomposition, so the decorated list
    // is a fresh identity each time while the stack below it is unchanged.
    // Remembering the flattened list keeps NavDisplay's input identity stable
    // (rememberSceneState keys off it).
    val inputSignature = stacks.map { (tabRoute, stack) -> tabRoute to stack.toList() }
    remember(inputSignature) {
        stacks.flatMap { (tabRoute, stack) ->
            // rememberDecoratedNavEntries keeps the stack's order one-to-one, so the
            // stack's own keys re-enter through the wrapper here.
            val decorated = decoratedByTab.getValue(tabRoute)
            stack.indices.map { i -> withTabOwnerMetadata(stack[i], decorated[i], tabRoute) }
        }.toMutableStateList()
    }
}
