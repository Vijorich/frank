package app.frank.nav

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** Only a re-tap of the active tab root scrolls to top. A tab switch and a pop
 *  back to the root must not. */
@OptIn(ExperimentalCoroutinesApi::class)
class NavigatorReselectTest {

    private fun state(): NavigationState {
        val topLevel: MutableState<NavKey> = mutableStateOf(HealthRoute)
        return NavigationState(
            startRoute = HealthRoute,
            topLevelRoute = topLevel,
            backStacks = mapOf(
                HealthRoute to NavBackStack<NavKey>(mutableStateListOf(HealthRoute)),
                ChatListRoute to NavBackStack<NavKey>(mutableStateListOf(ChatListRoute)),
            ),
        )
    }

    @Test
    fun `reselect fires only when the active root is tapped again`() = runTest {
        val state = state()
        val navigator = Navigator(state)
        var events = 0
        val job = launch(UnconfinedTestDispatcher(testScheduler)) {
            state.reselect.collect { events++ }
        }

        navigator.navigate(HealthRoute)
        assertEquals(1, events)

        navigator.navigate(ChatListRoute)
        assertEquals("a tab switch is not a reselect", 1, events)

        navigator.navigate(HealthRoute)
        assertEquals("landing on another tab root is not a reselect", 1, events)

        state.backStacks.getValue(HealthRoute).add(GoalsRoute)
        navigator.navigate(HealthRoute)
        assertEquals("popping a deeper screen is not a reselect", 1, events)

        navigator.navigate(HealthRoute)
        assertEquals(2, events)

        job.cancel()
    }
}
