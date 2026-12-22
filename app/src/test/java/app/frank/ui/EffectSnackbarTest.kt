package app.frank.ui

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
class EffectSnackbarTest {

    @get:Rule
    val rule = createComposeRule()

    private var snackbar: ScreenSnackbar? = null

    private fun mountHost(content: @Composable () -> Unit = {}) {
        rule.setContent {
            val s = rememberScreenSnackbar()
            snackbar = s
            SnackbarHost(s.host)
            content()
        }
        rule.waitForIdle()
    }

    private fun awaitMessage(message: String) {
        rule.waitUntil(timeoutMillis = 5_000) {
            snackbar?.host?.currentSnackbarData?.visuals?.message == message
        }
    }

    @Test
    fun `action prompt defaults to indefinite with a dismiss action`() {
        mountHost()
        rule.runOnIdle {
            snackbar!!.show("Could not save", actionLabel = "Retry")
        }
        awaitMessage("Could not save")
        val visuals = snackbar!!.host.currentSnackbarData!!.visuals
        assertEquals(SnackbarDuration.Indefinite, visuals.duration)
        assertEquals("Retry", visuals.actionLabel)
        assertTrue(visuals.withDismissAction)
    }

    @Test
    fun `plain feedback times out and has no dismiss action`() {
        mountHost()
        rule.runOnIdle { snackbar!!.show("Saved") }
        awaitMessage("Saved")
        val visuals = snackbar!!.host.currentSnackbarData!!.visuals
        assertEquals(SnackbarDuration.Short, visuals.duration)
        assertNull(visuals.actionLabel)
        assertFalse(visuals.withDismissAction)
    }

    @Test
    fun `prompt honours the action and its indefinite dismiss affordance`() {
        val result = AtomicReference<SnackbarResult?>(null)
        rule.setContent {
            val s = rememberScreenSnackbar()
            snackbar = s
            SnackbarHost(s.host)
            LaunchedEffect(Unit) {
                result.set(s.prompt("Network failed", actionLabel = "Retry"))
            }
        }
        rule.waitForIdle()
        awaitMessage("Network failed")
        val visuals = snackbar!!.host.currentSnackbarData!!.visuals
        assertEquals(SnackbarDuration.Indefinite, visuals.duration)
        assertTrue(visuals.withDismissAction)
        rule.onNodeWithText("Retry").performClick()
        rule.waitUntil(timeoutMillis = 5_000) {
            result.get() == SnackbarResult.ActionPerformed
        }
    }

    @Test
    fun `replace dismisses the visible prompt and cancels queued ones`() {
        mountHost()
        rule.runOnIdle { snackbar!!.show("First") }
        awaitMessage("First")
        rule.runOnIdle {
            snackbar!!.show("Queued")
            snackbar!!.show("Replacement", replace = true)
        }
        awaitMessage("Replacement")
        // Let the replacement time out; the cancelled queued prompt must not follow.
        rule.mainClock.advanceTimeBy(10_000)
        rule.waitForIdle()
        rule.waitUntil(timeoutMillis = 5_000) {
            snackbar?.host?.currentSnackbarData == null
        }
        assertNull(snackbar!!.host.currentSnackbarData)
    }

    @Test
    fun `effect host reads the latest onEffect lambda after recomposition`() {
        val channel = Channel<String>(Channel.BUFFERED)
        val effects = channel.receiveAsFlow()
        var label: MutableState<String>? = null
        rule.setContent {
            val current = remember { mutableStateOf("old") }
            label = current
            val labelText = current.value
            val s = rememberEffectSnackbarHost(effects, "key") { show(labelText) }
            snackbar = s
            SnackbarHost(s.host)
        }
        rule.waitForIdle()
        rule.runOnIdle { label!!.value = "new" }
        rule.waitForIdle()
        channel.trySend("ping")
        awaitMessage("new")
    }

    @Test
    fun `replace keeps a visible destructive undo`() {
        mountHost()
        var undone = false
        rule.runOnIdle { snackbar!!.destructiveUndo("Deleted", "Undo") { undone = true } }
        awaitMessage("Deleted")
        rule.runOnIdle { snackbar!!.show("Could not save", replace = true) }
        rule.waitForIdle()
        assertEquals("Deleted", snackbar!!.host.currentSnackbarData?.visuals?.message)
        rule.onNodeWithText("Undo").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { undone }
    }

    @Test
    fun `replace keeps a queued destructive undo and still shows its own prompt after`() {
        mountHost()
        var undone = false
        rule.runOnIdle { snackbar!!.show("First") }
        awaitMessage("First")
        rule.runOnIdle {
            snackbar!!.destructiveUndo("Deleted", "Undo") { undone = true }
            snackbar!!.show("Could not save", replace = true)
        }
        awaitMessage("Deleted")
        rule.onNodeWithText("Undo").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { undone }
        awaitMessage("Could not save")
    }

    @Test
    fun `timed undo is long and runs only when the action is tapped`() {
        mountHost()
        var undone = false
        rule.runOnIdle { snackbar!!.undo("Removed", "Undo") { undone = true } }
        awaitMessage("Removed")
        val visuals = snackbar!!.host.currentSnackbarData!!.visuals
        assertEquals(SnackbarDuration.Long, visuals.duration)
        assertFalse(visuals.withDismissAction)
        assertFalse(undone)
        rule.onNodeWithText("Undo").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { undone }
        assertTrue(undone)
    }

    @Test
    fun `destructive undo is indefinite with dismiss and runs on Undo`() {
        mountHost()
        var undone = false
        rule.runOnIdle { snackbar!!.destructiveUndo("Deleted", "Undo") { undone = true } }
        awaitMessage("Deleted")
        val visuals = snackbar!!.host.currentSnackbarData!!.visuals
        assertEquals(SnackbarDuration.Indefinite, visuals.duration)
        assertTrue(visuals.withDismissAction)
        rule.onNodeWithText("Undo").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { undone }
        assertTrue(undone)
    }

    @Test
    fun `destructive undo dismissed does not run undo`() {
        mountHost()
        var undone = false
        rule.runOnIdle { snackbar!!.destructiveUndo("Deleted", "Undo") { undone = true } }
        awaitMessage("Deleted")
        rule.runOnIdle { snackbar!!.host.currentSnackbarData?.dismiss() }
        rule.waitUntil(timeoutMillis = 5_000) {
            snackbar?.host?.currentSnackbarData == null
        }
        assertFalse(undone)
    }
}
