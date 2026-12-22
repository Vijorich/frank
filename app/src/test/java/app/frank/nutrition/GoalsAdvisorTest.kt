package app.frank.nutrition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class GoalsAdvisorTest {

    private val zone: ZoneId = ZoneId.of("UTC")
    private val today: LocalDate = LocalDate.of(2026, 9, 28)

    private fun weightAt(day: LocalDate, grams: Double) =
        WeightEntry(day.toString(), grams, day.atTime(8, 0).atZone(zone).toInstant().toString())

    private fun mealOn(day: LocalDate, kcal: Double) = Meal(
        id = day.toString(),
        description = "meal",
        mealType = "lunch",
        calories = kcal,
        loggedAtIso = day.atTime(13, 0).atZone(zone).toInstant().toString(),
    )

    private fun goals(setDay: LocalDate, pace: Double, kcal: Double = 2000.0) = NutritionGoals(
        dailyCalories = kcal,
        weeklyWeightChangeKg = pace,
        targetSetDateIso = setDay.toString(),
    )

    @Test
    fun `no advice without an anchored weight goal`() {
        val noGoals = NutritionGoals()
        val noPace = goals(today.minusWeeks(6), 0.0)
        val noAnchor = NutritionGoals(dailyCalories = 2000.0, weeklyWeightChangeKg = -0.5)
        val weight = listOf(weightAt(today.minusWeeks(6), 90_000.0), weightAt(today, 84_000.0))
        for (g in listOf(noGoals, noPace, noAnchor)) {
            assertNull(
                GoalsAdvisor.evaluate(
                    g,
                    weight,
                    emptyList(),
                    NutritionSettings(),
                    zone,
                    today
                )
            )
        }
    }

    @Test
    fun `five kg of trend change asks for recalculation`() {
        val weight = listOf(weightAt(today.minusWeeks(2), 90_000.0), weightAt(today, 84_000.0))
        val advice = GoalsAdvisor.evaluate(
            goals(today.minusWeeks(2), -0.5), weight, emptyList(), NutritionSettings(), zone, today,
        )
        assertNotNull(advice)
        val recalibrate = advice as GoalsAdvice.Recalibrate
        assertEquals(2, recalibrate.weeksSinceSet)
        assertTrue(recalibrate.weightChangeKg < -5.0)
    }

    @Test
    fun `four weeks on the goal asks for recalculation`() {
        val weight = listOf(weightAt(today.minusWeeks(4), 84_000.0), weightAt(today, 83_800.0))
        val advice = GoalsAdvisor.evaluate(
            goals(today.minusWeeks(4), -0.25),
            weight,
            emptyList(),
            NutritionSettings(),
            zone,
            today,
        )
        assertTrue(advice is GoalsAdvice.Recalibrate)
    }

    @Test
    fun `flat trend with near-target intake flags a plateau`() {
        val setDay = today.minusWeeks(4)
        val weight = listOf(weightAt(today.minusWeeks(3), 84_000.0), weightAt(today, 84_000.0))
        val meals =
            (0 until 14).map { mealOn(today.minusDays(it.toLong()), 1950.0 + (it % 3) * 10) }
        val advice = GoalsAdvisor.evaluate(
            goals(setDay, -0.5),
            weight,
            meals,
            NutritionSettings(),
            zone,
            today
        )
        val plateau = advice as GoalsAdvice.Plateau
        assertEquals(-125, plateau.suggestedKcalDelta)
    }

    @Test
    fun `flat trend without adherence is not a plateau`() {
        val setDay = today.minusWeeks(4)
        val weight = listOf(weightAt(today.minusWeeks(3), 84_000.0), weightAt(today, 84_000.0))
        val meals = (0 until 14).map { mealOn(today.minusDays(it.toLong()), 2600.0) }
        // Intake far above target: the flat trend is adherence, not adaptation —
        // no plateau, but the 4-week clock still yields a recalibration.
        val advice = GoalsAdvisor.evaluate(
            goals(setDay, -0.5),
            weight,
            meals,
            NutritionSettings(),
            zone,
            today
        )
        assertTrue(advice is GoalsAdvice.Recalibrate)
    }

    @Test
    fun `still-moving trend is not a plateau`() {
        val setDay = today.minusWeeks(4)
        val weight = listOf(weightAt(today.minusWeeks(3), 85_500.0), weightAt(today, 83_500.0))
        val meals = (0 until 14).map { mealOn(today.minusDays(it.toLong()), 1950.0) }
        val advice = GoalsAdvisor.evaluate(
            goals(setDay, -0.5),
            weight,
            meals,
            NutritionSettings(),
            zone,
            today
        )
        assertTrue(advice is GoalsAdvice.Recalibrate)
    }

    @Test
    fun `weight gain goals nudge calories up`() {
        val setDay = today.minusWeeks(4)
        val weight = listOf(weightAt(today.minusWeeks(3), 70_000.0), weightAt(today, 70_000.0))
        val meals = (0 until 14).map { mealOn(today.minusDays(it.toLong()), 2510.0) }
        val advice = GoalsAdvisor.evaluate(
            goals(setDay, 0.25, kcal = 2500.0),
            weight,
            meals,
            NutritionSettings(),
            zone,
            today
        )
        val plateau = advice as GoalsAdvice.Plateau
        assertEquals(125, plateau.suggestedKcalDelta)
    }

    @Test
    fun `first week on a goal gives no advice`() {
        val weight = listOf(weightAt(today.minusDays(5), 84_000.0), weightAt(today, 83_000.0))
        assertNull(
            GoalsAdvisor.evaluate(
                goals(today.minusDays(5), -0.5),
                weight,
                emptyList(),
                NutritionSettings(),
                zone,
                today
            )
        )
    }
}
