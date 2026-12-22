package app.frank.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import app.frank.ui.rememberScreenSnackbar
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.chatvm.RunStatus
import app.frank.chatwidgets.WidgetNav
import app.frank.ui.FrankTheme
import app.frank.settings.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChatTurnCollapseUiTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `completed turn collapses process and expands on tap`() {
        val user = StoredMessage(role = StoredMessage.ROLE_USER, text = "Log lunch")
        val thinking = StoredMessage(
            role = StoredMessage.ROLE_ASSISTANT,
            reasoning = "Checking the diary",
            createdAt = user.createdAt + 1_000,
        )
        val tool = StoredMessage(
            role = StoredMessage.ROLE_TOOL,
            text = "Meal logged",
            widgetUri = "ui://meal",
            createdAt = user.createdAt + 2_000,
        )
        val final = StoredMessage(
            role = StoredMessage.ROLE_ASSISTANT,
            text = "Final answer",
            createdAt = user.createdAt + 3_000,
        )
        val messages = listOf(user, thinking, tool, final)

        setTranscript(messages)

        val summaryTag = "turnProcessSummary_${user.id}"
        rule.onNodeWithTag(summaryTag).assertExists()
        rule.onNodeWithText("Thought for 3s").assertExists()
        rule.onNodeWithText("Used a tool").assertDoesNotExist()
        rule.onNodeWithText("Reasoning").assertDoesNotExist()
        rule.onNodeWithText("Widget: Meal").assertExists()
        rule.onNodeWithText("Final answer").assertExists()

        // Every process row's control surface starts on the same 8dp inset and
        // every answer text lands on the 16dp content line.
        assertEquals(8f, surfaceLeftDp("Thought for 3s"), 0.5f)
        assertEquals(16f, surfaceLeftDp("Final answer"), 0.5f)

        // The summary sits on one symmetric seam from the user bubble to its text.
        val userBottom = bottomOfTag("msgBubble_${user.id}")
        val summaryTop = topDp("Thought for 3s")
        assertEquals(22f, summaryTop - userBottom, 1.5f)

        // Collapsed: the widget panel follows the summary on the same 8dp seam,
        // and the answer follows the panel on that seam too.
        assertEquals(
            8f,
            topOfTag("msgWidget_${tool.id}") - bottomOfTag(summaryTag),
            0.5f
        )
        assertEquals(
            8f,
            topOfTag("msgBubble_${final.id}") - bottomOfTag("msgWidget_${tool.id}"),
            0.5f
        )

        val summaryRowTop = topOfTag(summaryTag)
        rule.onNodeWithTag(summaryTag).performClick()

        rule.onNodeWithText("Used a tool").assertExists()
        rule.onNodeWithText("Reasoning").assertExists()
        rule.onNodeWithText("Widget: Meal").assertExists()
        rule.onNodeWithText("Final answer").assertExists()

        // Expanding changes what is below the summary, never where the summary is.
        assertEquals(summaryRowTop, topOfTag(summaryTag), 0.5f)
        // One row pitch for every process surface, the first detail row included.
        assertEquals(56f, topDp("Reasoning") - topDp("Thought for 3s"), 0.5f)
        assertEquals(56f, topDp("Used a tool") - topDp("Reasoning"), 0.5f)

        assertEquals(8f, surfaceLeftDp("Used a tool"), 0.5f)
        assertEquals(8f, surfaceLeftDp("Reasoning"), 0.5f)
        assertEquals(16f, surfaceLeftDp("Final answer"), 0.5f)
    }

    @Test
    fun `collapsed turn without a widget keeps the process seam tight`() {
        val user = StoredMessage(role = StoredMessage.ROLE_USER, text = "Log lunch")
        val thinking = StoredMessage(
            role = StoredMessage.ROLE_ASSISTANT,
            reasoning = "Checking the diary",
            createdAt = user.createdAt + 1_000,
        )
        val tool = StoredMessage(
            role = StoredMessage.ROLE_TOOL,
            text = "Meal logged",
            createdAt = user.createdAt + 2_000,
        )
        val final = StoredMessage(
            role = StoredMessage.ROLE_ASSISTANT,
            text = "Final answer",
            createdAt = user.createdAt + 3_000,
        )

        setTranscript(listOf(user, thinking, tool, final))

        rule.onNodeWithText("Thought for 3s").assertExists()
        rule.onNodeWithText("Used a tool").assertDoesNotExist()
        rule.onNodeWithText("Final answer").assertExists()

        assertEquals(
            8f,
            topOfTag("msgBubble_${final.id}") - bottomOfTag("turnProcessSummary_${user.id}"),
            0.5f
        )
    }

    @Test
    fun `multi-round turn keeps one pitch from summary to answer`() {
        val user = StoredMessage(role = StoredMessage.ROLE_USER, text = "Plan my day")
        val round1 = StoredMessage(
            role = StoredMessage.ROLE_ASSISTANT,
            reasoning = "Checking the diary",
            createdAt = user.createdAt + 1_000,
        )
        val tool1 = StoredMessage(
            role = StoredMessage.ROLE_TOOL,
            text = "Diary read",
            createdAt = user.createdAt + 2_000,
        )
        val round2 = StoredMessage(
            role = StoredMessage.ROLE_ASSISTANT,
            reasoning = "Checking the pantry",
            createdAt = user.createdAt + 3_000,
        )
        val tool2 = StoredMessage(
            role = StoredMessage.ROLE_TOOL,
            text = "Pantry read",
            createdAt = user.createdAt + 4_000,
        )
        val final = StoredMessage(
            role = StoredMessage.ROLE_ASSISTANT,
            text = "Here is the plan",
            createdAt = user.createdAt + 5_000,
        )

        setTranscript(listOf(user, round1, tool1, round2, tool2, final))

        val summaryTag = "turnProcessSummary_${user.id}"
        val summaryTop = topOfTag(summaryTag)
        assertEquals(
            8f,
            topOfTag("msgBubble_${final.id}") - bottomOfTag(summaryTag),
            0.5f
        )

        rule.onNodeWithTag(summaryTag).performClick()

        assertEquals(summaryTop, topOfTag(summaryTag), 0.5f)
        assertEquals(56f, topDp("Reasoning", 0) - topDp("Thought for 5s"), 0.5f)
        assertEquals(56f, topDp("Used a tool", 0) - topDp("Reasoning", 0), 0.5f)
        assertEquals(56f, topDp("Reasoning", 1) - topDp("Used a tool", 0), 0.5f)
        assertEquals(56f, topDp("Used a tool", 1) - topDp("Reasoning", 1), 0.5f)
    }

    @Test
    fun `reasoning-only final answer stays visible when collapsed`() {
        val user = StoredMessage(role = StoredMessage.ROLE_USER, text = "Hmm")
        val reply = StoredMessage(
            role = StoredMessage.ROLE_ASSISTANT,
            reasoning = "Let me think",
            createdAt = user.createdAt + 1_000,
        )

        setTranscript(listOf(user, reply))

        rule.onNodeWithText("Thought for 1s").assertExists()
        rule.onNodeWithText("Let me think").assertExists()
    }

    @Test
    fun `loading names the chat history being loaded`() {
        setTranscript(emptyList(), loading = true)

        rule.onNodeWithText("Loading chat history").assertIsDisplayed()
        rule.onNodeWithContentDescription("Loading chat history").assertExists()
    }

    private fun setTranscript(messages: List<StoredMessage>, loading: Boolean = false) {
        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                Box(Modifier.size(360.dp, 640.dp)) {
                    ChatMessagesList(
                        loaded = !loading,
                        chat = if (loading) null else ChatSession(),
                        msgs = messages,
                        emptyChatActive = false,
                        padding = PaddingValues(0.dp),
                        liveWidgets = emptySet(),
                        onWidgetExpand = {},
                        streamingId = null,
                        lastErrorId = null,
                        runStatus = RunStatus.Idle,
                        vmIsRunning = false,
                        snackbar = rememberScreenSnackbar(),
                        clipboard = LocalClipboard.current,
                        clipLabel = "Frank",
                        snackCopied = "Copied",
                        snackWaitReply = "Wait",
                        waitReplyHintShown = false,
                        onWaitReplyHintShown = {},
                        onSuggestion = {},
                        onPickPhoto = {},
                        resendLast = {},
                        onRetryOlder = {},
                        onQuote = {},
                        onUserMessageActions = {},
                        suggestions = emptyList(),
                        widgetNav = WidgetNav.NoOp,
                    )
                }
            }
        }
    }

    private fun surfaceLeftDp(text: String): Float =
        rule.onNodeWithText(text).fetchSemanticsNode().boundsInRoot.left / rule.density.density

    private fun topDp(text: String, index: Int = 0): Float =
        rule.onAllNodesWithText(text, useUnmergedTree = true)[index]
            .fetchSemanticsNode().boundsInRoot.top / rule.density.density

    private fun topOfTag(tag: String): Float =
        rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.top / rule.density.density

    private fun bottomOfTag(tag: String): Float =
        rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.bottom / rule.density.density
}
