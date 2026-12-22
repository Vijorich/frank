package app.frank.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.ui.FrankTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The transcript's one spacing rule: rows inside a turn sit on an 8dp seam,
 *  a new turn starts a 16dp one. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChatBubbleRunSpacingTest {

    @get:Rule
    val rule = createComposeRule()

    private fun message(id: String, role: String) =
        StoredMessage(id = id, role = role, text = "Message $id")

    @Test
    fun `rows inside one turn use the tight seam`() {
        rule.setContent {
            FrankTheme {
                Column {
                    MessageBubble(message("u1", StoredMessage.ROLE_USER), startsTurn = true)
                    MessageBubble(message("a1", StoredMessage.ROLE_ASSISTANT))
                    MessageBubble(message("a2", StoredMessage.ROLE_ASSISTANT))
                }
            }
        }
        assertEquals(8f, verticalGapDp("msgBubble_u1", "msgBubble_a1"), 0.5f)
        assertEquals(8f, verticalGapDp("msgBubble_a1", "msgBubble_a2"), 0.5f)
    }

    @Test
    fun `a new turn starts a full seam`() {
        rule.setContent {
            FrankTheme {
                Column {
                    MessageBubble(message("u1", StoredMessage.ROLE_USER), startsTurn = true)
                    MessageBubble(message("a1", StoredMessage.ROLE_ASSISTANT))
                    MessageBubble(message("u2", StoredMessage.ROLE_USER), startsTurn = true)
                }
            }
        }
        assertEquals(16f, verticalGapDp("msgBubble_a1", "msgBubble_u2"), 0.5f)
    }

    private fun verticalGapDp(firstTag: String, secondTag: String): Float {
        val first = rule.onNodeWithTag(firstTag).fetchSemanticsNode().boundsInRoot
        val second = rule.onNodeWithTag(secondTag).fetchSemanticsNode().boundsInRoot
        return (second.top - first.bottom) / rule.density.density
    }
}
