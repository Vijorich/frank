package app.frank.ui

import androidx.compose.foundation.layout.Spacer
import app.frank.settings.ThemeMode
import app.frank.settings.UiPrefs
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AppModalBottomSheetTest {

    @get:Rule
    val rule = createComposeRule()

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun `back gesture dismisses expanded sheet instead of collapsing`() {
        var dismissed = false
        lateinit var sheetState: SheetState
        lateinit var scope: CoroutineScope
        var sheetNavEventOwner: NavigationEventDispatcherOwner? = null

        rule.setContent {
            sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden)
            scope = rememberCoroutineScope()
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                AppModalBottomSheet(
                    onDismissRequest = { dismissed = true },
                    sheetState = sheetState
                ) {
                    sheetNavEventOwner = LocalNavigationEventDispatcherOwner.current
                    Spacer(
                        Modifier
                            .fillMaxWidth()
                            .height(1600.dp)
                    )
                }
            }
        }
        rule.waitForIdle()
        assertEquals(SheetValue.PartiallyExpanded, sheetState.currentValue)

        rule.runOnIdle { scope.launch { sheetState.expand() } }
        rule.waitForIdle()
        assertEquals(SheetValue.Expanded, sheetState.currentValue)

        val navOwner = requireNotNull(sheetNavEventOwner)
        val input = DirectNavigationEventInput()
        rule.runOnIdle { navOwner.navigationEventDispatcher.addInput(input) }
        rule.runOnIdle { input.backCompleted() }
        rule.waitForIdle()
        assertTrue("Sheet must be dismissed by the back gesture", dismissed)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun `predictive back gesture dismisses sheet only on commit`() {
        var dismissed = false
        lateinit var sheetState: SheetState
        var sheetNavEventOwner: NavigationEventDispatcherOwner? = null

        rule.setContent {
            sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden)
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                AppModalBottomSheet(
                    onDismissRequest = { dismissed = true },
                    sheetState = sheetState
                ) {
                    sheetNavEventOwner = LocalNavigationEventDispatcherOwner.current
                    Spacer(
                        Modifier
                            .fillMaxWidth()
                            .height(1600.dp)
                    )
                }
            }
        }
        rule.waitForIdle()

        val navOwner = requireNotNull(sheetNavEventOwner)
        val input = DirectNavigationEventInput()
        rule.runOnIdle { navOwner.navigationEventDispatcher.addInput(input) }
        rule.runOnIdle {
            input.backStarted(NavigationEvent(progress = 0f, swipeEdge = NavigationEvent.EDGE_LEFT))
            input.backProgressed(
                NavigationEvent(
                    progress = 0.5f,
                    swipeEdge = NavigationEvent.EDGE_LEFT
                )
            )
        }
        rule.waitForIdle()
        assertFalse("The sheet must stay while the gesture is below the commit point", dismissed)

        rule.runOnIdle { input.backCompleted() }
        rule.waitForIdle()
        assertTrue("Committing the gesture must dismiss the sheet", dismissed)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun `predictive back scales half-height sheet during gesture`() {
        var dismissed = false
        lateinit var sheetState: SheetState
        var sheetNavEventOwner: NavigationEventDispatcherOwner? = null

        rule.setContent {
            sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden)
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                AppModalBottomSheet(
                    onDismissRequest = { dismissed = true },
                    sheetState = sheetState
                ) {
                    sheetNavEventOwner = LocalNavigationEventDispatcherOwner.current
                    Spacer(
                        Modifier
                            .fillMaxWidth()
                            .height(1600.dp)
                    )
                }
            }
        }
        rule.waitForIdle()
        assertEquals(SheetValue.PartiallyExpanded, sheetState.currentValue)

        val settled = rule.onNodeWithTag("app-modal-sheet").captureToImage()
        val navOwner = requireNotNull(sheetNavEventOwner)
        val input = DirectNavigationEventInput()
        rule.runOnIdle { navOwner.navigationEventDispatcher.addInput(input) }
        rule.runOnIdle {
            input.backStarted(NavigationEvent(progress = 0f, swipeEdge = NavigationEvent.EDGE_LEFT))
            input.backProgressed(
                NavigationEvent(progress = 0.6f, swipeEdge = NavigationEvent.EDGE_LEFT)
            )
        }
        rule.waitForIdle()
        assertFalse("The sheet must stay while the gesture is below the commit point", dismissed)

        val midGesture = rule.onNodeWithTag("app-modal-sheet").captureToImage()
        assertFalse(
            "At half height the gesture belongs to Material's predictive back: " +
                "the sheet must scale with the finger",
            settled.asAndroidBitmap().sameAs(midGesture.asAndroidBitmap())
        )

        rule.runOnIdle { input.backCancelled() }
        rule.waitForIdle()
        assertFalse("Cancelling the gesture must keep the sheet open", dismissed)
        assertEquals(SheetValue.PartiallyExpanded, sheetState.currentValue)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun `predictive back scales anchorless short sheet during gesture`() {
        var dismissed = false
        lateinit var sheetState: SheetState
        var sheetNavEventOwner: NavigationEventDispatcherOwner? = null

        rule.setContent {
            sheetState = rememberBottomSheetState(
                initialValue = SheetValue.Hidden,
                enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
            )
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                AppModalBottomSheet(
                    onDismissRequest = { dismissed = true },
                    sheetState = sheetState
                ) {
                    sheetNavEventOwner = LocalNavigationEventDispatcherOwner.current
                    Spacer(
                        Modifier
                            .fillMaxWidth()
                            .height(200.dp)
                    )
                }
            }
        }
        rule.waitForIdle()
        assertEquals(SheetValue.Expanded, sheetState.currentValue)
        assertFalse(sheetState.hasPartiallyExpandedState)

        val settled = rule.onNodeWithTag("app-modal-sheet").captureToImage()
        val navOwner = requireNotNull(sheetNavEventOwner)
        val input = DirectNavigationEventInput()
        rule.runOnIdle { navOwner.navigationEventDispatcher.addInput(input) }
        rule.runOnIdle {
            input.backStarted(NavigationEvent(progress = 0f, swipeEdge = NavigationEvent.EDGE_LEFT))
            input.backProgressed(
                NavigationEvent(progress = 0.6f, swipeEdge = NavigationEvent.EDGE_LEFT)
            )
        }
        rule.waitForIdle()
        assertFalse("The sheet must stay while the gesture is below the commit point", dismissed)

        val midGesture = rule.onNodeWithTag("app-modal-sheet").captureToImage()
        assertFalse(
            "A short sheet with no half anchor delegates to Material's predictive back: " +
                "the sheet must scale with the finger",
            settled.asAndroidBitmap().sameAs(midGesture.asAndroidBitmap())
        )

        rule.runOnIdle { input.backCompleted() }
        rule.waitForIdle()
        assertTrue("Committing the gesture must dismiss the sheet", dismissed)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun `expanded sheet with anchor shows no predictive preview and commit dismisses`() {
        var dismissed = false
        lateinit var sheetState: SheetState
        lateinit var scope: CoroutineScope
        var sheetNavEventOwner: NavigationEventDispatcherOwner? = null

        rule.setContent {
            sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden)
            scope = rememberCoroutineScope()
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                AppModalBottomSheet(
                    onDismissRequest = { dismissed = true },
                    sheetState = sheetState
                ) {
                    sheetNavEventOwner = LocalNavigationEventDispatcherOwner.current
                    Spacer(
                        Modifier
                            .fillMaxWidth()
                            .height(1600.dp)
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.runOnIdle { scope.launch { sheetState.expand() } }
        rule.waitForIdle()
        assertEquals(SheetValue.Expanded, sheetState.currentValue)
        assertTrue(sheetState.hasPartiallyExpandedState)

        val settled = rule.onNodeWithTag("app-modal-sheet").captureToImage()
        val navOwner = requireNotNull(sheetNavEventOwner)
        val input = DirectNavigationEventInput()
        rule.runOnIdle { navOwner.navigationEventDispatcher.addInput(input) }
        rule.runOnIdle {
            input.backStarted(NavigationEvent(progress = 0f, swipeEdge = NavigationEvent.EDGE_LEFT))
            input.backProgressed(
                NavigationEvent(progress = 0.6f, swipeEdge = NavigationEvent.EDGE_LEFT)
            )
        }
        rule.waitForIdle()
        assertFalse("The sheet must stay while the gesture is below the commit point", dismissed)

        val midGesture = rule.onNodeWithTag("app-modal-sheet").captureToImage()
        assertTrue(
            "The app handler owns this state and draws no preview: the frame must not move",
            settled.asAndroidBitmap().sameAs(midGesture.asAndroidBitmap())
        )

        rule.runOnIdle { input.backCompleted() }
        rule.waitForIdle()
        assertTrue("Committing the gesture must dismiss the sheet", dismissed)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun `cancelled back gesture keeps expanded sheet open`() {
        var dismissed = false
        lateinit var sheetState: SheetState
        lateinit var scope: CoroutineScope
        var sheetNavEventOwner: NavigationEventDispatcherOwner? = null

        rule.setContent {
            sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden)
            scope = rememberCoroutineScope()
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                AppModalBottomSheet(
                    onDismissRequest = { dismissed = true },
                    sheetState = sheetState
                ) {
                    sheetNavEventOwner = LocalNavigationEventDispatcherOwner.current
                    Spacer(
                        Modifier
                            .fillMaxWidth()
                            .height(1600.dp)
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.runOnIdle { scope.launch { sheetState.expand() } }
        rule.waitForIdle()
        assertEquals(SheetValue.Expanded, sheetState.currentValue)

        val navOwner = requireNotNull(sheetNavEventOwner)
        val input = DirectNavigationEventInput()
        rule.runOnIdle { navOwner.navigationEventDispatcher.addInput(input) }
        rule.runOnIdle {
            input.backStarted(NavigationEvent(progress = 0f, swipeEdge = NavigationEvent.EDGE_LEFT))
            input.backProgressed(
                NavigationEvent(
                    progress = 0.4f,
                    swipeEdge = NavigationEvent.EDGE_LEFT
                )
            )
            input.backCancelled()
        }
        rule.waitForIdle()
        assertFalse("Cancelling the gesture must keep the sheet open", dismissed)
        assertEquals(SheetValue.Expanded, sheetState.currentValue)
    }
}
