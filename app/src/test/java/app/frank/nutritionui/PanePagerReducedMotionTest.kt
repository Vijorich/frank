package app.frank.nutritionui

import android.provider.Settings
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.settings.ThemeMode
import app.frank.ui.FrankTheme
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * [PanePager] wires the shared pager contract: programmatic steps ride
 * `rememberPanePagerStep` and the fling settle swaps its snap spec for
 * `snap()` under reduced motion (DESIGN.md pane-pager contract). The witness
 * is the fraction stream split at the release: the finger phase is allowed
 * intermediates in every mode (it stays finger-controlled), but the settle
 * must add none at animator scale 0 — neither from the snap on a slow drag
 * nor from the decay approach on a fast fling — while the default spring
 * produces a run of them.
 *
 * The v2 rule runs composition on a test dispatcher, so injected events are
 * processed in pumps, not during the injection call: the drag is injected
 * with the finger still down, a pump plays every move and lets the sampler
 * record the finger phase, and only then is the release injected. Samples
 * recorded after that point are settle-phase by construction.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PanePagerReducedMotionTest {

    @get:Rule
    val rule = createComposeRule()

    private val fractions = mutableStateListOf<Float>()
    private var sizeAfterDrag = 0

    private fun setAnimatorScale(scale: Float) {
        Settings.Global.putFloat(
            ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            scale,
        )
    }

    private fun setPager(startPage: Int = 1): PagerState {
        lateinit var pagerState: PagerState
        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                pagerState = rememberPagerState(initialPage = startPage) { 3 }
                LaunchedEffect(pagerState) {
                    snapshotFlow { pagerState.currentPageOffsetFraction }
                        .collect { fractions.add(it) }
                }
                PanePager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize(),
                ) { Box(Modifier.fillMaxSize()) }
            }
        }
        rule.waitForIdle()
        return pagerState
    }

    /** Drags from the right edge toward the left, past the halfway flip
     *  point, with the finger still down when the call returns. [slow]
     *  spreads the same distance over ~1.2 s so the release velocity is
     *  negligible (positional threshold decides the target); the fast
     *  variant crosses in ~64 ms and flings. */
    private fun dragLeft(slow: Boolean) {
        rule.onRoot().performTouchInput {
            down(Offset(width * 0.9f, height * 0.5f))
            val steps = if (slow) 40 else 8
            val millis = if (slow) 30L else 8L
            for (i in 1..steps) {
                moveTo(Offset(width * (0.9f - 0.8f * i / steps), height * 0.5f))
                advanceEventTime(millis)
            }
        }
        // Play every move and let the sampler record the finger phase before
        // the release enters the stream.
        rule.waitForIdle()
        sizeAfterDrag = fractions.size
    }

    private fun release() {
        rule.onRoot().performTouchInput { up() }
        rule.waitForIdle()
    }

    private fun postReleaseFractions(): List<Float> =
        fractions.subList(sizeAfterDrag, fractions.size).toList()

    @Test
    fun `reduced motion slow drag settles without post-release intermediates`() {
        setAnimatorScale(0f)
        val pagerState = setPager()
        dragLeft(slow = true)
        release()

        assertEquals(2, pagerState.currentPage)
        assertEquals(0f, pagerState.currentPageOffsetFraction, 1e-4f)
        assertTrue(
            "reduced motion must not produce settle positions (got ${postReleaseFractions()})",
            postReleaseFractions().none { abs(it) > 0.02f },
        )
    }

    @Test
    fun `reduced motion fast fling settles without post-release intermediates`() {
        setAnimatorScale(0f)
        val pagerState = setPager()
        dragLeft(slow = false)
        release()

        assertEquals(2, pagerState.currentPage)
        assertEquals(0f, pagerState.currentPageOffsetFraction, 1e-4f)
        assertTrue(
            "reduced motion must not produce settle positions (got ${postReleaseFractions()})",
            postReleaseFractions().none { abs(it) > 0.02f },
        )
    }

    @Test
    fun `default motion slow drag settles through intermediates`() {
        setAnimatorScale(1f)
        val pagerState = setPager()
        dragLeft(slow = true)
        release()

        assertEquals(2, pagerState.currentPage)
        assertTrue(
            "the spring must produce settle positions (got ${postReleaseFractions()})",
            postReleaseFractions().any { abs(it) > 0.02f },
        )
    }

    @Test
    fun `default motion fast fling settles through intermediates`() {
        setAnimatorScale(1f)
        val pagerState = setPager()
        dragLeft(slow = false)
        release()

        assertEquals(2, pagerState.currentPage)
        assertTrue(
            "the spring must produce settle positions (got ${postReleaseFractions()})",
            postReleaseFractions().any { abs(it) > 0.02f },
        )
    }
}
