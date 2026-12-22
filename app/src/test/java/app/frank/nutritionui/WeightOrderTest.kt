package app.frank.nutritionui

import app.frank.nutrition.WeightEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * History rows must follow the parsed instant, never the raw ISO string:
 * `Instant.now()` writes fractional seconds ("…T10:00:30.500Z") while a truncated
 * timestamp has none ("…T10:00:30Z"), and as raw strings the shorter one sorts AFTER
 * the longer one although it is earlier on the timeline. The trend deltas read this
 * order (row N is measured against row N+1), so a wrong order inverts every glyph.
 */
class WeightOrderTest {

    @Test
    fun `whole-second and fractional-second entries keep their chronological order`() {
        val wholeSecond = WeightEntry("whole", 71_000.0, "2026-07-01T10:00:30Z")
        val fractional = WeightEntry("fractional", 72_000.0, "2026-07-01T10:00:30.500Z")

        val ordered = historyNewestFirst(listOf(wholeSecond, fractional)) { it.loggedAtIso }

        assertEquals(listOf("fractional", "whole"), ordered.map { it.id })
    }

    @Test
    fun `each row is measured against the record before it`() {
        val entries = listOf(
            WeightEntry("new", 70_000.0, "2026-07-03T08:00:00Z"),
            WeightEntry("mid", 70_400.0, "2026-07-02T08:00:00Z"),
            WeightEntry("old", 71_000.0, "2026-07-01T08:00:00Z"),
        )

        val ordered = historyNewestFirst(entries) { it.loggedAtIso }

        assertEquals(-400.0, deltaVsPrevious(ordered, 0) { it.weightG }!!, 1e-9)
        assertEquals(-600.0, deltaVsPrevious(ordered, 1) { it.weightG }!!, 1e-9)
        assertNull(deltaVsPrevious(ordered, 2) { it.weightG })
    }
}
