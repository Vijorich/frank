package app.frank.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.R
import app.frank.settings.ThemeMode
import app.frank.ui.FrankTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * DESIGN.md §3.5 chat-disclosure contract: the payload unfolds below its process
 * row, which stays where it is, and the following content is pushed down through
 * an intermediate frame instead of jumping.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ExpandableBlockMotionTest {

    @get:Rule
    val rule = createComposeRule()

    private fun setBlock() {
        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT) {
                Column {
                    ExpandableMessageBlock(
                        id = "reasoning-1",
                        icon = ImageVector.vectorResource(R.drawable.lightbulb),
                        title = "Reasoning",
                        expandContentDescription = R.string.cd_expand_reasoning,
                        collapseContentDescription = R.string.cd_collapse_reasoning,
                    ) {
                        Text("payload", Modifier.testTag("payload"))
                    }
                    Text("after", Modifier.testTag("after"))
                }
            }
        }
        rule.waitForIdle()
    }

    private fun top(tag: String): Float =
        rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.top

    @Test
    fun `disclosure announces its expanded state`() {
        setBlock()
        val reasoning = rule.onNodeWithText("Reasoning")
        reasoning.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed")
        )
        reasoning.performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Reasoning").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded")
        )
    }

    @Test
    fun `initially expanded answer unfolds on first open through a frame`() {
        rule.mainClock.autoAdvance = false
        try {
            rule.setContent {
                FrankTheme(mode = ThemeMode.LIGHT) {
                    Column {
                        ExpandableMessageBlock(
                            id = "answer-1",
                            icon = ImageVector.vectorResource(R.drawable.lightbulb),
                            title = "Reasoning",
                            expandContentDescription = R.string.cd_expand_reasoning,
                            collapseContentDescription = R.string.cd_collapse_reasoning,
                            initiallyExpanded = true,
                        ) {
                            Text("payload", Modifier.testTag("payload"))
                        }
                        Text("after", Modifier.testTag("after"))
                    }
                }
            }
            val start = top("after")
            val tops = mutableListOf<Float>()
            repeat(40) {
                rule.mainClock.advanceTimeByFrame()
                rule.waitForIdle()
                tops.add(top("after"))
            }
            val settled = tops.last()
            assertTrue(
                "the answer reveal must push the following content down " +
                    "(start=$start settled=$settled)",
                settled > start + 1f,
            )
            assertTrue(
                "the answer reveal must pass through an intermediate frame (samples=$tops)",
                tops.any { it > start + 0.5f && it < settled - 0.5f },
            )
            rule.onNodeWithTag("payload").assertExists()
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `expanding a disclosure pushes the following content through a frame`() {
        setBlock()
        val collapsedAfter = top("after")
        val headerBefore = rule.onNodeWithText("Reasoning").fetchSemanticsNode().boundsInRoot.top

        rule.mainClock.autoAdvance = false
        val tops = mutableListOf<Float>()
        val headerTops = mutableListOf<Float>()
        try {
            rule.onNodeWithText("Reasoning").performClick()
            repeat(40) {
                rule.mainClock.advanceTimeByFrame()
                rule.waitForIdle()
                tops.add(top("after"))
                headerTops.add(rule.onNodeWithText("Reasoning").fetchSemanticsNode().boundsInRoot.top)
            }
        } finally {
            rule.mainClock.autoAdvance = true
        }

        val settled = tops.last()
        assertTrue(
            "the disclosure must push the next line down (collapsed=$collapsedAfter settled=$settled)",
            settled > collapsedAfter + 1f,
        )
        assertTrue(
            "the push must pass through an intermediate frame (samples=$tops)",
            tops.any { it > collapsedAfter + 0.5f && it < settled - 0.5f },
        )
        assertEquals(
            "the process row must not move",
            headerBefore,
            headerTops.first(),
            0.5f,
        )
        assertTrue(
            "the process row must stay put for the whole transition (tops=${headerTops.distinct()})",
            headerTops.all { it == headerTops.first() },
        )
        rule.onNodeWithTag("payload").assertExists()
    }
}
