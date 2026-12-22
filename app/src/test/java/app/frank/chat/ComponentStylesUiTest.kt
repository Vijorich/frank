package app.frank.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.style.MutableStyleState
import androidx.compose.foundation.style.styleable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.ui.FrankStyles
import app.frank.ui.FrankTheme
import app.frank.settings.ThemeMode
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ComponentStylesUiTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `tool row tap expands and collapses payload`() {
        rule.setContent {
            MessageBubble(
                StoredMessage(role = "tool", toolName = "log_meal", text = "payload details"),
            )
        }
        rule.onNodeWithText("payload details").assertDoesNotExist()
        // The row is titled with the localized activity label, not the raw tool name.
        rule.onNodeWithText("Used a tool").performClick()
        rule.onNodeWithText("payload details").assertExists()
        rule.onNodeWithText("Used a tool").performClick()
        rule.onNodeWithText("payload details").assertDoesNotExist()
    }

    @Test
    fun `tool row error tint shows error icon when collapsed`() {
        rule.setContent {
            MessageBubble(
                StoredMessage(role = "tool", toolName = "get_goal", text = "boom", isError = true),
            )
        }
        rule.onNodeWithContentDescription("Error").assertExists()
        rule.onNodeWithText("Error").assertDoesNotExist()
    }

    @Test
    fun `widget stub tap fires expand callback`() {
        var expanded = false
        rule.setContent {
            MessageBubble(
                StoredMessage(role = "tool", toolName = "g", widgetUri = "ui://goal-progress"),
                widgetExpanded = false,
                onWidgetExpand = { expanded = true },
            )
        }
        rule.onNodeWithText("Widget: Goal progress").performClick()
        assertTrue(expanded)
    }

    @Test
    fun `non error tool row shows no error indicator`() {
        rule.setContent {
            MessageBubble(
                StoredMessage(role = "tool", toolName = "log_meal", text = "ok"),
            )
        }
        rule.onNodeWithContentDescription("error").assertDoesNotExist()
    }

    @Test
    fun `widget card style survives theme switch`() {
        var dark by mutableStateOf(false)
        rule.setContent {
            FrankTheme(
                mode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT,
                useDynamicColor = false
            ) {
                val styleState = remember { MutableStyleState(null) }
                Box(
                    Modifier
                        .size(40.dp)
                        .styleable(styleState, FrankStyles.widgetCard())
                        .testTag("styledCard"),
                )
            }
        }
        rule.onNodeWithTag("styledCard").assertExists()
        dark = true
        rule.waitForIdle()
        rule.onNodeWithTag("styledCard").assertExists()
    }
}
