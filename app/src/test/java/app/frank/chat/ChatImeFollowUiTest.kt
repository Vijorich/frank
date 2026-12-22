package app.frank.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import app.frank.ui.rememberScreenSnackbar
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.chatvm.RunStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The composer + IME inset is the Scaffold's bottom padding. While it animates open
 * (several padding updates in a row) the transcript must keep following the *end of
 * the content*. "Scroll to item index == item count" does not do that when the newest
 * item is taller than the viewport: it lands on that item's start and hides its tail.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChatImeFollowUiTest {

    @get:Rule
    val rule = createComposeRule()

    private fun messages(): List<StoredMessage> {
        // Plain user text: its height must not change between frames (assistant
        // markdown parses asynchronously, which would turn this into a content test).
        val tall = ("A long reply paragraph that runs past the bottom of the viewport. ".repeat(2) + "\n\n")
            .repeat(40) + "\n\nTAIL MARKER"
        return listOf(
            StoredMessage(role = "user", text = "First question"),
            StoredMessage(role = "assistant", text = "Short reply."),
            StoredMessage(role = "user", text = "Second question"),
            StoredMessage(role = "user", text = tall),
        )
    }

    @Test
    fun `an animated keyboard inset keeps the end of the transcript at the bottom`() {
        var bottom by mutableStateOf(0.dp)
        lateinit var state: LazyListState
        rule.setContent {
            Box(Modifier.size(360.dp, 700.dp)) {
                val listState = rememberLazyListState()
                state = listState
                ChatMessagesList(
                    loaded = true,
                    chat = ChatSession(title = "Chat"),
                    msgs = messages(),
                    emptyChatActive = false,
                    padding = PaddingValues(bottom = bottom),
                    liveWidgets = emptySet(),
                    onWidgetExpand = {},
                    streamingId = null,
                    lastErrorId = null,
                    runStatus = RunStatus.Idle,
                    vmIsRunning = false,
                    snackbar = rememberScreenSnackbar(),
                    clipboard = LocalClipboard.current,
                    clipLabel = "Frank",
                    snackCopied = "",
                    snackWaitReply = "",
                    waitReplyHintShown = false,
                    onWaitReplyHintShown = {},
                    onSuggestion = {},
                    onPickPhoto = {},
                    resendLast = {},
                    onRetryOlder = {},
                    onQuote = {},
                    onUserMessageActions = {},
                    listState = listState,
                )
            }
        }
        rule.waitForIdle()
        // The reader is at the bottom (a real scroll, not an index jump), then the
        // keyboard grows in animation steps.
        rule.onNodeWithTag("chatTranscript")
            .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
        rule.waitForIdle()
        assertAtContentEnd(state)
        repeat(4) {
            bottom += 80.dp
            rule.waitForIdle()
            assertAtContentEnd(state)
        }
        rule.onNodeWithTag("jumpToBottomFab").assertDoesNotExist()
    }

    /** The last item's bottom must sit at the viewport end minus its bottom content
     *  padding: that is the real end of the content, not the start of a tall item. */
    private fun assertAtContentEnd(state: LazyListState) {
        val info = state.layoutInfo
        val last = info.visibleItemsInfo.lastOrNull() ?: error("no visible items")
        assertEquals(info.totalItemsCount - 1, last.index)
        val contentEnd = info.viewportEndOffset - info.afterContentPadding
        assertTrue(
            "last item bottom ${last.offset + last.size} is below content end $contentEnd",
            last.offset + last.size <= contentEnd + 1,
        )
    }
}
