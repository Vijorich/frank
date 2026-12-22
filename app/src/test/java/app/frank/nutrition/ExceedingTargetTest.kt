package app.frank.nutrition

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The shared "only an exceeded ceiling is over" rule and its goals overload. */
class ExceedingTargetTest {

    @Test
    fun `a ceiling past its target is over`() {
        assertTrue(exceedingTarget(isCeiling = true, value = 2_100.0, target = 2_000.0))
    }

    @Test
    fun `a ceiling at or under its target is not over`() {
        assertFalse(exceedingTarget(isCeiling = true, value = 2_000.0, target = 2_000.0))
        assertFalse(exceedingTarget(isCeiling = true, value = 1_500.0, target = 2_000.0))
    }

    @Test
    fun `a passed minimum is never over`() {
        assertFalse(exceedingTarget(isCeiling = false, value = 250.0, target = 100.0))
        assertFalse(exceedingTarget(isCeiling = false, value = 0.0, target = 100.0))
        assertFalse(exceedingTarget(isCeiling = false, value = 100.0, target = 0.0))
    }

    @Test
    fun `an unset target is never over`() {
        assertFalse(exceedingTarget(isCeiling = true, value = 9_999.0, target = null))
        assertFalse(exceedingTarget(isCeiling = false, value = 9_999.0, target = null))
    }

    @Test
    fun `a zero ceiling is broken by any consumption`() {
        assertTrue(exceedingTarget(isCeiling = true, value = 0.1, target = 0.0))
        assertFalse(exceedingTarget(isCeiling = true, value = 0.0, target = 0.0))
    }

    @Test
    fun `a negative target is never over`() {
        assertFalse(exceedingTarget(isCeiling = true, value = 500.0, target = -10.0))
    }

    @Test
    fun `isExceeded reads the ceiling and the target from the same goals`() {
        val goals = NutritionGoals(dailyCalories = 2_000.0)
        assertTrue(goals.isExceeded(GoalLimit.CALORIES, 2_100.0))
    }

    @Test
    fun `isExceeded ignores a limit that is not a hard ceiling`() {
        val goals = NutritionGoals(dailyCalories = 2_000.0, hardCeilings = emptyList())
        assertFalse(goals.isExceeded(GoalLimit.CALORIES, 2_100.0))
    }

    @Test
    fun `isExceeded ignores an unset limit`() {
        val goals = NutritionGoals(dailyCalories = 2_000.0)
        assertFalse(goals.isExceeded(GoalLimit.SUGAR, 999.0))
    }
}
