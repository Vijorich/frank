package app.frank.nutrition

import app.frank.health.GoalDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WeightPaceTest {

    @Test
    fun `calorie delta matches weekly rate`() {
        // 7700 kcal per kg of body-weight change (Wishnofsky).
        assertEquals(-550.0, WeightPace.calorieDeltaPerDay(-0.5), 0.001)
        assertEquals(275.0, WeightPace.calorieDeltaPerDay(0.25), 0.001)
        assertEquals(1100.0, WeightPace.calorieDeltaPerDay(1.0), 0.001)
        assertEquals(0.0, WeightPace.calorieDeltaPerDay(0.0), 0.001)
    }

    @Test
    fun `minors get a halved pace ceiling`() {
        assertEquals(0.5f, WeightPace.maxWeeklyKg(15), 0.0f)
        assertEquals(1.0f, WeightPace.maxWeeklyKg(18), 0.0f)
        assertEquals(1.0f, WeightPace.maxWeeklyKg(null), 0.0f)
    }

    @Test
    fun `defaults match direction`() {
        assertEquals(-0.5, WeightPace.defaultWeeklyChange(GoalDirection.LOSE), 0.0)
        assertEquals(0.25, WeightPace.defaultWeeklyChange(GoalDirection.GAIN), 0.0)
        assertEquals(0.0, WeightPace.defaultWeeklyChange(GoalDirection.MAINTAIN), 0.0)
        assertEquals(0.0, WeightPace.defaultWeeklyChange(null), 0.0)
    }

    @Test
    fun `signed applies direction sign`() {
        assertEquals(-0.5, WeightPace.signed(0.5f, GoalDirection.LOSE)!!, 0.0)
        assertEquals(0.25, WeightPace.signed(0.25f, GoalDirection.GAIN)!!, 0.0)
        assertNull(WeightPace.signed(0.5f, GoalDirection.MAINTAIN))
        assertNull(WeightPace.signed(0.5f, null))
    }

    @Test
    fun `magnitude absolutes and clamps`() {
        assertEquals(0.5, WeightPace.magnitude(-0.5).toDouble(), 0.0)
        assertEquals(1.0, WeightPace.magnitude(3.0).toDouble(), 0.0)
        assertEquals(0.1, WeightPace.magnitude(0.0).toDouble(), 1e-6)
    }
}
