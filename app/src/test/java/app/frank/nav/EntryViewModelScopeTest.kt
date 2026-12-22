package app.frank.nav

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.NavKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.serialization.Serializable
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The NavEntry decorator must scope `viewModel()` to the entry, not the Activity:
 * three entries in one stack must get three distinct ViewModels.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class EntryViewModelScopeTest {

    @get:Rule
    val rule = createComposeRule()

    @Serializable
    data object Root : NavKey

    @Serializable
    data class Detail(val id: String) : NavKey

    class ScopedVm : ViewModel() {
        val id: Int = instances.size.also { instances += this }

        companion object {
            val instances = mutableListOf<ScopedVm>()
        }
    }

    @Test
    fun `each nav entry gets its own view model`() {
        ScopedVm.instances.clear()
        rule.setContent {
            val parent = remember {
                object : ViewModelStoreOwner {
                    override val viewModelStore = ViewModelStore()
                }
            }
            CompositionLocalProvider(LocalViewModelStoreOwner provides parent) {
                val state = rememberNavigationState(
                    startRoute = Root,
                    topLevelRoutes = persistentSetOf(Root),
                    extraStartKeys = persistentListOf(Detail("a"), Detail("b")),
                )
                val provider = remember {
                    entryProvider<NavKey> {
                        entry<Root> { ScopedScreen("root") }
                        entry<Detail> { key -> ScopedScreen(key.id) }
                    }
                }
                val entries = rememberNavEntries(state, provider)
                Column {
                    entries.forEach { entry ->
                        key(entry.contentKey) {
                            entry.Content()
                        }
                    }
                }
            }
        }

        assertEquals(3, ScopedVm.instances.size)
        rule.onNodeWithTag("vm-root").assertTextEquals("0")
        rule.onNodeWithTag("vm-a").assertTextEquals("1")
        rule.onNodeWithTag("vm-b").assertTextEquals("2")
    }

    @androidx.compose.runtime.Composable
    private fun ScopedScreen(
        tag: String,
        vm: ScopedVm = viewModel { ScopedVm() },
    ) {
        Text(vm.id.toString(), Modifier.testTag("vm-$tag"))
    }
}
