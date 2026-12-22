package app.frank.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.awaitUntil
import app.frank.chatvm.ChatViewModel
import app.frank.chatvm.ChatVmDepsHarness
import app.frank.chatvm.chatVmOkEngine
import app.frank.db.TestDb
import app.frank.db.TestStores
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/**
 * The detail pane observes the session instead of reading it once: in the list-detail
 * layout the chat can be deleted from the list pane while this pane stays composed.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChatScreenSessionUiTest {

    @get:Rule
    val rule = createComposeRule()

    private fun host(onBack: () -> Unit): Pair<ChatStore, String> {
        val dir = File(
            System.getProperty("java.io.tmpdir"),
            "chatsession_${System.nanoTime()}"
        ).apply { mkdirs() }
        val store = TestStores.chat(TestDb.forDir(dir), File(dir, "chats"))
        val chat = store.create()
        val harness = ChatVmDepsHarness(chatVmOkEngine())
        val runtime = harness.runtime()
        fun newManager() = harness.manager(
            store,
            CoroutineScope(Dispatchers.Main),
            runtimeOverride = runtime,
        )
        rule.setContent {
            Box(Modifier.size(360.dp, 700.dp)) {
                ChatScreen(
                    chatId = chat.id,
                    vm = remember(chat.id) {
                        ChatViewModel(chat.id, store, newManager(), runtime)
                    },
                    deps = remember(chat.id) {
                        testChatScreenDeps(
                            store = store,
                            runtime = runtime,
                            vmFactory = { id -> ChatViewModel(id, store, newManager(), runtime) },
                        )
                    },
                    onBack = onBack,
                )
            }
        }
        rule.waitForIdle()
        return store to chat.id
    }

    @Suppress("DEPRECATION") // StateRestorationTester has no v2 counterpart yet.
    @Test
    fun `rename dialog survives state restoration`() {
        val dir = File(
            System.getProperty("java.io.tmpdir"),
            "chatrename_${System.nanoTime()}",
        ).apply { mkdirs() }
        val store = TestStores.chat(TestDb.forDir(dir), File(dir, "chats"))
        val chat = store.create()
        val harness = ChatVmDepsHarness(chatVmOkEngine())
        val runtime = harness.runtime()
        fun newManager() = harness.manager(
            store,
            CoroutineScope(Dispatchers.Main),
            runtimeOverride = runtime,
        )
        val tester = StateRestorationTester(rule)
        tester.setContent {
            Box(Modifier.size(360.dp, 700.dp)) {
                ChatScreen(
                    chatId = chat.id,
                    vm = remember(chat.id) {
                        ChatViewModel(chat.id, store, newManager(), runtime)
                    },
                    deps = remember(chat.id) {
                        testChatScreenDeps(
                            store = store,
                            runtime = runtime,
                            vmFactory = { id -> ChatViewModel(id, store, newManager(), runtime) },
                        )
                    },
                )
            }
        }
        rule.onNodeWithContentDescription("More").performClick()
        rule.onNodeWithText("Rename").performClick()
        rule.onNodeWithText("Rename chat").assertExists()

        tester.emulateSavedInstanceStateRestore()

        rule.onNodeWithText("Rename chat").assertExists()
    }

    @Test
    fun `deleting the open chat elsewhere navigates the detail pane back`() {
        var backed = false
        val (store, chatId) = host { backed = true }

        store.delete(chatId)

        awaitUntil("detail pane navigates back after its chat is deleted") {
            rule.waitForIdle()
            backed
        }
    }
}
