package app.frank.visual

import android.content.Context
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventDispatcherOwner
import app.frank.App
import app.frank.MainActivity
import app.frank.awaitDisplayedText
import app.frank.chat.StoredMessage
import app.frank.onboarding.OnboardingPrefs
import app.frank.scrollPastSuiteBar
import java.nio.file.Paths
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Frame set for the navigation transitions (C11): every pattern at the contract's
 * probe times (0/50/133/225/450 ms), the two predictive previews at progress 0.5,
 * the hero carry mid-flight, and the wide-window rail through a chat open. The PNGs
 * are the human pass against the motion contract; layer values the semantics tree
 * cannot see (scale, offsets, alpha) are only visible here.
 *
 * Runs with VISUAL_REVIEW=1 via the serial task (real-activity test):
 * `VISUAL_REVIEW=1 ./gradlew serialActivityTest --tests "app.frank.visual.NavTransitions*"`
 */
abstract class NavTransitionsReviewBase {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    @Before
    fun waitForStores() {
        rule.waitUntil(timeoutMillis = 10_000) { App.graph.appStartup.dataReady.value }
    }

    /** Capture at the exact clock offset, without the settling [snap] does. */
    private fun shotAt(name: String) {
        val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
        val target = writePng(Paths.get("build", "visual-review"), name, bitmap)
        assertTrue("capture $name looks blank", java.nio.file.Files.size(target) > 4_000)
        println("VISUAL_REVIEW: $name ${java.nio.file.Files.size(target)} bytes")
    }

    /** Runs [prepare] with the clock live (scrolls and other animated actions need
     *  it), pauses, fires [fire], and captures the contract's probe times through
     *  the 450 ms window, then settles. */
    private fun captureFrames(label: String, prepare: () -> Unit = {}, fire: () -> Unit) {
        prepare()
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        fire()
        rule.mainClock.advanceTimeByFrame()
        shotAt("$label-000ms")
        var at = 0L
        for (probe in listOf(50L, 133L, 225L, 450L)) {
            rule.mainClock.advanceTimeBy(probe - at)
            at = probe
            rule.waitForIdle()
            shotAt("$label-${probe.toString().padStart(3, '0')}ms")
        }
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        rule.mainClock.autoAdvance = true
    }

    private fun gestureInput(): DirectNavigationEventInput {
        val owner = rule.activity as NavigationEventDispatcherOwner
        val input = DirectNavigationEventInput()
        rule.runOnIdle { owner.navigationEventDispatcher.addInput(input) }
        return input
    }

    private fun progressHalfway(input: DirectNavigationEventInput) {
        rule.runOnIdle {
            input.backStarted(NavigationEvent(progress = 0f, swipeEdge = NavigationEvent.EDGE_LEFT))
            input.backProgressed(
                NavigationEvent(progress = 0.5f, swipeEdge = NavigationEvent.EDGE_LEFT)
            )
        }
        rule.waitForIdle()
    }

    fun captureForward() {
        rule.awaitDisplayedText("Health")
        captureFrames(
            label = "nav-forward",
            prepare = {
                rule.onNodeWithTag("health-shopping-list-row").performScrollTo()
                // The overlay suite bar covers the row after a plain scroll, so the
                // tap would land on the bar (same contract as AdaptiveNavTest).
                rule.scrollPastSuiteBar()
            },
            fire = { rule.onNodeWithTag("health-shopping-list-row").performClick() },
        )
    }

    fun captureTabBackward() {
        rule.awaitDisplayedText("Health")
        captureFrames(label = "nav-tab-backward") {
            rule.onNodeWithText("Chats").performClick()
        }
    }

    fun captureTabForward() {
        rule.awaitDisplayedText("Health")
        captureFrames(label = "nav-tab-forward") {
            rule.onNodeWithText("Settings").performClick()
        }
    }

    fun captureBackward() {
        rule.awaitDisplayedText("Health")
        rule.onNodeWithTag("health-shopping-list-row").performScrollTo()
        rule.scrollPastSuiteBar()
        rule.onNodeWithTag("health-shopping-list-row").performClick()
        rule.awaitDisplayedText("Shopping list")
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        captureFrames(label = "nav-backward") {
            rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        }
    }

    fun capturePredictiveParent() {
        rule.awaitDisplayedText("Health")
        rule.onNodeWithTag("health-shopping-list-row").performScrollTo()
        rule.scrollPastSuiteBar()
        rule.onNodeWithTag("health-shopping-list-row").performClick()
        rule.awaitDisplayedText("Shopping list")
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        val input = gestureInput()
        progressHalfway(input)
        shotAt("nav-predictive-parent-050pct")
        rule.runOnIdle { input.backCancelled() }
        rule.waitForIdle()
    }

