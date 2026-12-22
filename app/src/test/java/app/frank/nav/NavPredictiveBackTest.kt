package app.frank.nav

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventDispatcherOwner
import app.frank.App
import app.frank.MainActivity
import app.frank.awaitDisplayedText
import app.frank.scrollPastSuiteBar
import app.frank.onboarding.OnboardingPrefs
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * End-to-end predictive back on the real activity: the unsaved-work guard shows no
 * preview (C5), a commit from a pushed screen runs the backward transition and
 * returns (C3's commit leg), and a commit from a tab lands on the start tab (C4's
 * commit leg). Alpha is the NavGestureProofTest frame evidence plus the
 * NavTransitionsVisualReview captures; slide offsets are placement and are
 * probed through `positionInRoot` in NavContentTransformTest. Here the
 * composition is the probe.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class NavPredictiveBackTest {

    @Suppress("unused")
    private val seedOnboardingDone =
        OnboardingPrefs.setDone(ApplicationProvider.getApplicationContext<Context>())

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    @Before
    fun waitForStores() {
        rule.waitUntil(timeoutMillis = 10_000) { App.graph.appStartup.dataReady.value }
    }

    private fun gestureInput(): DirectNavigationEventInput {
        val owner = rule.activity as NavigationEventDispatcherOwner
        val input = DirectNavigationEventInput()
        rule.runOnIdle { owner.navigationEventDispatcher.addInput(input) }
        return input
    }

    private fun progressTo(input: DirectNavigationEventInput, progress: Float) {
        rule.runOnIdle {
            input.backStarted(
                NavigationEvent(progress = 0f, swipeEdge = NavigationEvent.EDGE_LEFT)
            )
            input.backProgressed(
                NavigationEvent(progress = progress, swipeEdge = NavigationEvent.EDGE_LEFT)
            )
        }
        rule.waitForIdle()
    }

    @Test
    fun `dirty goals editor shows no preview and commits to the discard dialog`() {
        rule.awaitDisplayedText("Health")
        rule.onNodeWithTag("health-goals-row").performScrollTo().performClick()
        rule.awaitDisplayedText("Goals")
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        rule.onNodeWithTag("health-goals-row").assertDoesNotExist()

        // Dirty the form: the editor's own back handler comes alive over NavDisplay's.
        rule.onNodeWithTag("goal-field-fat").performScrollTo().performClick()
        rule.onNodeWithTag("goal-field-fat").performTextInput("77")
        rule.waitForIdle()

        val input = gestureInput()
        progressTo(input, 0.5f)
        // No preview: the hub never composes behind the blocking editor, and the
        // editor itself stays composed full-bleed.
        rule.onNodeWithTag("health-goals-row").assertDoesNotExist()
        rule.onNodeWithTag("goal-field-fat").assertIsDisplayed()

        rule.runOnIdle { input.backCompleted() }
        rule.waitForIdle()
        // Commit lands in the discard flow, not in navigation.
        rule.onNodeWithText("Discard changes?").assertIsDisplayed()
        rule.onNodeWithTag("goal-field-fat").assertExists()
    }

    @Test
    fun `commit from a pushed screen runs the backward transition and returns`() {
        rule.awaitDisplayedText("Health")
        rule.onNodeWithTag("health-analytics-row").performScrollTo()
        // The root scrolls under the overlay bar: lift the row clear before the tap.
        rule.scrollPastSuiteBar()
        rule.onNodeWithTag("health-analytics-row").performClick()
        rule.awaitDisplayedText("Analytics")
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()

        val input = gestureInput()
        progressTo(input, 0.5f)
        rule.onNodeWithTag("health-analytics-row").assertIsDisplayed()

        rule.mainClock.autoAdvance = false
        rule.runOnIdle { input.backCompleted() }
        rule.mainClock.advanceTimeBy(100)
        // Mid pop both scenes compose: the backward transition (450 ms) is running
        // rather than snapping.
        rule.onNodeWithTag("analyticsShare").assertExists()
        rule.onNodeWithTag("health-analytics-row").assertExists()
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        rule.mainClock.autoAdvance = true

        rule.onNodeWithTag("health-analytics-row").assertIsDisplayed()
        rule.onNodeWithTag("analyticsShare").assertDoesNotExist()
    }

    @Test
    fun `commit from a tab lands on the start tab`() {
        rule.awaitDisplayedText("Health")
        rule.onNodeWithText("Chats").performClick()
        rule.awaitDisplayedText("No chats yet")
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()

        val input = gestureInput()
        progressTo(input, 0.5f)
        rule.onNodeWithTag("health-profile-row").assertIsDisplayed()

        rule.runOnIdle { input.backCompleted() }
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        rule.onNodeWithTag("health-profile-row").assertIsDisplayed()
        rule.onNodeWithText("No chats yet").assertDoesNotExist()
    }
}
