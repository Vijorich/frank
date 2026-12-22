package app.frank.chatvm

import app.frank.health.ActivityLevel
import app.frank.health.DietStyle
import app.frank.health.GoalDirection
import app.frank.health.HealthProfile
import app.frank.health.Sex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatRunManagerPromptTest {

    private val today = java.time.LocalDate.of(2025, 6, 15)

    private fun profile() = HealthProfile(
        name = "Alex",
        birthDateIso = "1995-06-15",
        heightCm = 175f,
        sex = Sex.FEMALE,
        activityLevel = ActivityLevel.MODERATELY_ACTIVE,
        goalDirection = GoalDirection.LOSE,
        dietStyle = DietStyle.PESCATARIAN,
        allergies = listOf("peanuts"),
        diseases = listOf("asthma"),
        likedFoods = listOf("oatmeal"),
        dislikedFoods = listOf("broccoli"),
    )

    @Test
    fun `profile maps onto the profile variables`() {
        val vars = profileVars(profile(), 70f, 65f, -0.5, today)
        assertEquals("Alex", vars.username)
        assertEquals(30, vars.age)
        assertEquals(175f, vars.heightCm)
        assertEquals(70f, vars.weightKg)
        assertEquals(22.9f, vars.bmi ?: 0f, 0.05f)
        assertEquals("female", vars.sex)
        assertEquals("moderately active", vars.activityLevel)
        assertEquals("Goal: lose (target 65 kg, 0.5 kg/week)", vars.goalSentence)
        assertEquals(65f, vars.targetWeightKg)
        assertEquals("pescatarian", vars.diet)
        assertEquals(listOf("peanuts"), vars.allergies)
        assertEquals(listOf("asthma"), vars.healthConditions)
        assertEquals(listOf("oatmeal"), vars.likedFoods)
        assertEquals(listOf("broccoli"), vars.dislikedFoods)
    }

    @Test
    fun `empty profile maps onto empty variables`() {
        val vars = profileVars(HealthProfile(), null, null, null, today)
        assertEquals("", vars.username)
        assertNull(vars.age)
        assertNull(vars.heightCm)
        assertNull(vars.weightKg)
        assertNull(vars.bmi)
        assertEquals("", vars.sex)
        assertEquals("", vars.activityLevel)
        assertNull(vars.goalSentence)
        assertNull(vars.targetWeightKg)
        assertEquals("", vars.diet)
        assertEquals(emptyList<String>(), vars.allergies)
    }

    @Test
    fun `goal sentence combines target and pace`() {
        assertEquals(
            "Goal: lose (target 65 kg, 0.5 kg/week)",
            goalSentence(GoalDirection.LOSE, 65f, -0.5),
        )
        assertEquals(
            "Goal: gain (target 80 kg)",
            goalSentence(GoalDirection.GAIN, 80f, null),
        )
        assertEquals(
            "Goal: maintain (0.5 kg/week)",
            goalSentence(GoalDirection.MAINTAIN, null, 0.5),
        )
        assertEquals("Goal: maintain", goalSentence(GoalDirection.MAINTAIN, null, null))
        assertNull(goalSentence(null, 65f, -0.5))
    }

    @Test
    fun `zero pace counts as no pace`() {
        assertEquals(
            "Goal: lose (target 65 kg)",
            goalSentence(GoalDirection.LOSE, 65f, 0.0),
        )
    }

    @Test
    fun `bmi only renders when both values are plausible`() {
        assertEquals(22.9f, promptBmi(175f, 70f) ?: 0f, 0.05f)
        assertNull(promptBmi(null, 70f))
        assertNull(promptBmi(175f, null))
        assertNull(promptBmi(0f, 70f))
        assertNull(promptBmi(100f, 300f))
        assertNull(promptBmi(175f, Float.NaN))
    }

    @Test
    fun `enum display names are lowercase space joined`() {
        assertEquals("moderately active", displayWord(ActivityLevel.MODERATELY_ACTIVE))
        assertEquals("unspecified", displayWord(Sex.UNSPECIFIED))
        assertEquals("gain", displayWord(GoalDirection.GAIN))
    }
}
