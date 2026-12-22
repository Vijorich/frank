package app.frank.nutrition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class GoalTargetSetDateTest {

    private fun repo(): NutritionRepository = TestRepos.nutrition()

    @Test
    fun `setting a target weight stamps today`() {
        val r = repo()
        r.setGoals { it.copy(targetWeightG = 70_000.0) }
        assertEquals(LocalDate.now(r.zone()).toString(), r.goals.value.targetSetDateIso)
    }

    @Test
    fun `changing the target weight re-stamps it`() {
        val r = repo()
        r.setGoals { it.copy(targetWeightG = 70_000.0, targetSetDateIso = "2020-01-01") }
        assertEquals(LocalDate.now(r.zone()).toString(), r.goals.value.targetSetDateIso)
    }

    @Test
    fun `an unrelated goals edit keeps the stamp`() {
        val r = repo()
        r.setGoals { it.copy(targetWeightG = 70_000.0) }
        val stamp = r.goals.value.targetSetDateIso
        r.setGoals { it.copy(dailyCalories = 2_400.0) }
        assertEquals(stamp, r.goals.value.targetSetDateIso)
        assertEquals(2_400.0, r.goals.value.dailyCalories!!, 0.0)
    }

    @Test
    fun `clearing the target clears the stamp`() {
        val r = repo()
        r.setGoals { it.copy(targetWeightG = 70_000.0) }
        r.setGoals { it.copy(targetWeightG = null) }
        assertNull(r.goals.value.targetSetDateIso)
    }

    @Test
    fun `a zero calorie goal is stored as no goal`() {
        val r = repo()
        r.setGoals { it.copy(dailyCalories = 0.0) }
        assertNull(r.goals.value.dailyCalories)
    }

    @Test
    fun `a target re-saved with the same weight does not move the stamp`() {
        val r = repo()
        r.setGoals { it.copy(targetWeightG = 70_000.0, targetSetDateIso = "2020-01-01") }
        val stamp = r.goals.value.targetSetDateIso
        r.setGoals { it.copy(targetWeightG = 70_000.0) }
        assertEquals(stamp, r.goals.value.targetSetDateIso)
    }
}
