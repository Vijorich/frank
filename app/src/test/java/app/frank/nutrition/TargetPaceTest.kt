package app.frank.nutrition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class TargetPaceTest {

    private val today: LocalDate = LocalDate.of(2026, 8, 27)

    @Test
    fun `pace spreads the remaining gap over the weeks left`() {
        assertEquals(
            -0.2,
            TargetPace.deriveWeeklyPaceKg(79_600.0, 80_000.0, today, today.plusDays(14))!!,
            1e-9,
        )
    }

    @Test
    fun `pace is positive when the target sits above the trend`() {
        assertEquals(
            0.35,
            TargetPace.deriveWeeklyPaceKg(81_000.0, 80_000.0, today, today.plusDays(20))!!,
            1e-9,
        )
    }

    @Test
    fun `a single day term derives the daily delta times seven`() {
        assertEquals(
            -1.4,
            TargetPace.deriveWeeklyPaceKg(80_200.0, 80_400.0, today, today.plusDays(1))!!,
            1e-9,
        )
    }

    @Test
    fun `a target date in the past is rejected`() {
        assertNull(TargetPace.deriveWeeklyPaceKg(79_000.0, 80_000.0, today, today.minusDays(1)))
    }

    @Test
    fun `today as the target date is rejected so the term is never zero`() {
        assertNull(TargetPace.deriveWeeklyPaceKg(79_000.0, 80_000.0, today, today))
    }

    @Test
    fun `missing inputs are rejected`() {
        assertNull(TargetPace.deriveWeeklyPaceKg(null, 80_000.0, today, today.plusDays(7)))
        assertNull(TargetPace.deriveWeeklyPaceKg(79_000.0, null, today, today.plusDays(7)))
        assertNull(TargetPace.deriveWeeklyPaceKg(79_000.0, 80_000.0, today, null))
    }
}