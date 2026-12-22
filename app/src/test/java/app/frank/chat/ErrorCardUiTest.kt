package app.frank.chat

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import app.frank.ui.rememberScreenSnackbar
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.chatvm.RunStatus
import app.frank.chatwidgets.WidgetNav
import app.frank.settings.ThemeMode
import app.frank.ui.FrankTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ErrorCardUiTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `error card renders text with retry`() {
        var retried = false
        rule.setContent {
            MessageBubble(
                StoredMessage(id = "m1", role = "assistant", text = "partial", isError = true),
                errorText = "HTTP 503",
                onRetry = { retried = true },
            )
        }
        rule.onNodeWithTag("msgErrorCard_m1").assertExists()
        rule.onNodeWithText("HTTP 503").assertExists()
        rule.onNodeWithTag("msgErrorRetry_m1").performClick()
        assertTrue(retried)
    }

    @Test
    fun `error card actions stack full width with the filled retry last`() {
        rule.setContent {
            MessageBubble(
                StoredMessage(id = "w1", role = "assistant", text = "partial", isError = true),
                errorText = "HTTP 503",
                onRetry = {},
                onCopyError = {},
            )
        }
        val card = rule.onNodeWithTag("msgErrorCard_w1").fetchSemanticsNode().boundsInRoot
        val copy = rule.onNodeWithTag("msgErrorCopy_w1").fetchSemanticsNode().boundsInRoot
        val retry = rule.onNodeWithTag("msgErrorRetry_w1").fetchSemanticsNode().boundsInRoot
        assertEquals(card.width, copy.width, 0.5f)
        assertEquals(card.width, retry.width, 0.5f)
        assertTrue("filled retry stacks below the text actions", retry.top > copy.top)
    }

    @Test
    fun `error card never shows warning prefix`() {
        rule.setContent {
            MessageBubble(
                StoredMessage(id = "m2", role = "assistant", text = "partial", isError = true),
                errorText = "conn died",
                onRetry = {},
            )
        }
        assertTrue(rule.onAllNodesWithText("⚠", substring = true).fetchSemanticsNodes().isEmpty())
        rule.onNodeWithText("conn died").assertExists()
        assertTrue(
            rule.onAllNodesWithText("⚠ conn died", substring = true).fetchSemanticsNodes().isEmpty()
        )
    }

    @Test
    fun `no error card when error text null and no actions`() {
        rule.setContent {
            MessageBubble(
                StoredMessage(id = "m3", role = "assistant", text = "fine", isError = true),
                onRetry = null,
                onCopyError = null,
            )
        }
        rule.onNodeWithTag("msgBubble_m3").assertExists()
        rule.onNodeWithTag("msgErrorCard_m3").assertDoesNotExist()
    }

    @Test
    fun `retry renders on older failed bubble`() {
        var retriedWith: String? = null
        rule.setContent {
            MessageBubble(
                StoredMessage(
                    id = "old1",
                    role = "assistant",
                    text = "cut off mid-reply",
                    isError = true
                ),
                errorText = null,
                onRetry = { retriedWith = "old1" },
            )
        }
        rule.onNodeWithTag("msgErrorCard_old1").assertExists()
        rule.onNodeWithTag("msgErrorText_old1").assertDoesNotExist()
        rule.onNodeWithTag("msgErrorRetry_old1").performClick()
        assertEquals("old1", retriedWith)
    }

    @Test
    fun `textless error bubble no red bar but card shows`() {
        rule.setContent {
            MessageBubble(
                StoredMessage(id = "e1", role = "assistant", isError = true),
                errorText = "boom",
                onRetry = {},
            )
        }
        rule.onNodeWithTag("msgBubble_e1").assertExists()
        rule.onNodeWithTag("msgErrorCard_e1").assertExists()
        rule.onNodeWithText("boom").assertExists()
    }

    @Test
    fun `error details toggle reveals and hides the raw provider text`() {
        rule.setContent {
            MessageBubble(
                StoredMessage(
                    id = "det1", role = "assistant", text = "partial", isError = true,
                    errorHeadline = "The provider's server failed. Try again later",
                    errorDetail = "HTTP 503: upstream blew up",
                ),
                errorText = "The provider's server failed. Try again later",
                errorDetail = "HTTP 503: upstream blew up",
                onRetry = {},
            )
        }
        // Collapsed by default: the raw body is on demand, not reading material.
        rule.onNodeWithText("HTTP 503: upstream blew up").assertDoesNotExist()
        rule.onNodeWithTag("msgErrorDetailsToggle_det1").performClick()
        rule.onNodeWithTag("msgErrorDetails_det1").assertExists()
        rule.onNodeWithText("HTTP 503: upstream blew up").assertExists()
        rule.onNodeWithTag("msgErrorDetailsToggle_det1").performClick()
        rule.onNodeWithTag("msgErrorDetails_det1").assertDoesNotExist()
    }

    @Test
    fun `error card without detail has no details toggle`() {
        rule.setContent {
            MessageBubble(
                StoredMessage(id = "det2", role = "assistant", text = "partial", isError = true),
                errorText = "boom",
                onRetry = {},
            )
        }
        rule.onNodeWithTag("msgErrorCard_det2").assertExists()
        rule.onNodeWithTag("msgErrorDetailsToggle_det2").assertDoesNotExist()
    }

    @Test
    fun `fullErrorForCopy composes headline and detail with legacy fallback`() {
        val modern = StoredMessage(
            role = "assistant", isError = true,
            errorHeadline = "The provider's server failed. Try again later",
            errorDetail = "HTTP 500\nconn died",
        )
        assertEquals(
            "The provider's server failed. Try again later\n\nHTTP 500\nconn died",
            modern.fullErrorForCopy,
        )
        // Messages saved before the error fields existed still copy something useful.
        val legacy = StoredMessage(role = "assistant", isError = true, text = "partial")
        assertEquals("partial", legacy.fullErrorForCopy)
    }

    @Test
    fun `copy on the error card copies the full error, not the question`() {
        val user = StoredMessage(role = StoredMessage.ROLE_USER, text = "what should I eat?")
        val failed = StoredMessage(
            id = "err1",
            role = StoredMessage.ROLE_ASSISTANT,
            text = "partial",
            isError = true,
            errorHeadline = "The provider's server failed. Try again later",
            errorDetail = "HTTP 500\nconn died",
            createdAt = user.createdAt + 1_000,
        )
        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                Box(Modifier.size(360.dp, 640.dp)) {
                    ChatMessagesList(
                        loaded = true,
                        chat = ChatSession(),
                        msgs = listOf(user, failed),
                        emptyChatActive = false,
                        padding = PaddingValues(0.dp),
                        liveWidgets = emptySet(),
                        onWidgetExpand = {},
                        streamingId = null,
                        lastErrorId = "err1",
                        runStatus = RunStatus.Idle,
                        vmIsRunning = false,
                        snackbar = rememberScreenSnackbar(),
                        clipboard = LocalClipboard.current,
                        clipLabel = "Frank",
                        snackCopied = "Copied",
                        snackWaitReply = "",
                        waitReplyHintShown = false,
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
        rule.onNodeWithTag("msgErrorCopy_err1").performClick()
        rule.waitForIdle()
        val cm = ApplicationProvider.getApplicationContext<Context>()
            .getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        assertEquals(
            "The provider's server failed. Try again later\n\nHTTP 500\nconn died",
            cm.primaryClip?.getItemAt(0)?.text?.toString(),
        )
    }

    @Test
    fun `assistant long press enters selection mode`() {
        rule.setContent {
            MessageBubble(
                StoredMessage(id = "a1", role = "assistant", text = "select me"),
                onCopy = {},
            )
        }
        rule.onNodeWithTag("msgBubble_a1").performSemanticsAction(SemanticsActions.OnLongClick)
        rule.waitForIdle()
        rule.onNodeWithTag("msgSelectionToolbar_a1").assertExists()
        rule.onNodeWithText("select me").assertExists()
    }

    @Test
    fun `selection toolbar copy copies text and notifies`() {
        var copied = false
        rule.setContent {
            MessageBubble(
                StoredMessage(id = "a1c", role = "assistant", text = "copy me"),
                onCopy = { copied = true },
            )
        }
        rule.onNodeWithTag("msgBubble_a1c").performSemanticsAction(SemanticsActions.OnLongClick)
        rule.waitForIdle()
        rule.onNodeWithTag("msgSelectionCopy").performClick()
        rule.waitForIdle()
        assertTrue(copied)
        val cm = ApplicationProvider.getApplicationContext<Context>()
            .getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        assertEquals("copy me", cm.primaryClip?.getItemAt(0)?.text?.toString())
        rule.onNodeWithTag("msgSelectionToolbar_a1c").assertDoesNotExist()
    }

    @Test
    fun `selection toolbar quote fires on quote`() {
        var quotedText: String? = null
        rule.setContent {
            MessageBubble(
                StoredMessage(id = "a1q", role = "assistant", text = "quote me"),
                onQuote = { quotedText = it },
            )
        }
        rule.onNodeWithTag("msgBubble_a1q").performSemanticsAction(SemanticsActions.OnLongClick)
        rule.waitForIdle()
        rule.onNodeWithTag("msgSelectionQuote").performClick()
        rule.waitForIdle()
        assertEquals("quote me", quotedText)
    }

    @Test
    fun `assistant long press never fires user actions`() {
        var actionsFired = false
        rule.setContent {
            MessageBubble(
                StoredMessage(id = "a2", role = "assistant", text = "select me too"),
                onActions = { actionsFired = true },
                onCopy = {},
            )
        }
        rule.onNodeWithTag("msgBubble_a2").performSemanticsAction(SemanticsActions.OnLongClick)
        rule.waitForIdle()
        assertFalse(actionsFired)
    }

    @Test
    fun `interrupted message shows marker`() {
        rule.setContent {
            MessageBubble(
                StoredMessage(id = "i1", role = "assistant", text = "partial", interrupted = true),
            )
        }
        rule.onNodeWithTag("msgInterrupted_i1").assertExists()
        rule.onNodeWithText("Response interrupted").assertExists()
    }

    @Test
    fun `normal message shows no interrupted marker`() {
        rule.setContent {
            MessageBubble(StoredMessage(id = "i2", role = "assistant", text = "done"))
        }
        rule.onNodeWithTag("msgInterrupted_i2").assertDoesNotExist()
    }

    @Test
    fun `blank assistant text skips selection mode but still safe`() {
        rule.setContent {
            MessageBubble(
                StoredMessage(id = "a3", role = "assistant", reasoning = "thinking only"),
                onCopy = {},
            )
        }
        rule.onNodeWithTag("msgBubble_a3").performSemanticsAction(SemanticsActions.OnLongClick)
        rule.waitForIdle()
        rule.onNodeWithTag("msgSelectionToolbar_a3").assertDoesNotExist()
    }
}
