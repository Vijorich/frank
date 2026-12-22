package app.frank.visual

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import app.frank.ui.rememberScreenSnackbar
import androidx.compose.material3.Surface
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.frank.chat.ChatMessagesList
import app.frank.chat.ChatSession
import app.frank.chat.StoredMessage
import app.frank.chatvm.RunStatus
import app.frank.chatwidgets.BundledWidgetUris
import app.frank.chatwidgets.WidgetNav
import java.time.LocalDate
import org.junit.Rule
import org.junit.runner.RunWith
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * The chat turn rhythm at the review default size: one user message plus its
 * process rows and answer as one block, collapsed/expanded, continued into the
 * next turn, the multi-round expansion, the wide window and the running state.
 *
 * Opt-in: the [VisualReviewGate] runner fires zero test events unless
 * VISUAL_REVIEW is set (see [ReviewDevice] for the matrix classes).
 */
@RunWith(VisualReviewGate::class)
@Config(sdk = [34], qualifiers = "w412dp-h892dp")
class ChatTurnsVisualReview {

    @get:Rule
    val rule = createComposeRule()

    // Chat turn rhythm: one user message plus its process rows and answer is one
    // block; the next turn starts on the wider seam.

    private fun chatTurnMessages(): List<StoredMessage> {
        val today = LocalDate.now()
        val user = StoredMessage(
            id = "u1",
            role = StoredMessage.ROLE_USER,
            text = "Log breakfast: Greek yogurt and berries",
            createdAt = 1_000,
        )
        val thinking = StoredMessage(
            id = "r1",
            role = StoredMessage.ROLE_ASSISTANT,
            reasoning = "Checking the diary for an existing breakfast entry, then logging the yogurt and berries.",
            createdAt = 2_000,
        )
        val tool = StoredMessage(
            id = "t1",
            role = StoredMessage.ROLE_TOOL,
            text = "Logged 320 kcal",
            widgetUri = BundledWidgetUris.MEAL_LOGGED_WIDGET_URI,
            structuredContent = """{"date":"$today","logged_meal":{"description":"Greek yogurt and berries","meal_type":"breakfast","calories":320}}""",
            createdAt = 3_000,
        )
        val answer = StoredMessage(
            id = "a1",
            role = StoredMessage.ROLE_ASSISTANT,
            text = "Logged breakfast: **320 kcal** and 22 g protein. " +
                "You still have room for a proper lunch.",
            createdAt = 4_000,
        )
        return listOf(user, thinking, tool, answer)
    }

    private fun setChatTranscript(
        messages: List<StoredMessage>,
        runStatus: RunStatus = RunStatus.Idle,
        streamingId: String? = null,
    ) {
        rule.setContent {
            ReviewChrome {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    ChatMessagesList(
                        loaded = true,
                        chat = ChatSession(),
                        msgs = messages,
                        emptyChatActive = false,
                        padding = PaddingValues(0.dp),
                        liveWidgets = messages.filter { it.widgetUri != null }
                            .map { it.id }.toSet(),
                        onWidgetExpand = {},
                        streamingId = streamingId,
                        lastErrorId = null,
                        runStatus = runStatus,
                        vmIsRunning = runStatus.running,
                        snackbar = rememberScreenSnackbar(),
                        clipboard = LocalClipboard.current,
                        clipLabel = "Frank",
                        snackCopied = "Copied",
                        snackWaitReply = "Wait",
                        waitReplyHintShown = true,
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

    @Test
    fun `chat turn collapsed`() {
        setChatTranscript(chatTurnMessages())
        rule.snap("chat_turn_collapsed")
    }

    @Test
    fun `chat turn expanded`() {
        setChatTranscript(chatTurnMessages())
        rule.onNodeWithTag("turnProcessSummary_u1").performClick()
        rule.snap("chat_turn_expanded")
    }

    @Test
    @Config(qualifiers = "w840dp-h900dp")
    fun `chat turn expanded wide`() {
        setChatTranscript(chatTurnMessages())
        rule.onNodeWithTag("turnProcessSummary_u1").performClick()
        rule.snap("chat_turn_expanded_wide")
    }

    @Test
    fun `chat turn plain`() {
        setChatTranscript(
            listOf(
                StoredMessage(
                    id = "u1",
                    role = StoredMessage.ROLE_USER,
                    text = "What should I eat tonight?",
                    createdAt = 1_000,
                ),
                StoredMessage(
                    id = "a1",
                    role = StoredMessage.ROLE_ASSISTANT,
                    text = "Something with lentils: a warm soup keeps the prep short.",
                    createdAt = 2_000,
                ),
                StoredMessage(
                    id = "u2",
                    role = StoredMessage.ROLE_USER,
                    text = "And for breakfast?",
                    createdAt = 3_000,
                ),
                StoredMessage(
                    id = "a2",
                    role = StoredMessage.ROLE_ASSISTANT,
                    text = "Greek yogurt with berries and a spoon of granola.",
                    createdAt = 4_000,
                ),
            )
        )
        rule.snap("chat_turn_plain")
    }

    @Test
    fun `chat turn multi round expanded`() {
        val user = StoredMessage(
            id = "u1",
            role = StoredMessage.ROLE_USER,
            text = "Plan the rest of my day",
            createdAt = 1_000,
        )
        setChatTranscript(
            listOf(
                user,
                StoredMessage(
                    id = "r1",
                    role = StoredMessage.ROLE_ASSISTANT,
                    reasoning = "Reading the diary and the remaining macro budget.",
                    createdAt = 2_000,
                ),
                StoredMessage(
                    id = "t1",
                    role = StoredMessage.ROLE_TOOL,
                    text = "Diary read",
                    createdAt = 3_000,
                ),
                StoredMessage(
                    id = "r2",
                    role = StoredMessage.ROLE_ASSISTANT,
                    reasoning = "Checking the pantry before suggesting dinner.",
                    createdAt = 4_000,
                ),
                StoredMessage(
                    id = "t2",
                    role = StoredMessage.ROLE_TOOL,
                    text = "Pantry read",
                    createdAt = 5_000,
                ),
                StoredMessage(
                    id = "a1",
                    role = StoredMessage.ROLE_ASSISTANT,
                    text = "Dinner: lentil soup, then a yogurt bowl if protein is still short.",
                    createdAt = 6_000,
                ),
            )
        )
        rule.onNodeWithTag("turnProcessSummary_u1").performClick()
        rule.snap("chat_turn_multi_round_expanded")
    }

    @Test
    fun `chat turn running`() {
        val messages = chatTurnMessages().map {
            if (it.id == "a1") it.copy(text = "Logged breakfast: **320 kcal**", createdAt = 4_000) else it
        }
        setChatTranscript(
            messages,
            runStatus = RunStatus.Thinking("thinking"),
            streamingId = "a1",
        )
        rule.snap("chat_turn_running")
    }
}
