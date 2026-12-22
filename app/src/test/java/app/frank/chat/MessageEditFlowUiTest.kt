package app.frank.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.AnnotatedString
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MessageEditFlowUiTest {

    @get:Rule
    val rule = createComposeRule()

    private fun hasEditableText(value: String) =
        SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(value))

    private fun bubbleMsg(id: String, role: String) =
        StoredMessage(id = id, role = role, reasoning = "$role thinking")

    private fun longPressBubble(id: String) {
        rule.onNodeWithTag("msgBubble_$id").performTouchInput {
            down(bottomCenter)
            advanceEventTime(600)
            up()
        }
        rule.waitForIdle()
    }

    @Test
    fun `long press fires actions for user bubble only`() {
        var userFired = false
        var assistantFired = false
        rule.setContent {
            Column {
                MessageBubble(
                    bubbleMsg("u1", "user"),
                    onActions = { userFired = true },
                )
                MessageBubble(
                    bubbleMsg("a1", "assistant"),
                    onActions = { assistantFired = true },
                )
            }
        }
        longPressBubble("u1")
        assertTrue(userFired)
        longPressBubble("a1")
        assertFalse(assistantFired)
    }

    @Test
    fun `action sheet shows both rows and fires edit`() {
        var edited = false
        var deleted = false
        rule.setContent {
            MessageActionSheet(
                onEdit = { edited = true },
                onDelete = { deleted = true },
                onCopy = {},
                onDismiss = {},
            )
        }
        rule.onNodeWithText("Edit").assertIsDisplayed()
        rule.onNodeWithText("Delete").assertIsDisplayed()
        rule.onNodeWithTag("msgActionEdit").performClick()
        assertTrue(edited)
        assertFalse(deleted)
    }

    @Test
    fun `copy row fires on copy`() {
        var copied = false
        rule.setContent {
            MessageActionSheet(
                onEdit = {},
                onDelete = {},
                onCopy = { copied = true },
                onDismiss = {},
            )
        }
        rule.onNodeWithTag("msgActionCopy").assertExists()
        rule.onNodeWithTag("msgActionCopy").performClick()
        assertTrue(copied)
    }

    @Test
    fun `tap on user bubble fires on actions`() {
        var actionsFired = false
        rule.setContent {
            MessageBubble(
                StoredMessage(id = "u1", role = "user", text = "hi"),
                onActions = { actionsFired = true },
            )
        }
        rule.onNodeWithTag("msgBubble_u1").performClick()
        assertTrue(actionsFired)
    }

    @Test
    fun `sheet delete fires immediately with no blocking dialog`() {
        // Undo-first (DESIGN.md §5.7): deleting one turn executes at once; the undo
        // snackbar lives in the host. The sheet must not gate it behind a dialog.
        var deleted = false
        rule.setContent {
            MessageActionSheet(
                onEdit = {},
                onDelete = { deleted = true },
                onCopy = {},
                onDismiss = {},
            )
        }
        rule.onNodeWithTag("msgActionDelete").performClick()
        assertTrue(deleted)
    }

    @Test
    fun `inline bubble editor saves and regenerates`() {
        val msg = StoredMessage(id = "m1", role = "user", text = "original meal log")
        var saved: Pair<String, Boolean>? = null
        var cancelled = false
        rule.setContent {
            MessageBubble(
                msg,
                editing = true,
                onEditSave = { t, r -> saved = t to r },
                onEditCancel = { cancelled = true },
            )
        }
        rule.onNodeWithTag("messageInlineEditor").assertIsDisplayed()
        rule.onNode(hasEditableText("original meal log")).assertIsDisplayed()

        rule.onNodeWithTag("messageEditSave").performClick()
        assertEquals("original meal log" to false, saved)

        rule.onNodeWithTag("messageEditSaveRegen").performClick()
        assertEquals("original meal log" to true, saved)

        rule.onNodeWithTag("messageEditCancel").performClick()
        assertTrue(cancelled)
    }

    @Test
    fun `older failed bubble retry opens confirm and fires intent`() {
        val failed =
            StoredMessage(id = "old1", role = "assistant", text = "cut off", isError = true)
        var confirmedId: String? = null
        rule.setContent {
            Column {
                MessageBubble(
                    failed,
                    errorText = null,
                    // Retry-older is direct (inline), matching retry-last.
                    onRetry = { confirmedId = failed.id },
                    onCopyError = null,
                )
            }
        }
        rule.onNodeWithTag("msgErrorCard_old1").assertExists()
        rule.onNodeWithTag("msgErrorRetry_old1").performClick()
        assertEquals("old1", confirmedId)
    }
}
