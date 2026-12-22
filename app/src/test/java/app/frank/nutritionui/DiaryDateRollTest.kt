package app.frank.nutritionui

import org.junit.Assert.assertEquals
import org.junit.Test

class DiaryDateRollTest {

    @Test
    fun `roll stays continuous across the pager current-page flip`() {
        assertRoll(currentPage = 99_999, offset = 0.25f, lower = 99_999, progress = 0.25f)
        assertRoll(currentPage = 99_999, offset = 0.5f, lower = 99_999, progress = 0.5f)
        assertRoll(currentPage = 100_000, offset = -0.5f, lower = 99_999, progress = 0.5f)
        assertRoll(currentPage = 100_000, offset = -0.25f, lower = 99_999, progress = 0.75f)
        assertRoll(currentPage = 100_000, offset = -0.0001f, lower = 99_999, progress = 0.9999f)
    }

    @Test
    fun `reverse drag retraces the same roll frames`() {
        assertRoll(currentPage = 100_000, offset = -0.25f, lower = 99_999, progress = 0.75f)
        assertRoll(currentPage = 100_000, offset = -0.5f, lower = 99_999, progress = 0.5f)
        assertRoll(currentPage = 99_999, offset = 0.5f, lower = 99_999, progress = 0.5f)
        assertRoll(currentPage = 99_999, offset = 0.25f, lower = 99_999, progress = 0.25f)
    }

    @Test
    fun `large page indices retain small drag deltas`() {
        assertRoll(currentPage = 99_999, offset = 0.0001f, lower = 99_999, progress = 0.0001f)
        assertRoll(currentPage = 100_000, offset = -0.0001f, lower = 99_999, progress = 0.9999f)
    }

    @Test
    fun `roll clamps at the first and last diary pages`() {
        assertRoll(currentPage = 0, offset = -0.25f, lower = 0, progress = 0f)
        assertRoll(
            currentPage = 100_000,
            offset = 0f,
            lower = 100_000,
            progress = 0f,
            lastPage = 100_000,
        )
        assertRoll(
            currentPage = 100_000,
            offset = 0.25f,
            lower = 100_000,
            progress = 0f,
            lastPage = 100_000,
        )
    }

    private fun assertRoll(
        currentPage: Int,
        offset: Float,
        lower: Int,
        progress: Float,
        lastPage: Int = 100_001,
    ) {
        assertEquals(
            "lower page for $currentPage $offset",
            lower,
            diaryRollLowerPage(currentPage, offset, lastPage),
        )
        assertEquals(
            "progress for $currentPage $offset",
            progress,
            diaryRollProgress(currentPage, offset, lastPage),
            0.000_001f,
        )
    }
}
