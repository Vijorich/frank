package app.frank.nutritionui

import android.provider.Settings
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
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
 * The chevrons animate the pager (DESIGN.md diary day-change contract); springs
 * ignore the system animator scale, so reduced motion must take the scrollToPage
 * branch instead. The two paths are told apart by the pager's fraction stream,
 * sampled across the whole motion: the direct jump goes from page 100000 to
 * 99999 without ever producing an intermediate position, while the spring
 * passes through a run of fractions before settling.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class DiaryChevronReducedMotionTest {

    @get:Rule
    val rule = createComposeRule()

    private fun setAnimatorScale(scale: Float) {
        Settings.Global.putFloat(
            ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            scale,
        )
    }

    /** Composes the date row over a real pager, from the last diary page, and
     *  steps back with the chevron (the next-day one is disabled on today).
     *  The returned list holds every pager offset the motion produced. */
    private fun setContentAndStepBackWithChevron(): Pair<PagerState, List<Float>> {
        val fractions = mutableStateListOf<Float>()
        lateinit var pagerState: PagerState
        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                pagerState = rememberPagerState(initialPage = DIARY_PAGE_SPAN) {
                    DIARY_PAGE_SPAN + 1
                }
                LaunchedEffect(pagerState) {
                    snapshotFlow { pagerState.currentPageOffsetFraction }
                        .collect { fractions.add(it) }
                }
                Column {
                    DateNavRow(
                        date = "2026-11-10",
                        today = "2026-11-10",
                        dateFormat = null,
                        pagerState = pagerState,
                        onDate = {},
                    )
                    // The state only scrolls once a pager is laid out against it.
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxWidth().height(64.dp),
                    ) { Box(Modifier.fillMaxSize()) }
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Previous day").performClick()
        rule.waitForIdle()
        return pagerState to fractions
    }

    @Test
    fun `reduced motion chevron lands the pager directly with no intermediate positions`() {
        setAnimatorScale(0f)
        val (pagerState, fractions) = setContentAndStepBackWithChevron()

        assertEquals(DIARY_PAGE_SPAN - 1, pagerState.currentPage)
        assertEquals(0f, pagerState.currentPageOffsetFraction, 1e-4f)
        assertTrue(
            "reduced motion must not produce intermediate pager positions (got $fractions)",
            fractions.none { abs(it) > 0.02f },
        )
    }

    @Test
    fun `default motion chevron animates the pager through intermediate positions`() {
        setAnimatorScale(1f)
        val (pagerState, fractions) = setContentAndStepBackWithChevron()

        assertEquals(DIARY_PAGE_SPAN - 1, pagerState.currentPage)
        assertTrue(
            "the spring must produce intermediate pager positions (got $fractions)",
            fractions.any { abs(it) > 0.02f },
        )
    }
}
