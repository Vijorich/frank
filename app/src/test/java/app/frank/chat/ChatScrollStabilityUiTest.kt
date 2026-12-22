package app.frank.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.chatvm.ChatViewModel
import app.frank.chatvm.ChatVmDepsHarness
import app.frank.chatvm.chatVmOkEngine
import app.frank.db.TestDb
import app.frank.db.TestStores
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChatScrollStabilityUiTest {

    @get:Rule
    val rule = createComposeRule()

    private fun seededStore(): Pair<ChatStore, String> {
        val dir = File(
            System.getProperty("java.io.tmpdir"),
            "chatscroll_${System.nanoTime()}"
        ).apply { mkdirs() }
        val store = TestStores.chat(TestDb.forDir(dir), File(dir, "chats"))
        val chat = store.create()
        fun append(role: String, text: String, t: Long) {
            store.appendMessage(chat.id, StoredMessage(role = role, text = text, createdAt = t))
        }
        append("user", "First question", 1L)
        append("assistant", "Short reply one.", 2L)
        append("user", "Second question", 3L)
        append(
            "assistant",
            ("A long reply paragraph that runs well past the bottom of the viewport so the transcript has to scroll. ".repeat(
                2
            ) + "\n\n").repeat(40),
            4L
        )
        append("user", "Third question", 5L)
        append("assistant", "Final reply.", 6L)
        return store to chat.id
    }

    private fun host(store: ChatStore, chatId: String) {
        val harness = ChatVmDepsHarness(chatVmOkEngine())
        // The transcript only renders once the chat can run a turn.
        runBlocking {
            harness.modelSelection.set(null)
            harness.seedConnectedProvider("f", "gpt")
        }
        val runtime = harness.runtime()
        fun newManager() = harness.manager(
            store,
            CoroutineScope(Dispatchers.Main),
            runtimeOverride = runtime,
        )
        rule.setContent {
            Box(Modifier.size(360.dp, 700.dp)) {
                ChatScreen(
                    chatId = chatId,
                    vm = remember(chatId) {
                        ChatViewModel(chatId, store, newManager(), runtime)
                    },
                    deps = remember(chatId) {
                        testChatScreenDeps(
                            store = store,
                            runtime = runtime,
                            vmFactory = { id -> ChatViewModel(id, store, newManager(), runtime) },
                        )
                    },
                )
            }
        }
        rule.waitForIdle()
    }

    @Test
    fun `open at bottom shows newest and no fab`() {
        val (store, chatId) = seededStore()
        host(store, chatId)
        rule.waitForIdle()
        rule.onAllNodesWithText("Final reply.").assertCountEquals(1)
        rule.onNodeWithTag("jumpToBottomFab").assertDoesNotExist()
    }

    /** The transcript holds exactly one bubble with [text]. The ChatTopBar shows the
     *  chat's title, and a chat is titled after its first message, so the same string
     *  legitimately appears in the top bar — match only the bubble inside the list. */
    private fun assertSingleBubbleWithText(text: String) {
        rule.onAllNodesWithText(text)
            .filterToOne(hasAnyAncestor(hasTestTag("chatTranscript")))
            .assertExists()
    }

    @Test
    fun `scrolling into history keeps position and does not teleport`() {
        val (store, chatId) = seededStore()
        host(store, chatId)
        rule.onNodeWithTag("chatTranscript")
            .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -10_000f) }
        rule.waitForIdle()
        assertSingleBubbleWithText("First question")
        rule.onNodeWithTag("jumpToBottomFab").assertExists()
        rule.mainClock.advanceTimeBy(5_000)
        rule.waitForIdle()
        rule.onNodeWithTag("jumpToBottomFab").assertExists()
        assertSingleBubbleWithText("First question")
    }

    @Test
    fun `scrolling back to bottom hides fab and shows newest`() {
        val (store, chatId) = seededStore()
        host(store, chatId)
        rule.onNodeWithTag("chatTranscript")
            .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -10_000f) }
        rule.waitForIdle()
        rule.onNodeWithTag("jumpToBottomFab").assertExists()
        rule.onNodeWithTag("chatTranscript")
            .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 10_000f) }
        rule.waitForIdle()
        rule.onNodeWithTag("jumpToBottomFab").assertDoesNotExist()
        rule.onAllNodesWithText("Final reply.").assertCountEquals(1)
    }
}
