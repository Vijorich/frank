package app.frank

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue

/** Selects a metric from the dropdown and lets the pager settle. */
fun ComposeContentTestRule.openMetricPane(tag: String) {
    onNodeWithTag("metric-selector").performClick()
    awaitTag(tag)
    onNodeWithTag(tag).performScrollTo().performClick()
    waitForIdle()
}

/** [openMetricPane] without the tap: the menu option merely has to be reachable. */
fun ComposeContentTestRule.assertMetricPaneReachable(tag: String) {
    onNodeWithTag("metric-selector").performClick()
    awaitTag(tag)
    onNodeWithTag(tag).performScrollTo().assertExists()
}

/**
 * Compose-rule twin of the plain [app.frank.awaitUntil] poller: pumps the composition
 * (waitForIdle) between polls so idle-driven UI work settles, then asserts the
 * condition with a labeled timeout error instead of a silent fall-through.
 * Previously duplicated in ProviderDetailScreenTest / AddProviderScreenTest.
 *
 * The default budget is 5s: a healthy DataStore round-trip completes in milliseconds.
 * A caller that legitimately needs more passes an explicit timeout; keeping the default
 * short makes a broken wait fail fast instead of stalling the fork for 20s.
 */
fun ComposeContentTestRule.awaitUntil(
    label: String,
    timeoutMs: Long = 5_000,
    intervalMs: Long = 25,
    cond: () -> Boolean,
) {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (!cond()) {
        if (System.currentTimeMillis() >= deadline) {
            waitForIdle()
            assertTrue("awaitUntil('$label') timed out after ${timeoutMs}ms", cond())
        }
        Thread.sleep(intervalMs)
        waitForIdle()
    }
}

/** Screen data flows in from stores through a ViewModel after setContent, so an
 * immediate assertExists races the recomposition — visibly so when parallel
 * test forks load the machine. Wait for the node first, then assert on it. */
fun ComposeContentTestRule.awaitTag(tag: String, timeoutMs: Long = 5_000) {
    awaitUntil(tag, timeoutMs) { onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
}

/** Text-flavoured twin of [awaitTag] for readouts that appear with the data. */
fun ComposeContentTestRule.awaitText(text: String, timeoutMs: Long = 5_000) {
    awaitUntil(text, timeoutMs) { onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
}

/** Display-flavoured twin of [awaitText]: a node can sit in the semantics tree a frame
 *  before it is laid out into the visible window (first-frame races on real-activity
 *  screens under load), so poll the full isDisplayed assertion, not existence. */
fun ComposeContentTestRule.awaitDisplayedText(text: String, timeoutMs: Long = 5_000) {
    awaitUntil(text, timeoutMs) {
        runCatching { onAllNodesWithText(text).onFirst().assertIsDisplayed() }.isSuccess
    }
}

/** The navigation suite's item for [label]. The merged selectable node carries both the
 *  label and [SemanticsProperties.Selected], which keeps a bar item distinct from a
 *  screen title with the same text and from a content-description-only icon copy. */
fun suiteItemMatcher(label: String): SemanticsMatcher =
    SemanticsMatcher("suite item $label") { node ->
        val config = node.config
        config.contains(SemanticsProperties.Selected) && (
            (config.contains(SemanticsProperties.Text) &&
                config[SemanticsProperties.Text].any { it.text == label }) ||
                (config.contains(SemanticsProperties.ContentDescription) &&
                    config[SemanticsProperties.ContentDescription].any { it == label })
            )
    }

/**
 * The tab roots scroll under the overlay suite bar, and [performScrollTo] only
 * guarantees "displayed": a row that comes to rest inside the bar's footprint is
 * covered by the opaque bar, and a tap on it hits the bar, not the row. Scroll
 * the screen's vertical scroller a little further so the last-scrolled row
 * clears the bar. Clamped at the list end, where the root's tail spacer already
 * holds the clearance.
 */
fun ComposeContentTestRule.scrollPastSuiteBar(clearance: Dp = 160.dp) {
    val dy = with(density) { clearance.toPx() }
    onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, dy) }
    waitForIdle()
}
