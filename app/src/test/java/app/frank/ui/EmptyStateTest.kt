package app.frank.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class EmptyStateTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `the title centers in a narrow host`() {
        val title = "No weight entries yet. Log your first measurement."
        rule.setContent {
            FrankTheme {
                Box(Modifier.width(200.dp)) {
                    EmptyState(
                        title = title,
                        icon = ImageVector.vectorResource(R.drawable.monitoring)
                    )
                }
            }
        }
        rule.waitForIdle()
        val bounds = rule.onNodeWithText(title).fetchSemanticsNode().boundsInRoot
        val center = (bounds.left + bounds.right) / 2f
        val expected = with(rule.density) { 100.dp.toPx() }
        assertEquals("title centered in the host", expected, center, 2f)
    }

    @Test
    fun `full and section variants share one icon plate size`() {
        rule.setContent {
            FrankTheme {
                Column {
                    EmptyState(
                        title = "Full",
                        icon = ImageVector.vectorResource(R.drawable.monitoring),
                        size = EmptyStateSize.FULL,
                    )
                    EmptyState(
                        title = "Section",
                        icon = ImageVector.vectorResource(R.drawable.monitoring),
                        size = EmptyStateSize.SECTION,
                    )
                }
            }
        }
        rule.waitForIdle()
        val plates = rule.onAllNodesWithTag("emptyStatePlate").fetchSemanticsNodes()
        assertEquals("one plate per state", 2, plates.size)
        val platePx = with(rule.density) { Dimens.emptyStatePlateSize.toPx() }
        plates.forEach { plate ->
            assertEquals("plate width", platePx, plate.size.width.toFloat(), 1f)
            assertEquals("plate height", platePx, plate.size.height.toFloat(), 1f)
        }
    }

    @Test
    fun `description and action render when provided`() {
        val description = "Start a conversation and it will be saved here"
        val actionLabel = "Clear search"
        var clicked = false
        rule.setContent {
            FrankTheme {
                EmptyState(
                    title = "No chats match",
                    icon = ImageVector.vectorResource(R.drawable.search),
                    description = description,
                    action = {
                        AppTextButton(onClick = { clicked = true }) { Text(actionLabel) }
                    },
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText(description).assertExists()
        rule.onNodeWithText(actionLabel).assertExists().performClick()
        assertTrue("action lambda runs", clicked)
    }
}
