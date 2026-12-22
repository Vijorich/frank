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
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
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
 * A streamed reply grows inside one message id, so the "new message" follow never
 * fires for it. While the reader is following, the transcript must pin the reply's
 * own tail; once the reader drags into history it must never yank them back. The
 * latch re-arms on three edges — a gesture settling at the bottom, the reader's own
 * new message, and the jump-to-bottom action — and each re-arm is pinned here by a
 * subsequent growth that must land at the tail again.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChatStreamFollowUiTest {

    @get:Rule
    val rule = createComposeRule()

    private val streamingId = "stream-1"

    private fun history(): List<StoredMessage> = buildList {
        repeat(30) {
            add(StoredMessage(id = "u$it", role = "user", text = "Question $it"))
            add(StoredMessage(id = "a$it", role = "assistant", text = "Reply $it"))
        }
        add(StoredMessage(id = "last-user", role = "user", text = "Final question"))
    }

    private fun tallSuffix() =
        "A streamed line that runs past the bottom of the viewport.\n\n".repeat(40)

    private fun host(
        text: () -> String,
        state: (LazyListState) -> Unit,
        extra: () -> List<StoredMessage> = { emptyList() },
    ) {
        rule.setContent {
            Box(Modifier.size(360.dp, 700.dp)) {
                val listState = rememberLazyListState()
                state(listState)
                val streamed = text()
                ChatMessagesList(
                    loaded = true,
                    chat = ChatSession(title = "Chat"),
                    msgs = history() + StoredMessage(
                        id = streamingId,
                        role = "assistant",
                        text = streamed,
                    ) + extra(),
                    emptyChatActive = false,
                    padding = PaddingValues(bottom = 80.dp),
                    liveWidgets = emptySet(),
                    onWidgetExpand = {},
                    streamingId = streamingId,
                    lastErrorId = null,
                    runStatus = RunStatus.Idle,
                    vmIsRunning = true,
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
    }

    @Test
    fun `streaming growth keeps the reply tail at the content end`() {
        var text by mutableStateOf("Start. ")
        lateinit var state: LazyListState
        host(text = { text }, state = { state = it })
        rule.waitForIdle()
        assertAtContentEnd(state)

        text = "Start. " + tallSuffix()
        rule.waitForIdle()

        assertAtContentEnd(state)
    }

    @Test
    fun `a reader who dragged into history is not yanked back by growth`() {
        var text by mutableStateOf("Start. ")
        lateinit var state: LazyListState
        host(text = { text }, state = { state = it })
        rule.waitForIdle()

        rule.onNodeWithTag("chatTranscript").performTouchInput { swipeDown() }
        rule.waitForIdle()
        assertNotAtContentEnd(state)

        text = "Start. " + tallSuffix()
        rule.waitForIdle()

        // The follow latch was disarmed by the drag: growth must not scroll.
        assertNotAtContentEnd(state)
    }

    /**
     * Re-arm edge 1: a gesture that settles back at the bottom. The disarm is a
     * drag; scrolling back to the content end with another drag settles with
     * `isScrollInProgress == false` at the bottom, which re-arms the latch.
     */
    @Test
    fun `a settle back at the bottom re-arms the tail follow`() {
        var text by mutableStateOf("Start. ")
        lateinit var state: LazyListState
        host(text = { text }, state = { state = it })
        rule.waitForIdle()

        rule.onNodeWithTag("chatTranscript").performTouchInput { swipeDown() }
        rule.waitForIdle()
        assertNotAtContentEnd(state)

        settleToBottom(state)

        text = "Start. " + tallSuffix()
        rule.waitForIdle()

        assertAtContentEnd(state)
    }

    /**
     * Re-arm edge 2: the reader's own new message. Sending is an explicit "follow
     * me" gesture, so appending a user message re-arms the latch even though the
     * reader had dragged into history. The subsequent growth is on the content
     * tail, the same growth the no-yank test proves stays put while disarmed.
     */
    @Test
    fun `the readers own new message re-arms the tail follow`() {
        var text by mutableStateOf("Start. ")
        var ownText by mutableStateOf("")
        lateinit var state: LazyListState
        host(
            text = { text },
            state = { state = it },
            extra = {
                if (ownText.isEmpty()) {
                    emptyList()
                } else {
                    listOf(StoredMessage(id = "mine", role = "user", text = ownText))
                }
            },
        )
        rule.waitForIdle()

        rule.onNodeWithTag("chatTranscript").performTouchInput { swipeDown() }
        rule.waitForIdle()
        assertNotAtContentEnd(state)

        ownText = "A new question"
        rule.waitForIdle()
        assertAtContentEnd(state)

        // The reply keeps arriving at the content end; the re-armed latch must
        // pin its tail again.
        ownText = "A new question " + tallSuffix()
        rule.waitForIdle()

        assertAtContentEnd(state)
    }

    /**
     * Re-arm edge 3: the jump-to-bottom action. Tapping it is an explicit
     * "follow the stream" choice, so the latch re-arms and the next growth is
     * pinned.
     */
    @Test
    fun `the jump to bottom action re-arms the tail follow`() {
        var text by mutableStateOf("Start. ")
        lateinit var state: LazyListState
        host(text = { text }, state = { state = it })
        rule.waitForIdle()

        rule.onNodeWithTag("chatTranscript").performTouchInput { swipeDown() }
        rule.waitForIdle()
        assertNotAtContentEnd(state)

        rule.onNodeWithTag("jumpToBottomFab").performClick()
        rule.waitForIdle()
        assertAtContentEnd(state)

        text = "Start. " + tallSuffix()
        rule.waitForIdle()

        assertAtContentEnd(state)
    }

    /** Drag toward the end until the content cannot scroll forward any more. */
    private fun settleToBottom(state: LazyListState) {
        repeat(20) {
            if (!state.canScrollForward) return
            rule.onNodeWithTag("chatTranscript").performTouchInput { swipeUp() }
            rule.waitForIdle()
        }
        assertTrue("expected a gesture to settle at the content end", !state.canScrollForward)
    }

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

    private fun assertNotAtContentEnd(state: LazyListState) {
        val info = state.layoutInfo
        val last = info.visibleItemsInfo.lastOrNull() ?: error("no visible items")
        assertTrue(
            "expected the transcript to stay in history, last visible index ${last.index}",
            last.index < info.totalItemsCount - 1,
        )
    }
}
