package app.frank.chat

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.chatvm.ChatListDeps
import app.frank.chatvm.ChatListViewModel
import app.frank.chatvm.IoHop
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.personas.Persona
import app.frank.ui.LocalWidthClass
import app.frank.ui.WidthClass
import app.frank.personas.PersonaRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChatListInteractionsTest {

    @get:Rule
    val rule = createComposeRule()

    private fun store(): ChatStore {
        val dir = File(
            System.getProperty("java.io.tmpdir"),
            "chatinteractions_${System.nanoTime()}"
        ).apply { mkdirs() }
        return TestStores.chat(TestDb.forDir(dir), File(dir, "chats"))
    }

    private fun personaRepo(): PersonaRepository = PersonaRepository(
        TestStores.personas(TestDb.inMemory()),
    )

    private fun listVm(st: ChatStore, personaRepo: PersonaRepository? = null) =
        ChatListViewModel(
            deps = ChatListDeps.preview(st),
            onIo = IoHop.Direct,
            personaRepo = personaRepo,
        )

    @Test
    fun `a short chat list keeps the app bar and FAB still on a drag`() {
        val st = store()
        val id = st.create().id
        st.appendMessage(id, StoredMessage(role = "user", text = "hi"))
        rule.setContent {
            ChatListScreen(
                listVm = listVm(st),
                deps = ChatListScreenDeps(personaRepo = personaRepo(), listDeps = ChatListDeps.preview(st)),
                onOpenChat = {},
            )
        }
        rule.waitForIdle()
        val rowTop = rule.onNodeWithTag("chat-row-$id").fetchSemanticsNode().boundsInRoot.top
        val fabWidth = rule.onNodeWithTag("chatListNewChatFab").fetchSemanticsNode().boundsInRoot.width

        // One row fits the viewport: the list consumes nothing from the drag, so
        // neither the collapsing app bar nor the FAB may react to it.
        rule.onNodeWithTag("chat-row-$id").performTouchInput { swipeUp() }
        rule.waitForIdle()

        assertEquals(
            "a drag the list cannot consume must not collapse the app bar",
            rowTop,
            rule.onNodeWithTag("chat-row-$id").fetchSemanticsNode().boundsInRoot.top,
            0.5f,
        )
        assertEquals(
            "a drag the list cannot consume must not collapse the FAB",
            fabWidth,
            rule.onNodeWithTag("chatListNewChatFab").fetchSemanticsNode().boundsInRoot.width,
            0.5f,
        )
    }

    @Test
    fun `empty chat list uses the full-screen empty variant`() {
        val st = store()
        rule.setContent {
            ChatListScreen(
                listVm = listVm(st),
                deps = ChatListScreenDeps(personaRepo = personaRepo(), listDeps = ChatListDeps.preview(st)),
                onOpenChat = {},
            )
        }

        val layouts = mutableListOf<TextLayoutResult>()
        rule.onNodeWithText("No chats yet").assertExists()
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(layouts)
        assertEquals(22.sp, layouts.single().layoutInput.style.fontSize)
    }

    @Test
    fun `delete via menu removes chat`() {
        val st = store()
        val id = st.create().id
        st.appendMessage(id, StoredMessage(role = "user", text = "hi"))
        rule.setContent {
            ChatListScreen(
                listVm = listVm(st),
                deps = ChatListScreenDeps(personaRepo = personaRepo(), listDeps = ChatListDeps.preview(st)),
                onOpenChat = {})
        }
        rule.onNodeWithContentDescription("More").performClick()
        rule.onNodeWithText("Delete").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { st.sessions.value.isEmpty() }
    }

    @Test
    fun `delete via swipe removes chat`() {
        val st = store()
        val id = st.create().id
        st.appendMessage(id, StoredMessage(role = "user", text = "hi"))
        rule.setContent {
            ChatListScreen(
                listVm = listVm(st),
                deps = ChatListScreenDeps(personaRepo = personaRepo(), listDeps = ChatListDeps.preview(st)),
                onOpenChat = {},
            )
        }
        rule.onNodeWithTag("chat-row-$id").performTouchInput { swipeLeft() }
        rule.waitUntil(timeoutMillis = 5_000) { st.sessions.value.isEmpty() }
    }

    @Test
    fun `swipe delete background is absent at rest and shown only while swiping`() {
        val st = store()
        val id = st.create().id
        st.appendMessage(id, StoredMessage(role = "user", text = "hi"))
        rule.setContent {
            ChatListScreen(
                listVm = listVm(st),
                deps = ChatListScreenDeps(personaRepo = personaRepo(), listDeps = ChatListDeps.preview(st)),
                onOpenChat = {},
            )
        }
        rule.onNodeWithTag("chatSwipeDelete-$id").assertDoesNotExist()

        rule.onNodeWithTag("chat-row-$id").performTouchInput {
            down(center)
            moveBy(Offset(-120f, 0f))
        }
        rule.waitForIdle()
        rule.onNodeWithTag("chatSwipeDelete-$id").assertExists()
        rule.onNodeWithTag("chat-row-$id").performTouchInput { cancel() }
        rule.waitForIdle()
        rule.onNodeWithTag("chat-row-$id").assertExists()
        rule.onNodeWithTag("chatSwipeDelete-$id").assertDoesNotExist()
    }

    @Test
    fun `a chat joins the list only after its first message`() {
        val st = store()
        val chat = st.create()
        rule.setContent {
            ChatListScreen(
                deps = ChatListScreenDeps(personaRepo = personaRepo(), listDeps = ChatListDeps.preview(st)),
                onOpenChat = {},
            )
        }
        rule.waitForIdle()
        // "New chat" persists the session but the list must not carry it yet.
        rule.onNodeWithTag("chat-row-${chat.id}").assertDoesNotExist()
        rule.onNodeWithText("No chats yet").assertExists()

        st.appendMessage(chat.id, StoredMessage(role = "user", text = "First words"))
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("chat-row-${chat.id}").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("chat-row-${chat.id}").assertExists()
        // Auto-title: the first user message becomes the row's headline.
        rule.onNodeWithText("First words").assertExists()
    }

    @Test
    @Config(sdk = [34], qualifiers = "w840dp-h800dp")
    fun `expanded list selects the open chat route`() {
        val st = store()
        val id = st.create().id
        st.appendMessage(id, StoredMessage(role = "user", text = "hi"))
        rule.setContent {
            CompositionLocalProvider(LocalWidthClass provides WidthClass.EXPANDED) {
                ChatListScreen(
                    listVm = listVm(st),
                    deps = ChatListScreenDeps(personaRepo = personaRepo(), listDeps = ChatListDeps.preview(st)),
                    onOpenChat = {},
                    selectedChatId = id,
                )
            }
        }
        rule.onNodeWithTag("chat-row-$id").assertIsSelected()
    }

    @Test
    fun `long press menu rename dialog persists`() {
        val st = store()
        st.create()
        val id = st.sessions.value.first().id
        st.rename(id, "Original")

        rule.setContent {
            ChatListScreen(
                listVm = listVm(st),
                deps = ChatListScreenDeps(personaRepo = personaRepo(), listDeps = ChatListDeps.preview(st)),
                onOpenChat = {})
        }
        rule.onNodeWithText("Original").performTouchInput { longClick() }
        rule.onNodeWithText("Rename").performClick()
        rule.onNodeWithText("Rename chat").assertExists()
        rule.onNode(hasSetTextAction() and hasText("Original")).performTextReplacement("Story Time")
        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()
        assertEquals("Story Time", st.get(id)!!.session.title)
        assertEquals("Story Time", st.sessions.value.first { it.id == id }.title)
    }

    @Test
    fun `unassigned row follows selected persona and rename`() {
        val st = store()
        val id = st.create().id
        st.appendMessage(id, StoredMessage(role = "user", text = "hi"))
        val repo = personaRepo()
        val selected = Persona(name = "Selected", systemPrompt = "selected")
        repo.store.upsert(selected)

        rule.setContent {
            ChatListScreen(
                listVm = listVm(st, repo),
                deps = ChatListScreenDeps(personaRepo = repo, listDeps = ChatListDeps.preview(st)),
                onOpenChat = {},
            )
        }
        repo.select(selected.id)
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Selected").assertExists()

        repo.store.upsert(selected.copy(name = "Renamed"))
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Renamed").assertExists()
        rule.onNodeWithContentDescription("Selected").assertDoesNotExist()
    }

    @Test
    fun `create failure shows inline retry without false navigation`() {
        val st = store().apply { suspendWrites() }
        val vm = listVm(st)
        var opened: String? = null
        rule.setContent {
            ChatListScreen(
                listVm = vm,
                deps = ChatListScreenDeps(personaRepo = personaRepo(), listDeps = ChatListDeps.preview(st)),
                onOpenChat = { opened = it },
            )
        }

        rule.onNodeWithTag("chatListNewChatFab").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { vm.state.value.error != null }
        rule.onNodeWithTag("chatListStoreError").assertExists()
        assertNull(opened)

        st.resumeWrites()
        rule.onNodeWithText("Retry").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { opened != null }
        rule.onNodeWithTag("chatListStoreError").assertDoesNotExist()
    }

    @Suppress("DEPRECATION") // StateRestorationTester has no v2 counterpart yet.
    @Test
    fun `query draft survives state restoration`() {
        val st = store()
        st.appendMessage(st.create().id, StoredMessage(role = "user", text = "hi"))
        val tester = StateRestorationTester(rule)
        tester.setContent {
            ChatListScreen(
                listVm = listVm(st),
                deps = ChatListScreenDeps(personaRepo = personaRepo(), listDeps = ChatListDeps.preview(st)),
                onOpenChat = {},
            )
        }

        rule.onNodeWithTag("chatSearch").performTextInput("oats")
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("chatSearch").assertTextContains("oats")
    }

    @Suppress("DEPRECATION") // StateRestorationTester has no v2 counterpart yet.
    @Test
    fun `rename dialog and draft survive state restoration`() {
        val st = store()
        val id = st.create().id
        st.rename(id, "Original")
        val tester = StateRestorationTester(rule)
        tester.setContent {
            ChatListScreen(
                listVm = listVm(st),
                deps = ChatListScreenDeps(personaRepo = personaRepo(), listDeps = ChatListDeps.preview(st)),
                onOpenChat = {},
            )
        }
        rule.onNodeWithText("Original").performTouchInput { longClick() }
        rule.onNodeWithText("Rename").performClick()
        rule.onNode(hasSetTextAction() and hasText("Original")).performTextReplacement("Story Time")

        tester.emulateSavedInstanceStateRestore()

        rule.onNodeWithText("Rename chat").assertExists()
        rule.onNode(hasSetTextAction() and hasText("Story Time")).assertExists()
        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()
        assertEquals("Story Time", st.session(id)?.title)
    }

    private fun sampleTop(tag: String, frames: Int = 40): List<Float> {
        val tops = mutableListOf<Float>()
        repeat(frames) {
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
            rule.onAllNodesWithTag(tag).fetchSemanticsNodes().firstOrNull()?.let {
                tops.add(it.boundsInRoot.top)
            }
        }
        return tops
    }

    @Test
    fun `deleting a chat slides the following row up through an intermediate frame`() {
        val st = store()
        val first = st.create()
        st.appendMessage(first.id, StoredMessage(role = "user", text = "first"))
        val second = st.create()
        st.appendMessage(second.id, StoredMessage(role = "user", text = "second"))
        rule.setContent {
            ChatListScreen(
                listVm = listVm(st),
                deps = ChatListScreenDeps(personaRepo = personaRepo(), listDeps = ChatListDeps.preview(st)),
                onOpenChat = {},
            )
        }
        rule.waitForIdle()

        val ordered = listOf(first.id, second.id)
            .associateWith { rule.onNodeWithTag("chat-row-$it").fetchSemanticsNode().boundsInRoot.top }
            .entries
            .sortedBy { it.value }
        val deleted = ordered.first().key
        val survivor = ordered.last().key
        val survivorTop = ordered.last().value
        rule.onAllNodesWithContentDescription("More")[0].performClick()
        rule.waitForIdle()

        rule.mainClock.autoAdvance = false
        val tops = try {
            rule.onNodeWithText("Delete").performClick()
            sampleTop("chat-row-$survivor")
        } finally {
            rule.mainClock.autoAdvance = true
        }
        val settled = tops.last()
        assertTrue(
            "the surviving chat must move up (start=$survivorTop settled=$settled)",
            settled < survivorTop - 1f,
        )
        assertTrue(
            "the row must move through an intermediate frame (samples=$tops)",
            tops.any { it > settled + 0.5f && it < survivorTop - 0.5f },
        )
        rule.onNodeWithTag("chat-row-$deleted").assertDoesNotExist()
    }

    @Test
    fun `filtering the list moves the matching row through an intermediate frame`() {
        val st = store()
        val alpha = st.create()
        st.rename(alpha.id, "Alpha notes")
        val banana = st.create()
        st.rename(banana.id, "Banana notes")
        rule.setContent {
            ChatListScreen(
                listVm = listVm(st),
                deps = ChatListScreenDeps(personaRepo = personaRepo(), listDeps = ChatListDeps.preview(st)),
                onOpenChat = {},
            )
        }
        rule.waitForIdle()
        val alphaTop = rule.onNodeWithTag("chat-row-${alpha.id}")
            .fetchSemanticsNode().boundsInRoot.top

        rule.mainClock.autoAdvance = false
        val tops = try {
            rule.onNodeWithTag("chatSearch").performTextInput("Alpha")
            sampleTop("chat-row-${alpha.id}")
        } finally {
            rule.mainClock.autoAdvance = true
        }
        val settled = tops.last()
        assertTrue(
            "the filtered list leaves the match at the top (start=$alphaTop settled=$settled)",
            settled < alphaTop - 1f,
        )
        assertTrue(
            "the match must move through an intermediate frame (samples=$tops)",
            tops.any { it > settled + 0.5f && it < alphaTop - 0.5f },
        )
        rule.onNodeWithTag("chat-row-${banana.id}").assertDoesNotExist()
    }
}
