package app.frank.nav

import android.content.Context
import android.provider.Settings
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.App
import app.frank.MainActivity
import app.frank.awaitDisplayedText
import app.frank.chat.StoredMessage
import app.frank.onboarding.OnboardingPrefs
import app.frank.settings.NavLabelMode
import app.frank.settings.StartDestination
import app.frank.scrollPastSuiteBar
import app.frank.suiteItemMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

abstract class AdaptiveNavBase {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    @Before
    fun waitForStores() {
        // dataReady is real IO (DB open + store warm-up): the compose rule's 1s default
        // loses on a loaded 2-fork machine; 10s keeps the bound without the landmine.
        rule.waitUntil(timeoutMillis = 10_000) { App.graph.appStartup.dataReady.value }
    }

    /** The suite item for a tab, whether it renders as text (bar, labeled rail) or as
     *  an icon's content description (collapsed rail). */
    protected fun suiteItemNodes(label: String) = rule.onAllNodes(
        SemanticsMatcher("suite item $label") { node ->
            val config = node.config
            (config.contains(SemanticsProperties.Text) &&
                config[SemanticsProperties.Text].any { it.text == label }) ||
                (config.contains(SemanticsProperties.ContentDescription) &&
                    config[SemanticsProperties.ContentDescription].any { it == label })
        }
    )
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp")
class TwoPaneListDetailTest : AdaptiveNavBase() {

    @Suppress("unused")
    private val seedOnboardingDone =
        OnboardingPrefs.setDone(ApplicationProvider.getApplicationContext<Context>())

    @Test
    fun `wide window shows detail placeholder beside list`() {
        rule.awaitDisplayedText("Chats")
        rule.onNodeWithText("Chats").performClick()
        // First-frame race under load: the placeholder can sit in the semantics tree a
        // frame before the detail pane is laid out — poll the display state itself.
        rule.awaitDisplayedText("Select a chat to start talking")
        rule.awaitDisplayedText("Chats")
    }

