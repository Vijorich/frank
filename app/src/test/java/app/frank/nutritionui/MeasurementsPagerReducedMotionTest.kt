package app.frank.nutritionui

import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.nutrition.MetricKind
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
 * The measurements pill contract (DESIGN.md pane-pager table): a pill tap
 * animates the pager to the selected metric pane with the expressive fast
 * spatial token, and reduced motion jumps instead — springs ignore the
 * system animator scale. The effect under test is the production
 * [MetricPagerSelectionEffect], driven here by stand-in pills, so the
 * fraction stream is observable; the real-screen wiring is covered by the
 * serial [MeasurementsScreenCompactTest].
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MeasurementsPagerReducedMotionTest {

    @get:Rule
    val rule = createComposeRule()

    private val fractions = mutableStateListOf<Float>()

    private fun setAnimatorScale(scale: Float) {
        Settings.Global.putFloat(
            ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            scale,
        )
    }

    private fun setPills(): PagerState {
        lateinit var pagerState: PagerState
        val kinds = listOf(MetricKind.WEIGHT, MetricKind.WAIST, MetricKind.WRIST)
        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                var selected by remember { mutableStateOf(MetricKind.WEIGHT) }
                pagerState = rememberPagerState(initialPage = 0) { kinds.size }
                LaunchedEffect(pagerState) {
                    snapshotFlow { pagerState.currentPageOffsetFraction }
                        .collect { fractions.add(it) }
                }
                MetricPagerSelectionEffect(pagerState, kinds, selected) { selected = it }
                Column {
                    Row {
                        kinds.forEach { kind ->
                            Text(
                                kind.name,
                                Modifier
                                    .testTag("pill-${kind.name}")
                                    .clickable { selected = kind },
                            )
                        }
                    }
                    PanePager(
                        state = pagerState,
                        modifier = Modifier.fillMaxWidth().height(200.dp),
                    ) { Box(Modifier.fillMaxSize()) }
                }
            }
        }
        rule.waitForIdle()
        return pagerState
    }

    private fun setPillsAndTapWrist(): Pair<PagerState, Int> {
        val pagerState = setPills()
        val sampledBeforeTap = fractions.size
        rule.onNodeWithTag("pill-WRIST").performClick()
        rule.waitForIdle()
        return pagerState to sampledBeforeTap
    }

    @Test
    fun `reduced motion pill tap lands the pager without intermediate positions`() {
        setAnimatorScale(0f)
        val (pagerState, sampledBeforeTap) = setPillsAndTapWrist()

        assertEquals(2, pagerState.currentPage)
        assertEquals(0f, pagerState.currentPageOffsetFraction, 1e-4f)
        val postTap = fractions.subList(sampledBeforeTap, fractions.size).toList()
        assertTrue(
            "reduced motion must not produce intermediate positions (got $postTap)",
            postTap.none { abs(it) > 0.02f },
        )
    }

    @Test
    fun `default motion pill tap animates the pager through intermediate positions`() {
        setAnimatorScale(1f)
        val (pagerState, sampledBeforeTap) = setPillsAndTapWrist()

        assertEquals(2, pagerState.currentPage)
        val postTap = fractions.subList(sampledBeforeTap, fractions.size).toList()
        assertTrue(
            "the spring must produce intermediate positions (got $postTap)",
            postTap.any { abs(it) > 0.02f },
        )
    }

    @Test
    fun `external retarget cancels the in-flight step and lands on the newest selection`() {
        setAnimatorScale(1f)
        val pagerState = setPills()
        rule.mainClock.autoAdvance = false
        try {
            rule.onNodeWithTag("pill-WRIST").performClick()
            repeat(4) {
                rule.mainClock.advanceTimeByFrame()
                rule.waitForIdle()
            }
            rule.onNodeWithTag("pill-WAIST").performClick()
            repeat(400) {
                rule.mainClock.advanceTimeByFrame()
                rule.waitForIdle()
            }
        } finally {
            rule.mainClock.autoAdvance = true
        }
        rule.waitForIdle()

        assertEquals(
            "target=${pagerState.targetPage} current=${pagerState.currentPage} " +
                "offset=${pagerState.currentPageOffsetFraction} " +
                "scrolling=${pagerState.isScrollInProgress}",
            1,
            pagerState.currentPage,
        )
        assertTrue(
            "target=${pagerState.targetPage} current=${pagerState.currentPage} " +
                "offset=${pagerState.currentPageOffsetFraction} " +
                "scrolling=${pagerState.isScrollInProgress}",
            abs(pagerState.currentPageOffsetFraction) < 1e-4f,
        )
    }
}
