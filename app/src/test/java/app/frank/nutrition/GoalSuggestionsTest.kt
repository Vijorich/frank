package app.frank.nutrition

import app.frank.health.ActivityLevel
import app.frank.health.GoalDirection
import app.frank.health.HealthProfile
import app.frank.health.Sex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class GoalSuggestionsTest {

    // Fixed clock: age math must be deterministic, never LocalDate.now().
    private val today: LocalDate = LocalDate.of(2025, 6, 15)

    private fun birthIso(age: Int): String = today.minusYears(age.toLong()).toString()

    private fun profile(direction: GoalDirection?, age: Int = 30) = HealthProfile(
        heightCm = 175f,
        birthDateIso = birthIso(age),
        sex = Sex.MALE,
        activityLevel = ActivityLevel.SEDENTARY,
        goalDirection = direction,
    )

    private fun caloriesFor(direction: GoalDirection?, pace: Double? = null): Double =
        GoalSuggestions.calculate(profile(direction), 80f, today, null, pace).dailyCalories!!

    @Test
    fun `formula expenditure refuses every missing personalized input`() {
        val complete = profile(GoalDirection.MAINTAIN)
        val missing = listOf(
            complete.copy(heightCm = null),
            complete.copy(birthDateIso = null),
            complete.copy(sex = null),
            complete.copy(activityLevel = null),
        )

        missing.forEach { candidate ->
            assertNull(
                GoalSuggestions.formulaTdee(candidate, 80f, today),
            )
        }
        assertNull(GoalSuggestions.formulaTdee(complete, null, today))
    }

    @Test
    fun `defaults to maintenance when no goal`() {
        val maintain = caloriesFor(null)
        assertEquals(maintain, caloriesFor(GoalDirection.MAINTAIN), 0.0)
        assertEquals(2098.0, maintain, 1.0)
    }

    @Test
    fun `maintenance suggests science based macros`() {
        val g = GoalSuggestions.calculate(profile(GoalDirection.MAINTAIN), 80f, today)
        // Mifflin-St Jeor 1748.75 x 1.2 = 2098.5 kcal; protein 1.4 g/kg,
        // fat 1.0 g/kg within 20-35%, carbs the remainder, fiber floored at
        // the IOM AI for men under 51 (38 g), sodium 2300 mg ceiling.
        assertEquals(112.0, g.dailyProteinG!!, 0.0)
        assertEquals(80.0, g.dailyFatG!!, 0.0)
        assertEquals(233.0, g.dailyCarbsG!!, 0.0)
        assertEquals(38.0, g.dailyFiberG!!, 0.0)
        assertEquals(2300.0, g.dailySodiumMg!!, 0.0)
        // WHO: sugar limit <10% of calories; EFSA: caffeine 6 mg/kg capped at 400.
        assertEquals(52.0, g.dailySugarG!!, 0.0)
        assertEquals(400.0, g.dailyCaffeineMg!!, 0.0)
        // Water: 1 ml per kcal.
        assertEquals(g.dailyCalories!!, g.dailyWaterMl!!.toDouble(), 1.0)
    }

    @Test
    fun `lose subtracts and gain adds`() {
        // 7700 kcal per kg (Wishnofsky): 0.5 kg/wk = 550 kcal/day, 0.25 = 275.
        assertEquals(1672.0, caloriesFor(GoalDirection.LOSE), 0.0)
        assertEquals(2374.0, caloriesFor(GoalDirection.GAIN), 0.0)
    }

    @Test
    fun `pace scales calorie delta`() {
        assertEquals(1824.0, caloriesFor(GoalDirection.LOSE, -0.25), 0.0)
        assertEquals(2924.0, caloriesFor(GoalDirection.GAIN, 0.75), 0.0)
    }

    @Test
    fun `aggressive loss is raised to the sum of macro minimums`() {
        // -1.0 kg/wk wants 998.5 kcal; protein 144 g + fat floor 64 g (0.8 g/kg)
        // + the 130 g carb RDA need 1672 kcal — minimums win over the deficit.
        val g = GoalSuggestions.calculate(profile(GoalDirection.LOSE), 80f, today, null, -1.0)
        assertEquals(1672.0, g.dailyCalories!!, 0.0)
        assertEquals(130.0, g.dailyCarbsG!!, 0.0)
    }

    @Test
    fun `a floored pace reports the calorie floor and the milder pace it supports`() {
        // Same inputs as aggressiveLossIsRaisedToTheSumOfMacroMinimums: the -1.0
        // kg/wk request is overridden, so the diagnostics must say so and give
        // the pace 1672 kcal actually delivers ((1672 - 2098.5) x 7 / 7700).
        val s = GoalSuggestions.calculateDetailed(profile(GoalDirection.LOSE), 80f, today, null, -1.0)
        assertEquals(1672.0, s.calorieFloorKcal!!, 0.0)
        assertEquals(-0.388, s.effectiveWeeklyChangeKg!!, 0.001)
        // A pace the physiology can deliver is not floored.
        val ok = GoalSuggestions.calculateDetailed(profile(GoalDirection.LOSE), 80f, today, null, -0.25)
        assertNull(ok.calorieFloorKcal)
        assertEquals(-0.25, ok.effectiveWeeklyChangeKg!!, 0.0)
        // Maintenance carries no weekly change.
        assertNull(
            GoalSuggestions.calculateDetailed(
                profile(GoalDirection.MAINTAIN),
                80f,
                today
            ).effectiveWeeklyChangeKg
        )
    }

    @Test
    fun `obese user gets total weight protein and lbm fat by default`() {
        // Victor: 160 kg, 183 cm, 24 y, 40% body fat, lightly active, -0.5 kg/wk.
        val g = GoalSuggestions.calculate(
            profile(GoalDirection.LOSE, age = 24).copy(
                heightCm = 183f,
                activityLevel = ActivityLevel.LIGHTLY_ACTIVE
            ),
            160f,
            today,
            null,
            -0.5,
            bodyFatPermille = 400.0,
        )
        // Mifflin stays the default even with body fat known: 3064.5 kcal.
        assertEquals(3065.0, g.dailyCalories!!, 0.0)
        // Clinical obesity convention: 1.4 g/kg TOTAL weight = 224 g.
        assertEquals(224.0, g.dailyProteinG!!, 0.0)
        // Fat: 0.9 g/kg LBM = 86.4 g.
        assertEquals(86.0, g.dailyFatG!!, 0.0)
        assertEquals(348.0, g.dailyCarbsG!!, 0.0)
    }

    @Test
    fun `fat never drops below twenty percent of calories`() {
        // Very active light man: TDEE 3298.9 kcal, so 1.0 g/kg (70 g) would be
        // only 19% of the budget — the AMDR floor lifts fat to 20% (73 g).
        val g = GoalSuggestions.calculate(
            profile(GoalDirection.MAINTAIN, age = 25).copy(
                heightCm = 185f,
                activityLevel = ActivityLevel.EXTRA_ACTIVE
            ),
            70f,
            today,
        )
        assertEquals(3299.0, g.dailyCalories!!, 0.0)
        assertEquals(73.0, g.dailyFatG!!, 0.0)
    }

    @Test
    fun `elderly get a protein bump`() {
        // PROT-AGE: +0.2 g/kg from 65 — maintenance 1.4 -> 1.6 g/kg.
        val g = GoalSuggestions.calculate(profile(GoalDirection.MAINTAIN, age = 70), 80f, today)
        assertEquals(128.0, g.dailyProteinG!!, 0.0)
    }

    @Test
    fun `tiny woman never goes below physiological minimums`() {
        val g = GoalSuggestions.calculate(
            profile(GoalDirection.LOSE).copy(heightCm = 165f, sex = Sex.FEMALE),
            50f,
            today,
            null,
            -0.75,
        )
        // -0.75 kg/wk wants 639 kcal; protein 90 g + fat floor 40 g + 130 g carbs
        // need 1240 — calories are raised instead of breaking a macro floor.
        assertEquals(1240.0, g.dailyCalories!!, 0.0)
        assertEquals(130.0, g.dailyCarbsG!!, 0.0)
        // IOM AI for women under 51 is 25 g.
        assertEquals(25.0, g.dailyFiberG!!, 0.0)
    }

    @Test
    fun `minors get a capped pace`() {
        val g =
            GoalSuggestions.calculate(profile(GoalDirection.LOSE, age = 15), 80f, today, null, -1.0)
        assertEquals(1672.0, g.dailyCalories!!, 0.0)
        assertEquals(-0.5, g.weeklyWeightChangeKg!!, 0.0)
    }

    @Test
    fun `returned goals carry the resolved pace`() {
        assertEquals(
            -0.75,
            GoalSuggestions.calculate(
                profile(GoalDirection.LOSE),
                80f,
                today,
                null,
                -0.75
            ).weeklyWeightChangeKg!!,
            0.0
        )
        assertEquals(
            0.25,
            GoalSuggestions.calculate(
                profile(GoalDirection.GAIN),
                80f,
                today,
                null,
                null
            ).weeklyWeightChangeKg!!,
            0.0
        )
    }

    @Test
    fun `maintain has no pace`() {
        assertNull(
            GoalSuggestions.calculate(
                profile(GoalDirection.MAINTAIN),
                80f,
                today
            ).weeklyWeightChangeKg
        )
        assertNull(GoalSuggestions.calculate(profile(null), 80f, today).weeklyWeightChangeKg)
    }
}
