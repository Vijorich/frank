package app.frank.nav

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.App
import app.frank.MainActivity
import app.frank.awaitTag
import app.frank.awaitText
import app.frank.chat.StoredMessage
import app.frank.onboarding.OnboardingPrefs
import app.frank.settings.StartDestination
import app.frank.scrollPastSuiteBar
import app.frank.suiteItemMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Runs in `serialActivityTest` (fresh JVM per class, no parallel sibling): it waits on
 * the whole app-startup chain, which the nativeruntime/sqlite init race of parallel
 * forks wedged reliably in the shared suite (see CONTRIBUTING.md, Everyday commands).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class NavigationStateRestorationTest {

    @Suppress("unused")
    private val seedOnboardingDone =
        OnboardingPrefs.setDone(ApplicationProvider.getApplicationContext<Context>())

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    @Before
    fun waitForStores() {
        // dataReady is real IO (DB open + store warm-up): the compose rule's 1s default
        // loses on a loaded machine; 10s keeps the bound without the landmine.
        rule.waitUntil(timeoutMillis = 10_000) { App.graph.appStartup.dataReady.value }
        // The deep-link case changes this preference; every case must start from Health.
        rule.runOnIdle { App.graph.uiPrefs.setStartDestination(StartDestination.HEALTH) }
        rule.waitUntil(timeoutMillis = 10_000) {
            rule.onAllNodesWithTag("health-profile-row").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `pushed chat route survives recreation and back still pops`() {
        val chat = App.graph.chatStore.create()
        App.graph.chatStore.rename(chat.id, "Restoration chat")
        App.graph.chatStore.appendMessage(chat.id, StoredMessage(role = "user", text = "hi"))
        rule.awaitText("Chats")
        rule.onNode(suiteItemMatcher("Chats")).performClick()
        // The list picks the new session up through store -> VM -> composition.
        rule.awaitText("Restoration chat")
        rule.onNodeWithText("Restoration chat").assertIsDisplayed()
        rule.onNodeWithText("Restoration chat").performClick()

        // The banner replaces the composer while no provider is connected; it is
        // present once the chat detail is open and survives recreation.
        rule.awaitTag("chatNoProviderBanner")
        rule.onNodeWithTag("chatNoProviderBanner").assertIsDisplayed()

        rule.activityRule.scenario.recreate()

        rule.awaitTag("chatNoProviderBanner")
        rule.onNodeWithTag("chatNoProviderBanner").assertIsDisplayed()

        rule.activity.onBackPressedDispatcher.onBackPressed()
        rule.awaitText("Restoration chat")
        rule.onNodeWithText("Restoration chat").assertIsDisplayed()
    }

    @Test
    fun `deep link after start screen change uses current navigation state`() {
        rule.awaitText("Health")
        rule.runOnIdle {
            App.graph.uiPrefs.setStartDestination(StartDestination.CHATS)
        }
        rule.awaitText("No chats yet")

        rule.runOnIdle { AppDeepLinks.submit(AppDeepLinks.Target.Settings) }

        rule.awaitText("Appearance")
    }

    /** (value, maxValue) of every vertical scroller currently in the tree. */
    private fun scroll(): List<Pair<Float, Float>> =
        rule.onAllNodes(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
        ).fetchSemanticsNodes().map {
            val range = it.config[SemanticsProperties.VerticalScrollAxisRange]
            range.value() to range.maxValue()
        }

    private fun goBack() {
        rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        // Let the pop transition finish so only the restored screen is measured.
        rule.waitUntil { scroll().size == 1 }
    }

    /** The hidden suite changes the root viewport height, so preservation is by
     *  content anchor, not by a pixel offset measured under a different viewport. */
    @Test
    fun `settings scroll survives a pushed screen`() {
        rule.awaitText("Health")
        rule.onNode(suiteItemMatcher("Settings")).performClick()
        rule.awaitText("Settings")
        rule.onNodeWithText("About").performScrollTo()
        // The root scrolls under the overlay bar: lift the row clear before the tap.
        rule.scrollPastSuiteBar()
        rule.onNodeWithText("About").assertIsDisplayed().performClick()
        rule.onNodeWithTag("aboutVersionRow").assertIsDisplayed()
        goBack()
        rule.onNodeWithText("About").assertIsDisplayed()
    }

    @Test
    fun `health scroll survives a pushed screen`() {
        rule.awaitText("Health")
        rule.onNodeWithTag("health-shopping-list-row").performScrollTo()
        // The root scrolls under the overlay bar: lift the row clear before the tap.
        rule.scrollPastSuiteBar()
        rule.onNodeWithTag("health-shopping-list-row").assertIsDisplayed().performClick()
        rule.awaitText("Shopping list")
        goBack()
        rule.onNodeWithTag("health-shopping-list-row").assertIsDisplayed()
    }

    @Test
    fun `nav bar is visible only on tab roots`() {
        rule.awaitText("Health")
        rule.onNodeWithTag("health-shopping-list-row").performScrollTo()
        // The root scrolls under the overlay bar: lift the row clear before the tap.
        rule.scrollPastSuiteBar()
        rule.waitForIdle()
        val rootBounds = rule.onAllNodes(suiteItemMatcher("Settings"))
            .fetchSemanticsNodes().single().boundsInRoot

        rule.onNodeWithTag("health-shopping-list-row").performClick()
        rule.awaitText("Shopping list")
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        assertTrue(
            "the pushed screen must not show the bar",
            rule.onAllNodes(suiteItemMatcher("Settings")).fetchSemanticsNodes().isEmpty(),
        )

        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.awaitText("Health")
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        assertEquals(
            "the tab root must restore the bar at its stable bounds",
            rootBounds,
            rule.onAllNodes(suiteItemMatcher("Settings"))
                .fetchSemanticsNodes().single().boundsInRoot,
        )
    }
}
