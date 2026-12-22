package app.frank.visual

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import app.frank.capture.PhotoAttachment
import app.frank.chat.ChatComposer
import app.frank.chat.ChatListScreen
import app.frank.chat.ChatListScreenDeps
import app.frank.chat.ChatReadiness
import app.frank.chat.ChatScreen
import app.frank.chat.ChatSetupState
import app.frank.chat.EmptyChatState
import app.frank.chat.MessageBubble
import app.frank.chat.StoredMessage
import app.frank.chat.testChatScreenDeps
import app.frank.chatvm.ChatListDeps
import app.frank.chatvm.ChatListViewModel
import app.frank.chatvm.ChatVmDepsHarness
import app.frank.chatvm.chatVmOkEngine
import app.frank.chatvm.IoHop
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.settings.ThemeMode
import java.nio.file.Files
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.runner.RunWith
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * The chat surfaces at the review default size: the chat list, the assembled
 * detail screen, every composer state, the empty state and the transcript
 * bubbles (including the error bubble and the dark variant).
 *
 * Opt-in: the [VisualReviewGate] runner fires zero test events unless
 * VISUAL_REVIEW is set (see [ReviewDevice] for the matrix classes).
 */
@RunWith(VisualReviewGate::class)
@Config(sdk = [34], qualifiers = "w412dp-h892dp")
class ChatVisualReview {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `chat list`() {
        val dir = Files.createTempDirectory("visual-chats")
        val st = TestStores.chat(TestDb.forDir(dir.toFile()), dir.resolve("chats").toFile())
        listOf("Cutting plan check-in", "Weekend meal prep", "Marathon fueling").forEach { title ->
            val session = st.create()
            st.rename(session.id, title)
        }
        // Built outside composition: lint bans constructing view models in
        // composables, even in a screenshot harness.
        val listVm = ChatListViewModel(deps = ChatListDeps.preview(st), onIo = IoHop.Direct)
        rule.setContent {
            ReviewChrome {
                ChatListScreen(
                    listVm = listVm,
                    deps = ChatListScreenDeps(
                        personaRepo = personaRepo(),
                        listDeps = ChatListDeps.preview(st),
                    ),
                    onOpenChat = {},
                )
            }
        }
        rule.snap("chat_list")
    }

    /**
     * The assembled detail screen, not its parts: top bar, transcript bubbles and
     * the composer in one frame. The rest of this section shoots bubbles, the empty
     * state and widgets in isolation, which can stay correct while their assembly
     * around the screen chrome regresses.
     */
    @Test
    fun `chat screen`() {
        val dir = Files.createTempDirectory("visual-chat-screen")
        val store = TestStores.chat(TestDb.forDir(dir.toFile()), dir.resolve("chats").toFile())
        val chat = store.create()
        store.rename(chat.id, "Cutting plan check-in")
        store.appendMessage(
            chat.id,
            StoredMessage(role = StoredMessage.ROLE_USER, text = "How do I hit 150 g of protein today?"),
        )
        store.appendMessage(
            chat.id,
            StoredMessage(
                role = StoredMessage.ROLE_ASSISTANT,
                text = "Anchor each meal around 35 g of protein and keep snacks light. " +
                    "Yesterday landed at 142 g, so a yogurt bowl after training closes the gap.",
            ),
        )
        val harness = ChatVmDepsHarness(chatVmOkEngine())
        // The assembled transcript only renders once the chat can run a turn.
        runBlocking {
            harness.modelSelection.set(null)
            harness.seedConnectedProvider("f", "gpt")
        }
        val vmScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val runtime = harness.runtime()
        val chatVm = harness.vm(store, chat.id, vmScope, runtimeOverride = runtime)
        rule.setContent {
            ReviewChrome {
                ChatScreen(
                    chatId = chat.id,
                    deps = testChatScreenDeps(
                        store = store,
                        runtime = runtime,
                        vmFactory = { id ->
                            harness.vm(store, id, vmScope, runtimeOverride = runtime)
                        },
                    ),
                    vm = chatVm,
                    onBack = {},
                )
            }
        }
        rule.waitForIdle()
        rule.snap("chat_screen")
    }