    @Test
    fun `wide window hides the rail when opening a chat`() {
        val chat = App.graph.chatStore.create()
        App.graph.chatStore.rename(chat.id, "Wide rail chat")
        App.graph.chatStore.appendMessage(chat.id, StoredMessage(role = "user", text = "hi"))

        rule.awaitDisplayedText("Chats")
        rule.onNodeWithText("Chats").performClick()
        rule.awaitDisplayedText("Wide rail chat")
        rule.waitForIdle()

        rule.mainClock.autoAdvance = false
        rule.onNodeWithText("Wide rail chat").performClick()
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(150)
        rule.waitForIdle()
        // The overlay rail slides away on the suite spring over the scene's first
        // frames: the item is still composed mid-slide and leaves once the spring
        // settles (user decision 2026-12-07 replacing the 2026-12-03 snap).
        assertTrue(
            "the rail must still be composed mid-slide",
            rule.onAllNodes(suiteItemMatcher("Chats")).fetchSemanticsNodes().isNotEmpty(),
        )
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        rule.mainClock.autoAdvance = true

        // A chat with messages keeps its transcript readable while no provider is
        // connected, with the setup banner in place of the composer.
        rule.onNodeWithTag("chatNoProviderBanner").assertIsDisplayed()
        assertTrue(
            "a chat detail must not show the rail",
            rule.onAllNodes(suiteItemMatcher("Chats")).fetchSemanticsNodes().isEmpty()
        )
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SinglePaneCompactTest : AdaptiveNavBase() {

    @Suppress("unused")
    private val seedOnboardingDone =
        OnboardingPrefs.setDone(ApplicationProvider.getApplicationContext<Context>())

    @Test
    fun `compact window is single pane no placeholder`() {
        rule.awaitDisplayedText("Chats")
        rule.onNodeWithText("Chats").performClick()
        rule.onNodeWithText("Select a chat to start talking").assertDoesNotExist()
        rule.awaitDisplayedText("Chats")
    }

    @Test
    fun `ai features off hides the chats tab and ignores chat deep links`() {
        rule.awaitDisplayedText("Health")
        try {
            rule.runOnIdle { App.graph.uiPrefs.setAiFeaturesEnabled(false) }
            rule.waitUntil(5_000) {
                rule.onAllNodes(suiteItemMatcher("Chats")).fetchSemanticsNodes().isEmpty()
            }
            rule.runOnIdle { AppDeepLinks.submit(AppDeepLinks.Target.ChatList()) }
            rule.waitForIdle()
            rule.awaitDisplayedText("Health")
            assertTrue(rule.onAllNodes(suiteItemMatcher("Chats")).fetchSemanticsNodes().isEmpty())
        } finally {
            rule.runOnIdle { App.graph.uiPrefs.setAiFeaturesEnabled(true) }
        }
    }

    @Test
    fun `toggling ai features keeps the destination with a chats start destination`() {
        rule.awaitDisplayedText("Health")
        try {
            rule.runOnIdle { App.graph.uiPrefs.setStartDestination(StartDestination.CHATS) }
            rule.awaitDisplayedText("No chats yet")
            rule.onNode(suiteItemMatcher("Settings")).performClick()
            rule.awaitDisplayedText("Appearance")
            rule.runOnIdle { App.graph.uiPrefs.setAiFeaturesEnabled(false) }
            rule.waitUntil(5_000) {
                rule.onAllNodes(suiteItemMatcher("Chats")).fetchSemanticsNodes().isEmpty()
            }
            rule.awaitDisplayedText("Appearance")
            rule.runOnIdle { App.graph.uiPrefs.setAiFeaturesEnabled(true) }
            rule.waitUntil(5_000) {
                rule.onAllNodes(suiteItemMatcher("Chats")).fetchSemanticsNodes().isNotEmpty()
            }
            rule.awaitDisplayedText("Appearance")
        } finally {
            rule.runOnIdle {
                App.graph.uiPrefs.setAiFeaturesEnabled(true)
                App.graph.uiPrefs.setStartDestination(StartDestination.HEALTH)
            }
        }
    }

    @Test
    fun `compact tab switch keeps the bar through the fade`() {
        rule.awaitDisplayedText("Health")
        rule.mainClock.autoAdvance = false
        rule.onNodeWithText("Chats").performClick()
        rule.mainClock.advanceTimeBy(50)
        // Mid tab switch the bar is one steady instance outside the transition:
        // the item never leaves and the incoming scene's content is already there.
        assertTrue(
            "bar item must stay composed mid-fade",
            suiteItemNodes("Chats").fetchSemanticsNodes().isNotEmpty()
        )
        rule.onNodeWithText("No chats yet").assertExists()
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        rule.mainClock.autoAdvance = true
        rule.awaitDisplayedText("No chats yet")
        assertTrue(
            "bar item must stay after the fade",
            suiteItemNodes("Chats").fetchSemanticsNodes().isNotEmpty()
        )
    }

    @Test
    fun `compact tab switch keeps one steady bar while content fades`() {
        rule.awaitDisplayedText("Health")
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        val settledBar = rule.onAllNodes(suiteItemMatcher("Chats"))
            .fetchSemanticsNodes().single().boundsInRoot

        rule.mainClock.autoAdvance = false
        rule.onNodeWithText("Chats").performClick()
        rule.mainClock.advanceTimeBy(60)
        rule.waitForIdle()

        val midFade = rule.onAllNodes(suiteItemMatcher("Chats")).fetchSemanticsNodes()
        assertEquals("the bar must be one instance, not one per scene", 1, midFade.size)
        assertEquals(
            "the bar must not move with the content fade",
            settledBar,
            midFade.single().boundsInRoot,
        )
        rule.onNodeWithText("No chats yet").assertExists()

        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        rule.mainClock.autoAdvance = true
        rule.awaitDisplayedText("No chats yet")
    }

    @Test
    fun `compact push slides the bar away and restores it on back`() {
        rule.awaitDisplayedText("Health")
        rule.onNodeWithTag("health-shopping-list-row").performScrollTo()
        // The root scrolls under the overlay bar: lift the row clear before the tap.
        rule.scrollPastSuiteBar()
        rule.waitForIdle()

        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("health-shopping-list-row").performClick()
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(100)
        rule.waitForIdle()
        // The overlay bar slides away on the suite spring over the scene's first
        // frames: the item is still composed mid-slide and leaves once the spring
        // settles (user decision 2026-12-07 replacing the 2026-12-03 snap).
        assertTrue(
            "the bar must still be composed mid-slide",
            suiteItemNodes("Settings").fetchSemanticsNodes().isNotEmpty(),
        )

        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        rule.mainClock.autoAdvance = true
        rule.awaitDisplayedText("Shopping list")
        assertTrue(
            "a pushed screen must not show the bar",
            suiteItemNodes("Settings").fetchSemanticsNodes().isEmpty()
        )

        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.awaitDisplayedText("Health")
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        assertTrue(
            "the tab root must restore the bar",
            suiteItemNodes("Settings").fetchSemanticsNodes().isNotEmpty()
        )
    }

    @Test
    fun `rapid push and back retargets the bar without duplicating it`() {
        rule.awaitDisplayedText("Health")
        // The root scrolls under the overlay bar: the row must clear it or the
        // tap hits the bar and the test passes vacuously. Scroll actions need the
        // clock, so this happens before autoAdvance freezes it.
        rule.onNodeWithTag("health-shopping-list-row").performScrollTo()
        rule.scrollPastSuiteBar()
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("health-shopping-list-row").performClick()
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(100)
        rule.waitForIdle()
        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(2_000)
        rule.waitForIdle()
        rule.mainClock.autoAdvance = true

        rule.awaitDisplayedText("Health")
        assertEquals(
            "the retargeted suite must remain one instance",
            1,
            rule.onAllNodes(suiteItemMatcher("Settings")).fetchSemanticsNodes().size,
        )
    }

    @Test
    fun `reduced motion hides the bar without a transition delay`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        try {
            rule.awaitDisplayedText("Health")
            rule.onNodeWithTag("health-shopping-list-row").performScrollTo()
            // The root scrolls under the overlay bar: lift the row clear before the tap.
            rule.scrollPastSuiteBar()
            rule.waitForIdle()
            rule.mainClock.autoAdvance = false
            rule.onNodeWithTag("health-shopping-list-row").performClick()
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
            assertTrue(
                "reduced motion must snap instead of translating the bar",
                suiteItemNodes("Settings").fetchSemanticsNodes().isEmpty(),
            )
        } finally {
            rule.mainClock.autoAdvance = true
            Settings.Global.putFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            )
        }
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class NavLabelModeTest : AdaptiveNavBase() {

    @Suppress("unused")
    private val seedOnboardingDone =
        OnboardingPrefs.setDone(ApplicationProvider.getApplicationContext<Context>())

    @Test
    fun `all labels mode shows the destination text`() {
        App.graph.uiPrefs.setNavLabels(NavLabelMode.ALL)
        rule.awaitDisplayedText("Health")
        rule.waitUntil(timeoutMillis = 5_000) {
            suiteItemConfig("Health")?.contains(SemanticsProperties.Text) == true
        }

        val config = suiteItemConfig("Health")!!
        assertTrue(config[SemanticsProperties.Text].any { it.text == "Health" })
        assertFalse(config.contains(SemanticsProperties.ContentDescription))
    }

    @Test
    fun `no labels mode names every destination by its icon`() {
        App.graph.uiPrefs.setNavLabels(NavLabelMode.NONE)
        rule.awaitDisplayedText("Health")
        // The screen title keeps the only visible "Health"; the bar label is gone.
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText("Health").fetchSemanticsNodes().size == 1
        }

        rule.onNodeWithContentDescription("Chats").assertExists()
        rule.onNodeWithContentDescription("Health").assertExists()
        rule.onNodeWithContentDescription("Settings").assertExists()
    }

    private fun suiteItemConfig(label: String) =
        rule.onAllNodes(suiteItemMatcher(label))
            .fetchSemanticsNodes()
            .singleOrNull()
            ?.config
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w800dp-h360dp")
class ShortWindowNavBarTest : AdaptiveNavBase() {

    @Suppress("unused")
    private val seedOnboardingDone =
        OnboardingPrefs.setDone(ApplicationProvider.getApplicationContext<Context>())

    @Test
    fun `short window keeps the wide bar instead of the rail`() {
        rule.awaitDisplayedText("Health")
        val root = rule.onRoot().fetchSemanticsNode().boundsInRoot
        val item = rule.onAllNodes(suiteItemMatcher("Health"))
            .fetchSemanticsNodes()
            .single()
            .boundsInRoot

        assertTrue(
            "a bar item takes a share of the window width; a rail item does not " +
                "(item=${item.width}, root=${root.width})",
            item.width > root.width / 4f,
        )
    }
}
