package app.frank.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import app.frank.ui.rememberScreenSnackbar
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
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
 * Jump-to-bottom must end on the end of the content even when the newest message is
 * taller than the viewport, and it must be one animation: aiming at a non-existent
 * item index made the list stop near the bottom and then finish in a second, near
 * instant loop.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChatFabScrollUiTest {

    @get:Rule
    val rule = createComposeRule()

    private fun messages(): List<StoredMessage> {
        val tall = ("A long reply paragraph that runs past the bottom of the viewport. ".repeat(2) + "\n\n")
            .repeat(40) + "\n\nTAIL MARKER"
        return buildList {
            repeat(40) {
                add(StoredMessage(role = "user", text = "Question $it"))
                add(StoredMessage(role = "assistant", text = "Reply $it"))
            }
            add(StoredMessage(role = "user", text = "Last question"))
            add(StoredMessage(role = "assistant", text = tall))
        }
    }

    @Test
    fun `fab from far up lands at the end of a tall newest message`() {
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
                    padding = PaddingValues(bottom = 80.dp),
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
        rule.onNodeWithTag("chatTranscript")
            .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -1_000_000f) }
        rule.waitForIdle()
        rule.onNodeWithTag("jumpToBottomFab").assertExists()
        assertNotAtContentEnd(state)
        rule.onNodeWithTag("jumpToBottomFab").performClick()
        rule.waitForIdle()
        assertAtContentEnd(state)
        rule.onNodeWithTag("jumpToBottomFab").assertDoesNotExist()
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
            "the newest item is already laid out at the end",
            last.index < info.totalItemsCount - 1,
        )
    }
}
