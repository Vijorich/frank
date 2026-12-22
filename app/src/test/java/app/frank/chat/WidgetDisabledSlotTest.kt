package app.frank.chat

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.App
import app.frank.chatwidgets.BundledWidgetUris
import app.frank.settings.UiPrefs
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The widget on/off switch in Settings reads through [UiPrefs.widgetsEnabled]; a
 * stored message with a known bundled URI must render the disabled hint in that
 * case, never the card and never the unknown-URI note.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class WidgetDisabledSlotTest {

    @get:Rule
    val rule = createComposeRule()

    /**
     * The prefs instance [app.frank.chat.WidgetSlot] will actually read. Robolectric
     * reuses the class loader across classes in one JVM, so a widget-rendering test
     * that ran earlier may have built App.graph with THAT class's Application —
     * writing UiPrefs.get(current app) is then invisible to the slot. Route every
     * read/write through the same instance the slot resolves.
     */
    private fun slotPrefs(): UiPrefs =
        if (App.graphInitialized) App.graph.uiPrefs
        else UiPrefs.get(RuntimeEnvironment.getApplication())

    @After
    fun reEnableWidgets() {
        // Reset so a later test in the same class (or a later class sharing the
        // graph) never starts from the off state.
        slotPrefs().setWidgetsEnabled(true)
    }

    @Test
    fun `a known bundled widget renders the disabled hint when widgets are off`() {
        slotPrefs().setWidgetsEnabled(false)

        rule.setContent {
            MessageBubble(
                StoredMessage(
                    role = "tool",
                    toolName = "get_goal_progress",
                    text = "ok",
                    widgetUri = BundledWidgetUris.GOAL_PROGRESS_WIDGET_URI,
                    structuredContent = """{"date":"2026-07-10","meal_count":5,"water_entries":6,"goals":{"calories":2200},"totals":{"calories":1980}}""",
                )
            )
        }
        rule.waitForIdle()

        rule.onNodeWithTag("widgetDisabled").assertExists()
        // The hint names the widget it stands in for.
        rule.onNodeWithText("Goal progress (widgets are off in Settings)").assertExists()
        rule.onNodeWithTag("widget-goal-progress").assertDoesNotExist()
        rule.onNodeWithTag("widgetUnavailable").assertDoesNotExist()
    }

    @Test
    fun `the same message renders the card when widgets are on`() {
        rule.setContent {
            MessageBubble(
                StoredMessage(
                    role = "tool",
                    toolName = "get_goal_progress",
                    text = "ok",
                    widgetUri = BundledWidgetUris.GOAL_PROGRESS_WIDGET_URI,
                    structuredContent = """{"date":"2026-07-10","meal_count":5,"water_entries":6,"goals":{"calories":2200},"totals":{"calories":1980}}""",
                )
            )
        }
        rule.waitForIdle()

        rule.onNodeWithTag("widget-goal-progress").assertExists()
        rule.onNodeWithTag("widgetDisabled").assertDoesNotExist()
    }
}
