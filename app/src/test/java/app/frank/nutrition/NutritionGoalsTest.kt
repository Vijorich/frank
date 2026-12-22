package app.frank.nutrition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NutritionGoalsTest {

    @Test
    fun `calories are the only default hard ceiling`() {
        assertEquals(listOf(GoalLimit.CALORIES), NutritionGoals().hardCeilings)
    }

    @Test
    fun `ceiling metadata alone does not make goals non-empty`() {
        assertTrue(NutritionGoals().isEmpty)
        assertTrue(NutritionGoals(hardCeilings = emptyList()).isEmpty)
        assertTrue(NutritionGoals(hardCeilings = listOf(GoalLimit.SUGAR)).isEmpty)
    }
}
