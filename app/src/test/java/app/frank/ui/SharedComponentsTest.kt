package app.frank.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SharedComponentsTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `error retry uses the matching on-container role`() {
        var expected = Color.Unspecified
        rule.setContent {
            FrankTheme {
                expected = MaterialTheme.colorScheme.onErrorContainer
                ErrorInline(message = "Write failed", retryLabel = "Retry", onRetry = {})
            }
        }

        assertEquals(expected, textLayout("Retry").layoutInput.style.color)
    }

    @Test
    fun `error retry action spans the notice width`() {
        rule.setContent {
            FrankTheme {
                ErrorInline(
                    message = "Write failed",
                    retryLabel = "Retry",
                    onRetry = {},
                )
            }
        }

        val message = rule.onNodeWithText("Write failed").fetchSemanticsNode().boundsInRoot
        val retry = rule.onNodeWithText("Retry").fetchSemanticsNode().boundsInRoot
        assertEquals(message.width, retry.width, 0.5f)
    }

    @Test
    @Config(sdk = [34], qualifiers = "w320dp-h640dp-mdpi", fontScale = 2f)
    fun `section heading reflows without ellipsis at 200 percent`() {
        val title = "A section heading that remains completely readable at large text"
        rule.setContent {
            FrankTheme {
                SectionHeader(title = title, horizontalPadding = 0.dp)
            }
        }

        val layout = textLayout(title)
        assertTrue(layout.lineCount > 1)
        assertFalse(layout.hasVisualOverflow)
        assertEquals(title.length, layout.getLineEnd(layout.lineCount - 1, visibleEnd = true))
    }

    @Test
    fun `calorie ring requires an explicit over state for error color`() {
        var onSurface = Color.Unspecified
        rule.setContent {
            FrankTheme {
                onSurface = MaterialTheme.colorScheme.onSurface
                Column {
                    CalorieRing(
                        progress = 1.4f,
                        centerTop = "Default",
                        centerBottom = "",
                        color = Color.Blue,
                        overColor = Color.Red,
                    )
                    CalorieRing(
                        progress = 1.4f,
                        centerTop = "Explicit",
                        centerBottom = "",
                        color = Color.Blue,
                        overColor = Color.Red,
                        isOver = true,
                    )
                }
            }
        }

        assertEquals(onSurface, textLayout("Default").layoutInput.style.color)
        assertEquals(Color.Red, textLayout("Explicit").layoutInput.style.color)
    }

    private fun textLayout(text: String): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        rule.onNodeWithText(text, useUnmergedTree = true)
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(layouts)
        assertTrue("No text layout for $text", layouts.isNotEmpty())
        return layouts.single()
    }
}
