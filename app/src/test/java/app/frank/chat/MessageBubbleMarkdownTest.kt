package app.frank.chat

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.llm.FunctionCall
import app.frank.llm.ToolCall
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MessageBubbleMarkdownTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `markdown bubble renders`() {
        val markdown = "**bold** text and a [link](https://example.com)"
        rule.setContent {
            MessageBubble(StoredMessage(role = "assistant", text = markdown))
        }
        // Parsing runs off-main: plain text renders for the first frame, then the
        // bubble swaps to parsed markdown once the background parse lands.
        rule.waitUntil(5_000) { rule.onAllNodesWithText(markdown).fetchSemanticsNodes().isEmpty() }
        assertTrue(rule.onRoot(useUnmergedTree = true).fetchSemanticsNode().children.isNotEmpty())
    }

    @Test
    fun `code fences render inside a horizontal scroll strip`() {
        val code = "x".repeat(200)
        rule.setContent {
            MessageBubble(StoredMessage(role = "assistant", text = "```kotlin\n$code\n```"))
        }
        rule.waitUntil(5_000) {
            rule.onAllNodesWithText(code, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `reasoning hidden until thinking clicked`() {
        rule.setContent {
            MessageBubble(
                StoredMessage(role = "assistant", text = "answer", reasoning = "some secret CoT")
            )
        }
        rule.onNodeWithText("some secret CoT").assertDoesNotExist()
        rule.onNodeWithText("Reasoning").performClick()
        rule.onNodeWithText("some secret CoT").assertExists()
        rule.onNodeWithText("Reasoning").performClick()
        rule.onNodeWithText("some secret CoT").assertDoesNotExist()
    }

    @Test
    fun `blank reasoning shows no thinking row`() {
        rule.setContent {
            MessageBubble(StoredMessage(role = "assistant", text = "answer"))
        }
        rule.onNodeWithText("Reasoning").assertDoesNotExist()
    }

    @Test
    fun `error bubble shows full error text`() {
        rule.setContent {
            MessageBubble(
                StoredMessage(
                    role = "assistant",
                    isError = true,
                    text = "HTTP 503: model overloaded"
                )
            )
        }
        rule.onNodeWithText("HTTP 503: model overloaded").assertIsDisplayed()
    }

    @Test
    fun `streaming bubble parses markdown live`() {
        rule.setContent {
            MessageBubble(
                StoredMessage(role = "assistant", text = "**bold** text"),
                streaming = true,
            )
        }
        rule.waitForIdle()
        rule.onNodeWithText("**bold** text").assertDoesNotExist()
        rule.onRoot().assertExists()
    }

    @Test
    fun `streaming bubble grows incrementally`() {
        val text = androidx.compose.runtime.mutableStateOf("# Title\n\nfirst paragraph")
        rule.setContent {
            MessageBubble(
                StoredMessage(role = "assistant", text = text.value),
                streaming = true,
            )
        }
        rule.waitForIdle()
        text.value = "# Title\n\nfirst paragraph\n\n**second** paragraph"
        rule.waitForIdle()
        rule.onNodeWithText("**second** paragraph").assertDoesNotExist()
        rule.onRoot().assertExists()
    }

    @Test
    fun `streaming bubble survives prefix change`() {
        val text = androidx.compose.runtime.mutableStateOf("old prefix text")
        rule.setContent {
            MessageBubble(
                StoredMessage(role = "assistant", text = text.value),
                streaming = true,
            )
        }
        rule.waitForIdle()
        text.value = "completely new text"
        rule.waitForIdle()
        rule.onRoot().assertExists()
    }

    @Test
    fun `finalized assistant bubble parses markdown away raw markup`() {
        rule.setContent {
            MessageBubble(StoredMessage(role = "assistant", text = "**bold** text"))
        }
        rule.waitUntil(5_000) {
            rule.onAllNodesWithText("**bold** text").fetchSemanticsNodes().isEmpty()
        }
        assertTrue(rule.onRoot(useUnmergedTree = true).fetchSemanticsNode().children.isNotEmpty())
    }

    @Test
    fun `finalized assistant bubble loaded from history shows text`() {
        rule.setContent {
            MessageBubble(StoredMessage(role = "assistant", text = "Persisted reply"))
        }
        rule.onNodeWithText("Persisted reply").assertIsDisplayed()
    }

    @Test
    fun `markdown table cell wraps long text instead of truncating`() {
        val longCell = "oatmeal with berries, walnuts, greek yogurt and a spoon of honey"
        val markdown = "| Meal | Kcal |\n|---|---|\n| $longCell | 320 |"
        rule.setContent {
            MessageBubble(StoredMessage(role = "assistant", text = markdown))
        }
        // The table renders once the off-main parse lands.
        rule.waitUntil(5_000) {
            generateSemanticsNodes(rule.onRoot(useUnmergedTree = true).fetchSemanticsNode())
                .any {
                    SemanticsProperties.Text in it.config &&
                        it.config[SemanticsProperties.Text].joinToString("") { s -> s.text }
                            .contains(longCell)
                }
        }
        rule.waitForIdle()
        val cellHeight =
            generateSemanticsNodes(rule.onRoot(useUnmergedTree = true).fetchSemanticsNode())
                .filter { SemanticsProperties.Text in it.config }
                .map { it.config[SemanticsProperties.Text].joinToString("") { s -> s.text } to it.size.height }
                .filter { (text, _) -> text.contains(longCell) && !text.contains("Kcal") }
                .maxOfOrNull { (_, height) -> height }
                ?: error("rendered table cell with wrapped text must exist")
        val singleLinePx = with(rule.density) { 24.sp.roundToPx() }
        assertTrue(
            "cell ($cellHeight px) must wrap taller than one line ($singleLinePx px)",
            cellHeight > singleLinePx,
        )
    }

    private fun generateSemanticsNodes(root: SemanticsNode): List<SemanticsNode> =
        listOf(root) + root.children.flatMap { generateSemanticsNodes(it) }

    @Test
    fun `tool call only assistant message renders nothing`() {
        rule.setContent {
            MessageBubble(
                StoredMessage(
                    role = "assistant",
                    toolCalls = listOf(
                        ToolCall(
                            id = "t1",
                            function = FunctionCall("log_meal", "{}")
                        )
                    ),
                )
            )
        }
        rule.waitForIdle()
        assertTrue(rule.onRoot(useUnmergedTree = true).fetchSemanticsNode().children.isEmpty())
    }

    @Test
    fun `evicted photo only user message shows evicted label`() {
        rule.setContent {
            MessageBubble(StoredMessage(role = "user", text = "", evictedPhotos = 1))
        }
        rule.waitForIdle()
        rule.onNodeWithText("Photo removed from the chat to free up space").assertExists()
    }
}
