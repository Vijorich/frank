package app.frank.nav

import android.content.Context
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventDispatcherOwner
import app.frank.App
import app.frank.MainActivity
import app.frank.awaitDisplayedText
import app.frank.onboarding.OnboardingPrefs
import app.frank.scrollPastSuiteBar
import app.frank.suiteItemMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Drives the predictive back gesture through the activity's navigation-event
 * dispatcher, the way AppModalBottomSheetTest drives a sheet. Two planning
 * assumptions live here: the gesture is drivable on the real activity, and a
 * cancelled gesture restores the single-scene composition.
 *
 * Alpha rides graphics layers, which the semantics tree cannot see: it is pinned
 * by the navigation timing tests (and shown in the NavTransitionsVisualReview
 * frame set at progress 0.5). The slide offsets from slideInto/OutOfContainer are
 * placement, not graphics layers, so they ARE probeable through
 * `positionInRoot` — NavContentTransformTest seeks the transition and asserts
 * them. What semantics CAN see here is whether the previous scene is composed
 * during the preview, and this test asserts that.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class NavGestureProofTest {

    @Suppress("unused")
    private val seedOnboardingDone =
        OnboardingPrefs.setDone(ApplicationProvider.getApplicationContext<Context>())

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    @Before
    fun waitForStores() {
        rule.waitUntil(timeoutMillis = 10_000) { App.graph.appStartup.dataReady.value }
    }

    @Test
    fun `predictive back from a tab leaves the bar untouched`() {
        rule.awaitDisplayedText("Health")
        rule.onNodeWithText("Chats").performClick()
        rule.awaitDisplayedText("No chats yet")
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()

        val settledBar = rule.onAllNodes(suiteItemMatcher("Chats"))
            .fetchSemanticsNodes().single().boundsInRoot
        val settledFrame = rule.onRoot().captureToImage()

        val input = gestureInput()
        progressTo(input, 0.5f)

        // The suite is outside the preview: one instance at the settled bounds while
        // the scene content underneath is already the start tab.
        val previewBar = rule.onAllNodes(suiteItemMatcher("Chats")).fetchSemanticsNodes()
        assertEquals("the suite must stay one instance during the gesture", 1, previewBar.size)
        assertEquals(
            "predictive back must not move the bar",
            settledBar,
            previewBar.single().boundsInRoot,
        )
        rule.onNodeWithTag("health-profile-row").assertIsDisplayed()
        val mid = rule.onRoot().captureToImage()
        assertFalse(
            "content must change even though the bar does not",
            settledFrame.asAndroidBitmap().sameAs(mid.asAndroidBitmap()),
        )

        rule.runOnIdle { input.backCancelled() }
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        rule.onNodeWithText("No chats yet").assertIsDisplayed()
    }

    private fun gestureInput(): DirectNavigationEventInput {
        val owner = rule.activity as NavigationEventDispatcherOwner
        val input = DirectNavigationEventInput()
        rule.runOnIdle { owner.navigationEventDispatcher.addInput(input) }
        return input
    }

    private fun progressTo(
        input: DirectNavigationEventInput,
        progress: Float,
        edge: Int = NavigationEvent.EDGE_LEFT,
    ) {
        rule.runOnIdle {
            input.backStarted(
                NavigationEvent(progress = 0f, swipeEdge = edge)
            )
            input.backProgressed(
                NavigationEvent(progress = progress, swipeEdge = edge)
            )
        }
        rule.waitForIdle()
    }

    @Test
    fun `predictive pop to parent composes the parent scene and cancel restores`() {
        rule.awaitDisplayedText("Health")
        rule.onNodeWithTag("health-analytics-row").performScrollTo()
        // The root scrolls under the overlay bar: lift the row clear before the tap.
        rule.scrollPastSuiteBar()
        rule.onNodeWithTag("health-analytics-row").performClick()
        rule.awaitDisplayedText("Analytics")
        // Let the push settle: the hub leaves the composition when the transition
        // finishes and the scene map is cleaned up.
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        rule.onNodeWithTag("health-analytics-row").assertDoesNotExist()

        val settled = rule.onRoot().captureToImage()
        val input = gestureInput()
        progressTo(input, 0.5f)

        // Both scenes stay composed for the preview. The outgoing scene is already
        // largely transparent at the gesture's halfway point on its 225 ms fade.
        rule.onNodeWithTag("health-analytics-row").assertExists()
        rule.onNodeWithTag("health-analytics-row").assertIsDisplayed()
        rule.onNodeWithTag("analyticsShare").assertExists()
        val mid = rule.onRoot().captureToImage()
        assertFalse("mid-gesture frame must differ from settled", settled.asAndroidBitmap().sameAs(mid.asAndroidBitmap()))

        rule.mainClock.autoAdvance = false
        rule.runOnIdle { input.backCancelled() }
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(64)
        rule.waitForIdle()
        val reversing = rule.onRoot().captureToImage()
        assertFalse(
            "cancel must animate from the preview instead of cutting to settled",
            settled.asAndroidBitmap().sameAs(reversing.asAndroidBitmap()),
        )
        assertFalse(
            "cancel must retrace instead of holding the preview",
            mid.asAndroidBitmap().sameAs(reversing.asAndroidBitmap()),
        )
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        rule.mainClock.autoAdvance = true
        // Cancel restores the single-scene composition: the parent leaves again
        // and the pushed screen is still the one displayed.
        rule.onNodeWithTag("health-analytics-row").assertDoesNotExist()
        rule.onNodeWithTag("analyticsShare").assertIsDisplayed()
    }

    @Test
    fun `right-edge predictive back previews the parent and cancels cleanly`() {
        rule.awaitDisplayedText("Health")
        rule.onNodeWithTag("health-analytics-row").performScrollTo()
        // The root scrolls under the overlay bar: lift the row clear before the tap.
        rule.scrollPastSuiteBar()
        rule.onNodeWithTag("health-analytics-row").performClick()
        rule.awaitDisplayedText("Analytics")
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()

        val input = gestureInput()
        progressTo(input, 0.5f, NavigationEvent.EDGE_RIGHT)
        rule.onNodeWithTag("health-analytics-row").assertIsDisplayed()
        rule.onNodeWithTag("analyticsShare").assertExists()

        rule.runOnIdle { input.backCancelled() }
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        rule.onNodeWithTag("analyticsShare").assertIsDisplayed()
    }

    @Test
    fun `predictive back from a tab composes the start tab scene`() {
        rule.awaitDisplayedText("Health")
        rule.onNodeWithText("Chats").performClick()
        rule.awaitDisplayedText("No chats yet")
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        rule.onNodeWithTag("health-profile-row").assertDoesNotExist()

        val input = gestureInput()
        progressTo(input, 0.5f)

        // The start tab's root slides in as the current tab travels back over it.
        rule.onNodeWithTag("health-profile-row").assertExists()
        rule.onNodeWithTag("health-profile-row").assertIsDisplayed()
        rule.onNodeWithText("No chats yet").assertExists()

        rule.runOnIdle { input.backCancelled() }
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        rule.onNodeWithTag("health-profile-row").assertDoesNotExist()
        rule.onNodeWithText("No chats yet").assertIsDisplayed()
    }
}
