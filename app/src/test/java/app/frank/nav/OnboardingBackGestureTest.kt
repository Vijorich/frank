package app.frank.nav

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.App
import app.frank.MainActivity
import app.frank.SettingsDataStore
import app.frank.onboarding.OnboardingPrefs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Fresh install on the real activity: the wizard sits on the start tab's stack,
 * so NavDisplay's own back handler is enabled under it. The wizard's first-page
 * handler must outrank it: the gesture shows no preview of the Health hub (the
 * user cannot reach it from here) and committing exits the app.
 *
 * Onboarding is deliberately not seeded done, unlike the other real-activity
 * navigation tests.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class OnboardingBackGestureTest {

    /**
     * Both methods must start from a fresh install. `OnboardingPrefs` mirrors the
     * done flag in a process-wide singleton, so a previous method's completion
     * would otherwise skip the wizard; clear both disk and mirror before the
     * compose rule launches the activity.
     */
    @Suppress("unused")
    private val freshInstall = run {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        runBlocking {
            SettingsDataStore.of(ctx, OnboardingPrefs.FILE_NAME)
                .editNow { it.remove(OnboardingPrefs.keyDone) }
        }
        OnboardingPrefs.reset(ctx)
    }

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    @Before
    fun waitForStores() {
        rule.waitUntil(timeoutMillis = 10_000) { App.graph.appStartup.dataReady.value }
    }

    @Test
    fun `first wizard screen shows no hub preview and commit exits the app`() {
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodesWithTag("wizard-next").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("health-profile-row").assertDoesNotExist()

        val owner = rule.activity as NavigationEventDispatcherOwner
        val input = DirectNavigationEventInput()
        rule.runOnIdle { owner.navigationEventDispatcher.addInput(input) }
        rule.runOnIdle {
            input.backStarted(
                NavigationEvent(progress = 0f, swipeEdge = NavigationEvent.EDGE_LEFT)
            )
            input.backProgressed(
                NavigationEvent(progress = 0.5f, swipeEdge = NavigationEvent.EDGE_LEFT)
            )
        }
        rule.waitForIdle()

        // Mid-gesture: the hub under the wizard never composes, and the wizard
        // stays full-bleed on the Intent page.
        rule.onNodeWithTag("health-profile-row").assertDoesNotExist()
        rule.onNodeWithTag("wizard-next").assertIsDisplayed()
        rule.onNodeWithTag("wizard-restore-backup").assertIsDisplayed()

        rule.runOnIdle { input.backCompleted() }
        rule.waitForIdle()
        assertTrue("First-screen back must exit the app", rule.activity.isFinishing)
    }
}