    fun capturePredictiveParentCommitTail() {
        rule.awaitDisplayedText("Health")
        rule.onNodeWithTag("health-shopping-list-row").performScrollTo()
        rule.scrollPastSuiteBar()
        rule.onNodeWithTag("health-shopping-list-row").performClick()
        rule.awaitDisplayedText("Shopping list")
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        val input = gestureInput()
        progressHalfway(input)
        val preview = rule.onRoot().captureToImage().asAndroidBitmap()
        rule.mainClock.autoAdvance = false
        rule.runOnIdle { input.backCompleted() }
        // Let NavDisplay observe the committed scene and start its seek loop before
        // advancing the transition clock.
        rule.waitForIdle()
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        // Half a gesture plus 200 ms continues the emphasized tweens well past
        // fraction 0.9; the destination finishes settling before NavDisplay
        // disposes the exit.
        rule.mainClock.advanceTimeBy(200)
        rule.waitForIdle()
        val tail = rule.onRoot().captureToImage().asAndroidBitmap()
        assertFalse("the commit tail must differ from the 50% preview", preview.sameAs(tail))
        shotAt("nav-predictive-parent-committail")
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        rule.mainClock.autoAdvance = true
    }

    fun capturePredictiveHero() {
        rule.runOnIdle { App.graph.nutritionRepo.setGoals { it.copy(dailyCalories = 2000.0) } }
        rule.awaitDisplayedText("Health")
        rule.waitUntil { rule.onAllNodesWithTag("health-hero").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("health-hero").performClick()
        rule.awaitDisplayedText("Diary")
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        val input = gestureInput()
        progressHalfway(input)
        shotAt("nav-predictive-hero-050pct")
        rule.runOnIdle { input.backCancelled() }
        rule.waitForIdle()
    }

    fun capturePredictiveTab() {
        rule.awaitDisplayedText("Health")
        rule.onNodeWithText("Chats").performClick()
        rule.awaitDisplayedText("No chats yet")
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        val input = gestureInput()
        progressHalfway(input)
        shotAt("nav-predictive-tab-050pct")
        rule.runOnIdle { input.backCancelled() }
        rule.waitForIdle()
    }

    fun captureHeroCarry() {
        rule.runOnIdle { App.graph.nutritionRepo.setGoals { it.copy(dailyCalories = 2000.0) } }
        rule.awaitDisplayedText("Health")
        rule.waitUntil { rule.onAllNodesWithTag("health-hero").fetchSemanticsNodes().isNotEmpty() }
        captureFrames(label = "nav-hero") {
            rule.onNodeWithTag("health-hero").performClick()
        }
        rule.awaitDisplayedText("Diary")
    }

    fun captureWideChatOpen() {
        val chat = App.graph.chatStore.create()
        App.graph.chatStore.rename(chat.id, "Rail review chat")
        App.graph.chatStore.appendMessage(chat.id, StoredMessage(role = "user", text = "hi"))
        rule.awaitDisplayedText("Chats")
        rule.onNodeWithText("Chats").performClick()
        rule.awaitDisplayedText("Rail review chat")
        captureFrames(label = "nav-wide-chat") {
            rule.onNodeWithText("Rail review chat").performClick()
        }
    }
}

@RunWith(VisualReviewGate::class)
@Config(sdk = [34], qualifiers = "w412dp-h892dp")
class NavTransitionsVisualReview : NavTransitionsReviewBase() {

    @Suppress("unused")
    private val seedOnboardingDone =
        OnboardingPrefs.setDone(ApplicationProvider.getApplicationContext<Context>())

    @Test
    fun forward() = captureForward()

    @Test
    fun tabBackward() = captureTabBackward()

    @Test
    fun tabForward() = captureTabForward()

    @Test
    fun backward() = captureBackward()

    @Test
    fun predictiveParent() = capturePredictiveParent()

    @Test
    fun predictiveParentCommitTail() = capturePredictiveParentCommitTail()

    @Test
    fun predictiveHero() = capturePredictiveHero()

    @Test
    fun predictiveTab() = capturePredictiveTab()

    @Test
    fun heroCarry() = captureHeroCarry()
}

@RunWith(VisualReviewGate::class)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp")
class NavTransitionsWideVisualReview : NavTransitionsReviewBase() {

    @Suppress("unused")
    private val seedOnboardingDone =
        OnboardingPrefs.setDone(ApplicationProvider.getApplicationContext<Context>())

    @Test
    fun wideChatOpen() = captureWideChatOpen()
}
