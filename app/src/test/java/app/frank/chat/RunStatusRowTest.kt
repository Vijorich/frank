package app.frank.chat

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.chatvm.RunStatus
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RunStatusRowTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `elapsed formats as mm ss`() {
        assertEquals("00:00", formatElapsed(0))
        assertEquals("00:07", formatElapsed(7_000))
        assertEquals("01:05", formatElapsed(65_000))
        assertEquals("12:34", formatElapsed(754_000))
        assertEquals("1:01:01", formatElapsed(3_661_000))
        assertEquals("1:40:00", formatElapsed(6_000_000))
    }

    @Test
    fun `thinking shows wavy elapsed and no duplicate cancel`() {
        // The composer's STOP is the one stop control; the status row reports only.
        rule.setContent {
            RunStatusRow(RunStatus.Thinking("thinking"))
        }
        rule.onNodeWithTag("runWavy").assertExists()
        rule.onNodeWithTag("runElapsed").assertExists()
        rule.onNodeWithTag("runCancel").assertDoesNotExist()
    }

    @Test
    fun `tool use labels server and tool`() {
        rule.setContent {
            RunStatusRow(RunStatus.ToolUse("myfitnesspal", "search_foods"))
        }
        rule.onNodeWithText("myfitnesspal: search_foods").assertExists()
    }

    @Test
    fun `pending tool call names the tool being called`() {
        rule.setContent {
            RunStatusRow(RunStatus.ToolPending("log_meal"))
        }
        rule.onNodeWithText("Calling log_meal…").assertExists()
    }

    @Test
    fun `pending tool call without a name stays generic`() {
        rule.setContent {
            RunStatusRow(RunStatus.ToolPending(null))
        }
        rule.onNodeWithText("Calling a tool…").assertExists()
    }
}
