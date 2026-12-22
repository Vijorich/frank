package app.frank.nutrition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class GoalPaceTest {

    private val today: LocalDate = LocalDate.of(2026, 8, 27)

    @Test
    fun `slider tops out at the healthy one kilo without a derived pace`() {
        assertEquals(1.0f, GoalPace.sliderMaxKg(null), 1e-6f)
    }

    @Test
    fun `a derived pace below the healthy max keeps the healthy range`() {
        assertEquals(1.0f, GoalPace.sliderMaxKg(-0.4), 1e-6f)
    }

    @Test
    fun `a derived pace above the healthy max extends the slider to it`() {
        assertEquals(4.0f, GoalPace.sliderMaxKg(-4.0), 1e-6f)
    }

    @Test
    fun `the extended max rounds up onto the slider grid`() {
        assertEquals(1.25f, GoalPace.sliderMaxKg(1.234), 1e-6f)
        assertEquals(4.05f, GoalPace.sliderMaxKg(4.01), 1e-6f)
    }

    @Test
    fun `a non-finite derived pace falls back to the healthy max`() {
        assertEquals(1.0f, GoalPace.sliderMaxKg(Double.NaN), 1e-6f)
        assertEquals(1.0f, GoalPace.sliderMaxKg(Double.POSITIVE_INFINITY), 1e-6f)
    }

    @Test
    fun `magnitude clamps into the zero point one to max band`() {
        assertEquals(0.1f, GoalPace.clampMagnitude(0.05f, 1.0f), 1e-6f)
        assertEquals(1.0f, GoalPace.clampMagnitude(1.4f, 1.0f), 1e-6f)
        assertEquals(1.8f, GoalPace.clampMagnitude(1.8f, 2.0f), 1e-6f)
        assertEquals(2.0f, GoalPace.clampMagnitude(4f, 2.0f), 1e-6f)
    }

    @Test
    fun `a loss at the chosen pace lands the estimate weeks out`() {
        assertEquals(
            LocalDate.of(2026, 10, 8),
            GoalPace.estimateTargetDate(80_000.0, 77_000.0, -0.5, today),
        )
    }

    @Test
    fun `a gain at the chosen pace lands the estimate weeks out`() {
        assertEquals(
            LocalDate.of(2026, 10, 22),
            GoalPace.estimateTargetDate(70_000.0, 72_000.0, 0.25, today),
        )
    }

    @Test
    fun `a partial week rounds the estimate up to the next day`() {
        assertEquals(
            today.plusDays(45),
            GoalPace.estimateTargetDate(80_000.0, 76_800.0, -0.5, today),
        )
    }

    @Test
    fun `a pace fighting the gap yields no estimate`() {
        assertNull(GoalPace.estimateTargetDate(80_000.0, 77_000.0, 0.5, today))
        assertNull(GoalPace.estimateTargetDate(80_000.0, 83_000.0, -0.5, today))
    }

    @Test
    fun `a zero pace never arrives`() {
        assertNull(GoalPace.estimateTargetDate(80_000.0, 77_000.0, 0.0, today))
    }

    @Test
    fun `an on-trend target is estimated for today`() {
        assertEquals(today, GoalPace.estimateTargetDate(80_000.0, 80_000.0, -0.5, today))
    }

    @Test
    fun `missing inputs yield no estimate`() {
        assertNull(GoalPace.estimateTargetDate(null, 77_000.0, -0.5, today))
        assertNull(GoalPace.estimateTargetDate(80_000.0, null, -0.5, today))
        assertNull(GoalPace.estimateTargetDate(80_000.0, 77_000.0, null, today))
        assertNull(GoalPace.estimateTargetDate(80_000.0, 77_000.0, Double.NaN, today))
    }

    @Test
    fun `only a pace beyond the healthy max is risky and one is not`() {
        assertEquals(false, GoalPace.isRisky(1.0))
        assertEquals(false, GoalPace.isRisky(-1.0))
        assertEquals(false, GoalPace.isRisky(0.5))
        assertEquals(false, GoalPace.isRisky(null))
        assertEquals(true, GoalPace.isRisky(1.05))
        assertEquals(true, GoalPace.isRisky(-4.0))
    }
}