    /**
     * The composer states the assembled chat screen cannot pin: the empty hint,
     * the typed/expanded capsule, the encoding spinner, the running stop and the
     * RTL edge arrangement. The screen shot covers the assembly; these cover the
     * component's own contract.
     */
    private fun showComposer(
        photos: List<PhotoAttachment> = emptyList(),
        text: String? = null,
        isRunning: Boolean = false,
        rtl: Boolean = false,
    ) {
        rule.setContent {
            ReviewChrome {
                CompositionLocalProvider(
                    LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
                ) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                        ChatComposer(
                            photos = photos.toImmutableList(),
                            onSend = { false },
                            onAttachGallery = {}, onAttachCamera = {}, onRemovePhoto = {},
                            isRunning = isRunning,
                            onCancel = {},
                            voiceInputEnabled = false,
                        )
                    }
                }
            }
        }
        text?.let { rule.onNodeWithTag("composerCapsule").performTextInput(it) }
        rule.waitForIdle()
    }

    @Test
    fun `chat composer empty`() {
        showComposer()
        rule.snap("chat_composer_empty")
    }

    @Test
    fun `chat composer typed`() {
        showComposer(text = "Dinner")
        rule.snap("chat_composer_typed")
    }

    @Test
    fun `chat composer expanded`() {
        showComposer(text = (1..10).joinToString("\n") { "Line $it" })
        rule.snap("chat_composer_expanded")
    }

    @Test
    fun `chat composer encoding`() {
        showComposer(photos = listOf(PhotoAttachment(uri = "content://x", dataUrl = null)))
        rule.snap("chat_composer_encoding")
    }

    @Test
    fun `chat composer running`() {
        showComposer(isRunning = true)
        rule.snap("chat_composer_running")
    }

    @Test
    fun `chat composer rtl`() {
        showComposer(rtl = true)
        rule.snap("chat_composer_rtl")
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun `chat empty`() {
        rule.setContent {
            ReviewChrome {
                Scaffold(
                    topBar = { TopAppBar(title = { Text("Frank") }) },
                ) { padding ->
                    Column(
                        Modifier
                            .fillMaxSize()
                            .padding(padding)
                    ) {
                        EmptyChatState(onSuggestion = {}, onPickPhoto = {})
                    }
                }
            }
        }
        rule.snap("chat_empty")
    }

    @Test
    fun `chat setup without provider`() {
        rule.setContent {
            ReviewChrome {
                Scaffold(
                    topBar = { TopAppBar(title = { Text("New chat") }) },
                ) { padding ->
                    ChatSetupState(
                        readiness = ChatReadiness.NO_PROVIDER,
                        onOpenProviders = {},
                        onOpenModels = {},
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding)
                            .consumeWindowInsets(padding),
                    )
                }
            }
        }
        rule.snap("chat_setup_no_provider")
    }

    private val bubblesMarkdown = "Here is a high-protein day:\n\n" +
        "- **Breakfast:** Greek yogurt, berries, granola\n" +
        "- **Lunch:** Grilled chicken salad\n" +
        "- **Dinner:** Salmon with quinoa\n\n" +
        "That lands around **1,950 kcal** and **150 g protein**."

    private fun setChatBubbles(dark: Boolean, name: String) {
        rule.setContent {
            ReviewChrome(mode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT) {
                // Themed background: the bare test window stays light otherwise,
                // and dark-scheme text (onSurface) would wash out on it.
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        MessageBubble(
                            StoredMessage(
                                role = "user",
                                text = "How do I hit 150 g of protein today?"
                            )
                        )
                        MessageBubble(
                            StoredMessage(
                                role = "assistant",
                                text = "Easy — anchor each meal around 35–40 g of protein and keep snacks light.",
                            ),
                        )
                        MessageBubble(StoredMessage(role = "assistant", text = bubblesMarkdown))
                        MessageBubble(
                            StoredMessage(
                                id = "visual-err",
                                role = "assistant",
                                text = "partial",
                                isError = true,
                                errorHeadline = "AI rate limit reached. Wait a moment and retry.",
                                errorDetail = "HTTP 429: provider rate limit exceeded",
                            ),
                            errorText = "AI rate limit reached. Wait a moment and retry.",
                            errorDetail = "HTTP 429: provider rate limit exceeded",
                            onRetry = {},
                        )
                    }
                }
            }
        }
        // Markdown parses off-main; wait until the raw text is replaced by the parsed tree.
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithText(bubblesMarkdown).fetchSemanticsNodes().isEmpty()
        }
        rule.snap(name)
    }

    @Test
    fun `chat bubbles`() = setChatBubbles(dark = false, name = "chat_bubbles")

    @Test
    fun `chat bubbles dark`() = setChatBubbles(dark = true, name = "chat_bubbles_dark")
}
