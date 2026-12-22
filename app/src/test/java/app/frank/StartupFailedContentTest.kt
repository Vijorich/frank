package app.frank

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.di.StartupFailureKind
import app.frank.ui.FrankTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The startup gate must never show a Retry that cannot work, and must always show a
 *  way out. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class StartupFailedContentTest {

    @get:Rule
    val rule = createComposeRule()

    private fun content(
        kind: StartupFailureKind = StartupFailureKind.DATABASE,
        canRetry: Boolean = false,
        onRetry: () -> Unit = {},
        onRestart: () -> Unit = {},
        onReset: () -> Unit = {},
    ) {
        rule.setContent {
            FrankTheme {
                StartupFailedContent(
                    kind = kind,
                    error = IllegalStateException("Migration didn't properly handle: recipes"),
                    canRetry = canRetry,
                    onRetry = onRetry,
                    onRestart = onRestart,
                    onReset = onReset,
                )
            }
        }
    }

    @Test
    fun `a deterministic failure offers reset instead of a dead retry`() {
        content()

        rule.onNodeWithTag("startupFailureDetail")
            .assertTextContains("Migration didn't properly handle: recipes", substring = true)
        rule.onNodeWithTag("startupFailureRetry").assertDoesNotExist()
        rule.onNodeWithTag("startupFailureReset").assertIsDisplayed()
        rule.onNodeWithTag("startupFailureRestart").assertIsDisplayed()
    }

    @Test
    fun `a retryable settings failure keeps retry`() {
        content(kind = StartupFailureKind.SETTINGS, canRetry = true)

        rule.onNodeWithTag("startupFailureRetry").assertIsDisplayed()
        rule.onNodeWithTag("startupFailureReset").assertIsDisplayed()
        // One filled action, and it is the last one: the low-emphasis paths stack above
        // the primary (DESIGN.md §5.3).
        assertTrue(top("startupFailureRestart") < top("startupFailureRetry"))
        assertTrue(top("startupFailureReset") < top("startupFailureRetry"))
    }

    @Test
    fun `a deterministic database failure puts the reset below the restart`() {
        content(kind = StartupFailureKind.DATABASE)

        // The destructive action is primary only when nothing else can work, and it
        // still sits below the low-emphasis path.
        assertTrue(top("startupFailureRestart") < top("startupFailureReset"))
    }

    @Test
    fun `reset reports only after the confirmation`() {
        var resets = 0
        var restarts = 0
        content(onReset = { resets++ }, onRestart = { restarts++ })

        rule.onNodeWithTag("startupFailureReset").performClick()
        assertEquals(0, resets)
        rule.onNodeWithTag("startupFailureResetConfirm").performClick()

        assertEquals(1, resets)
        assertEquals(0, restarts)
    }

    @Test
    fun `the restart action is offered and reports`() {
        var restarts = 0
        content(onRestart = { restarts++ })

        rule.onNodeWithTag("startupFailureRestart").performClick()

        assertEquals(1, restarts)
    }

    @Test
    fun `a store failure leads with the restart, not the reset`() {
        content(kind = StartupFailureKind.STORE)

        rule.onNodeWithTag("startupFailureRestart").assertIsDisplayed()
        rule.onNodeWithTag("startupFailureReset").assertIsDisplayed()
        rule.onNodeWithTag("startupFailureRetry").assertDoesNotExist()
        // The restart is the filled action here: the reset is the text one above it.
        assertTrue(top("startupFailureReset") < top("startupFailureRestart"))
    }

    @Test
    fun `the detail keeps the first message line and truncates a long one`() {
        val detail = startupFailureDetail(
            StartupFailureKind.DATABASE,
            IllegalStateException("first line\nsecond line"),
        )!!
        assertEquals("DATABASE · IllegalStateException: first line", detail)

        val long = startupFailureDetail(
            StartupFailureKind.DATABASE,
            IllegalStateException("x".repeat(1_000)),
        )!!
        // A single over-long line is cut to the cap, not left to grow: the screen has
        // one small paragraph for it.
        assertEquals(320, long.length)
        assertTrue(long.startsWith("DATABASE · IllegalStateException: xxx"))
    }

    private fun top(tag: String): Float =
        rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.top
}
