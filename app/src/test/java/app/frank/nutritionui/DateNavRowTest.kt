package app.frank.nutritionui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.ui.FrankTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class DateNavRowTest {

    @get:Rule
    val rule = createComposeRule()

    private lateinit var pager: PagerState

    @Test
    fun `previous chevron animates the pager instead of snapping`() {
        setDateRow(initialPage = 100_000, date = "2026-11-10")
        rule.onNodeWithContentDescription("Next day").assertIsNotEnabled()

        rule.mainClock.autoAdvance = false
        try {
            rule.onNodeWithContentDescription("Previous day").performClick()
            rule.runOnIdle { assertEquals(99_999, pager.targetPage) }

            rule.mainClock.advanceTimeBy(16)
            rule.runOnIdle {
                assertTrue("one-frame snap", pager.isScrollInProgress)
                assertEquals(100_000, pager.currentPage)
            }

            rule.mainClock.advanceTimeBy(2_000)
            rule.waitForIdle()
            rule.runOnIdle { assertEquals(99_999, pager.currentPage) }
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `next chevron animates and exposes only one semantic date`() {
        setDateRow(initialPage = 99_999, date = "2026-11-09")

        rule.mainClock.autoAdvance = false
        try {
            rule.onNodeWithContentDescription("Next day").performClick()
            rule.runOnIdle { assertEquals(100_000, pager.targetPage) }

            rule.mainClock.advanceTimeBy(16)
            rule.runOnIdle {
                assertTrue("one-frame snap", pager.isScrollInProgress)
                assertEquals(99_999, pager.currentPage)
            }
            rule.onNodeWithText("2026-11-09").assertExists()
            rule.onNodeWithText("2026-11-10").assertDoesNotExist()

            rule.mainClock.advanceTimeBy(2_000)
            rule.waitForIdle()
            rule.runOnIdle { assertEquals(100_000, pager.currentPage) }
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `real pager offset maps to the same date roll position`() {
        setDateRow(initialPage = 99_999, date = "2026-11-09")

        rule.runOnIdle { pager.requestScrollToPage(100_000, -0.25f) }
        rule.waitForIdle()

        rule.runOnIdle {
            assertEquals(100_000, pager.currentPage)
            assertEquals(-0.25f, pager.currentPageOffsetFraction, 0.0001f)
            assertEquals(-0.75f, pager.getOffsetDistanceInPages(99_999), 0.0001f)
            assertEquals(
                99_999,
                diaryRollLowerPage(pager.currentPage, pager.currentPageOffsetFraction, 100_000),
            )
            assertEquals(
                0.75f,
                diaryRollProgress(pager.currentPage, pager.currentPageOffsetFraction, 100_000),
                0.0001f,
            )
        }
    }

    private fun setDateRow(initialPage: Int, date: String) {
        rule.setContent {
            FrankTheme {
                val pagerState = rememberPagerState(initialPage = initialPage) { 100_001 }
                pager = pagerState
                Column {
                    DateNavRow(
                        date = date,
                        today = "2026-11-10",
                        dateFormat = "iso",
                        pagerState = pagerState,
                        onDate = {},
                    )
                    PanePager(
                        state = pagerState,
                        modifier = Modifier.fillMaxWidth().height(120.dp),
                    ) {}
                }
            }
        }
    }
}
