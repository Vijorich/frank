package app.frank.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.rememberViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.rememberViewModelStoreProvider
import androidx.lifecycle.viewmodel.ViewModelStoreProvider
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.savedstate.compose.LocalSavedStateRegistryOwner

/**
 * Gives every [androidx.navigation3.runtime.NavEntry] its own
 * [ViewModelStoreOwner], mirroring `ViewModelStoreNavEntryDecorator` from
 * androidx.lifecycle:lifecycle-viewmodel-navigation3.
 *
 * Navigation 3 runtime entries carry only a saveable-state decorator; without a
 * ViewModel decorator every `viewModel()` call resolves against the Activity's
 * store, so a routed screen's transient state outlives the screen and route
 * arguments are read only on the first Activity-wide construction. The provider
 * keeps child stores across configuration changes and clears them on pop.
 *
 * The saveable-state decorator must wrap this one (`listOf(saveable, this)`) so
 * the per-entry `SavedStateHandle` state can share the entry's saved state.
 *
 * Kept local rather than pulling the dedicated navigation3 lifecycle artifact:
 * the underlying `ViewModelStoreProvider` / `rememberViewModelStoreOwner` APIs
 * are already present in the app's lifecycle-viewmodel-compose dependency.
 */
@Composable
internal fun <T : Any> rememberViewModelStoreNavEntryDecorator(): NavEntryDecorator<T> {
    val parent = checkNotNull(LocalViewModelStoreOwner.current) {
        "No ViewModelStoreOwner was provided via LocalViewModelStoreOwner"
    }
    val provider = rememberViewModelStoreProvider(parent = parent)
    return remember(provider) { ViewModelStoreNavEntryDecorator(provider) }
}

private class ViewModelStoreNavEntryDecorator<T : Any>(
    private val viewModelStoreProvider: ViewModelStoreProvider,
) : NavEntryDecorator<T>(
    onPop = { contentKey -> viewModelStoreProvider.clearKey(contentKey) },
    decorate = { entry ->
        val owner = rememberViewModelStoreOwner(
            entry.contentKey,
            viewModelStoreProvider,
            savedStateRegistryOwner = LocalSavedStateRegistryOwner.current,
        )
        CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
            entry.Content()
        }
    },
)
