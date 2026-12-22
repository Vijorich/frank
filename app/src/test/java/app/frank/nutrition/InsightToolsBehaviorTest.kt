package app.frank.nutrition

import app.frank.chatvm.ToolResultData
import app.frank.health.ActivityLevel
import app.frank.health.GoalDirection
import app.frank.health.HealthProfile
import app.frank.health.Sex
import app.frank.llm.FunctionCall
import app.frank.llm.ToolCall
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

/** Behavioural coverage for the read-only insight group: the deterministic insight
 *  block with correlations (including the opt-in cycle line) and the goal advisor
 *  surface. */
@RunWith(RobolectricTestRunner::class)
class InsightToolsBehaviorTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun repo(cycle: CycleContext = CycleContext.Empty): NutritionRepository =
        TestRepos.nutrition(cycle)

    private fun executor(
        store: NutritionRepository,
        profile: HealthProfile? = null,
    ): NutritionToolExecutor = NutritionToolExecutor(
        repo = store,
        widgets = object : WidgetsDisplayPort {
            override fun isEnabled(): Boolean = false
            override fun setEnabled(on: Boolean) {}
        },
        exportDir = tmp.newFolder(),
        profileProvider = { profile },
    )

    private suspend fun run(
        exec: NutritionToolExecutor,
        name: String,
        args: String = "{}",
    ): ToolResultData =
        exec.execute(ToolCall(id = "t1", function = FunctionCall(name, args)))

    /** A local timestamp [offsetDays] from today at noon, so a seeded entry is
     *  always on the expected day in the store's zone. */
    private fun isoAt(store: NutritionRepository, offsetDays: Int): String {
        val zone = store.zone()
        val date = LocalDate.parse(todayInTz(zone)).plusDays(offsetDays.toLong())
        return date.atTime(12, 0).atZone(zone).toInstant().toString()
    }

    private fun seedMeal(
        store: NutritionRepository,
        description: String,
        loggedAtIso: String,
        calories: Double = 500.0,
        proteinG: Double = 30.0,
    ) {
        store.logMeal(
            NutritionRepository.MealFields(
                description = description,
                mealType = "lunch",
                calories = calories,
                proteinG = proteinG,
                carbsG = 50.0,
                fatG = 15.0,
                fiberG = null,
                sugarG = null,
                caffeineMg = null,
            ),
            loggedAtIso = loggedAtIso,
            idempotencyKey = "",
        )
    }

    // ---- get_insights ----

    @Test
    fun `insights with no data says so instead of inventing signals`() = runTest {
        val result = run(executor(repo()), "get_insights")

        assertFalse(result.isError)
        assertTrue(result.contentText.contains("No trend or wellness signal stands out"))
        assertTrue(result.contentText.contains("No intake-vs-wellness correlation"))
    }

    @Test
    fun `insights enforces the days bounds`() = runTest {
        val result = run(
            executor(repo()),
            "get_insights",
            buildJsonObject { put("days", 5) }.toString(),
        )

        assertTrue(result.isError)
        assertTrue(result.contentText.contains("days out of range (7..365): 5"))
    }

    @Test
    fun `insights surface sleep debt from enabled sleep measurements`() = runTest {
        val store = repo()
        store.setMetricEnabled(MetricKind.SLEEP_MINUTES, true)
        for (offset in 1..5) {
            store.logMeasurement(MetricKind.SLEEP_MINUTES, 300.0, isoAt(store, -offset))
        }

        val result = run(executor(store), "get_insights")

        assertFalse(result.isError)
        assertTrue(result.contentText.contains("Sleep: avg 5 h"))
        assertTrue(result.contentText.contains("below the 7 h/night minimum"))
    }

    @Test
    fun `insights render intake-vs-wellness correlations`() = runTest {
        val store = repo()
        // Fifteen shared days, both series perfectly linear, so r is 1.0.
        for (i in 0 until 15) {
            val offset = -14 + i
            seedMeal(store, "Day $i lunch", isoAt(store, offset), calories = 2000.0 + 100.0 * i)
            store.logMeasurement(MetricKind.STEPS, 3000.0 + 500.0 * i, isoAt(store, offset))
        }

        val result = run(executor(store), "get_insights")

        assertFalse(result.isError)
        assertTrue(result.contentText.contains("Intake vs. wellness correlations over the last 30 days"))
        assertTrue(result.contentText.contains("Steps vs. calories: r = 1 over 15 shared days"))
        assertTrue(result.contentText.contains("strong positive association"))
    }

    @Test
    fun `insights stay silent about the cycle while tracking is off`() = runTest {
        val result = run(executor(repo()), "get_insights")

        assertFalse(result.isError)
        assertFalse(result.contentText.contains("Cycle day"))
    }

    @Test
    fun `insights add the luteal cycle line when tracking is on`() = runTest {
        var starts = emptyList<String>()
        val store = repo(
            cycle = object : CycleContext {
                override fun periodStarts(): List<String> = starts
                override fun flowLog(): List<String> = emptyList()
            },
        )
        // A period start 20 days ago puts today on cycle day 21 of 28: luteal.
        starts = listOf(shiftLocalDate(todayInTz(store.zone()), -20))

        val result = run(executor(store), "get_insights")

        assertFalse(result.isError)
        assertTrue(result.contentText.contains("Cycle day 21 of ~28 (luteal phase)"))
        assertTrue(
            result.contentText.contains(
                "water retention and higher appetite are typical this week.",
            )
        )
    }

    @Test
    fun `insights honour the correlation window end date`() = runTest {
        val store = repo()
        seedMeal(store, "Lunch", isoAt(store, -1), calories = 2000.0)
        store.logMeasurement(MetricKind.STEPS, 9000.0, isoAt(store, -1))

        val past = run(
            executor(store),
            "get_insights",
            buildJsonObject { put("days", 30); put("end_date", "2020-01-31") }.toString(),
        )

        assertFalse(past.isError)
        assertTrue(past.contentText.contains("No intake-vs-wellness correlation"))
    }

    // ---- get_goal_suggestions ----

    private fun seedGoals(store: NutritionRepository) {
        store.setGoals {
            it.copy(
                dailyCalories = 2000.0,
                dailyProteinG = 140.0,
                dailyCarbsG = 200.0,
                dailyFatG = 65.0,
                targetWeightG = 75_000.0,
                targetSetDateIso = todayInTz(store.zone())
                    .let { d -> shiftLocalDate(d, -10) },
                weeklyWeightChangeKg = -0.5,
            )
        }
    }

    @Test
    fun `goal suggestions without goals points at set_nutrition_goals`() = runTest {
        val result = run(executor(repo()), "get_goal_suggestions")

        assertFalse(result.isError)
        assertTrue(result.contentText.startsWith("No nutrition goals are set"))
        assertTrue(result.contentText.contains("set_nutrition_goals"))
    }

    @Test
    fun `goal suggestions without a profile says so and echoes current goals`() = runTest {
        val store = repo()
        seedGoals(store)

        val result = run(executor(store), "get_goal_suggestions")

        assertFalse(result.isError)
        assertTrue(result.contentText.contains("No health profile is stored"))
        assertTrue(result.contentText.contains("Current daily goals:"))
    }

    @Test
    fun `goal suggestions names missing profile inputs`() = runTest {
        val store = repo()
        seedGoals(store)
        val partial = HealthProfile(
            heightCm = 180f,
            sex = Sex.MALE,
            activityLevel = ActivityLevel.MODERATELY_ACTIVE,
        )

        val result = run(executor(store, partial), "get_goal_suggestions")

        assertFalse(result.isError)
        assertTrue(result.contentText.contains("missing"))
        assertTrue(result.contentText.contains("a logged weight"))
        assertTrue(result.contentText.contains("birth date"))
    }

    @Test
    fun `goal suggestions recalculate targets from profile and trend`() = runTest {
        val store = repo()
        seedGoals(store)
        store.logWeight(80_000.0, isoAt(store, -2), "")
        store.logWeight(79_800.0, isoAt(store, -1), "")
        val profile = HealthProfile(
            birthDateIso = "1990-01-01",
            heightCm = 180f,
            sex = Sex.MALE,
            activityLevel = ActivityLevel.MODERATELY_ACTIVE,
            goalDirection = GoalDirection.LOSE,
        )

        val result = run(executor(store, profile), "get_goal_suggestions")

        assertFalse(result.isError)
        assertTrue(result.contentText.startsWith("Goal advisory"))
        assertTrue(result.contentText.contains("Smoothed weight trend today:"))
        assertTrue(result.contentText.contains("Target weight: 75 kg"))
        assertTrue(result.contentText.contains("At the saved pace the target date is around"))
        assertTrue(result.contentText.contains("Recalculated daily targets"))
        assertTrue(result.contentText.contains("- Calories: "))
        assertTrue(result.contentText.contains("Energy basis: TDEE ~"))
    }
}
