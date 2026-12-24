package app.frank.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Cold-start splash overlay: holds a settled mark until startup resolves, then
 *  plays the bloom exit before reporting dismissal; reduced motion cuts. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class FrankSplashTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `waits for entry and startup, then exits through the bloom`() {
        val ready = mutableStateOf(false)
        var dismissed = false
        rule.mainClock.autoAdvance = false
        rule.setContent {
            FrankSplash(ready = ready.value, onDismissed = { dismissed = true })
        }
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        rule.onNodeWithTag(FrankSplashTestTag).assertExists()

        // Entry finished, but startup is still unresolved: no exit yet.
        rule.mainClock.advanceTimeBy(SplashMotion.EntryTotalMs.toLong() + 100)
        rule.waitForIdle()
        assertFalse(dismissed)
        rule.onNodeWithTag(FrankSplashTestTag).assertExists()

        // Startup resolves: the exit plays before dismissal is reported.
        rule.runOnIdle { ready.value = true }
        rule.mainClock.advanceTimeBy(100)
        rule.waitForIdle()
        assertFalse(dismissed)

        rule.mainClock.advanceTimeBy(SplashMotion.ExitTotalMs.toLong() + 100)
        rule.waitForIdle()
        assertTrue(dismissed)
    }

    @Test
    fun `reduced motion cuts as soon as startup is ready`() {
        val ready = mutableStateOf(false)
        val dismissed = mutableStateOf(false)
        rule.setContent {
            CompositionLocalProvider(LocalReducedMotion provides true) {
                FrankSplash(ready = ready.value, onDismissed = { dismissed.value = true })
            }
        }
        rule.waitForIdle()
        assertFalse(dismissed.value)
        rule.onNodeWithTag(FrankSplashTestTag).assertExists()

        rule.runOnIdle { ready.value = true }
        rule.waitForIdle()
        rule.runOnIdle { assertTrue(dismissed.value) }
    }
}
