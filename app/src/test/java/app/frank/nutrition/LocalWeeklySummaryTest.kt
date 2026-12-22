package app.frank.nutrition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class LocalWeeklySummaryTest {

    private val utc = ZoneOffset.UTC

    private fun meal(
        id: String,
        calories: Double,
        proteinG: Double,
        loggedAtIso: String,
    ) = Meal(
        id = id,
        description = "Food",
        mealType = "lunch",
        calories = calories,
        proteinG = proteinG,
        loggedAtIso = loggedAtIso,
    )

    private fun buckets(vararg meals: Meal) =
        buildDailyBuckets(meals.toList(), emptyList(), "2026-01-01", "2026-01-07", utc)

    @Test
    fun `compact snapshot carries averages goal delta weight direction and top insights`() {
        val text = compactWeeklySnapshot(
            buckets = buckets(
                meal("1", 2000.0, 100.0, "2026-01-01T12:00:00Z"),
                meal("2", 2600.0, 110.0, "2026-01-02T12:00:00Z"),
            ),
            goals = NutritionGoals(dailyCalories = 2200.0),
            weights = listOf(
                WeightEntry("w1", 80_200.0, "2026-01-01T08:00:00Z"),
                WeightEntry("w2", 79_600.0, "2026-01-07T08:00:00Z"),
            ),
            zone = utc,
            units = DisplayUnits("cm", "kg"),
            insights = listOf("first insight", "second insight", "third insight"),
        )

        assertTrue(text.contains("7-day intake (2 of 7 days logged): 2300 kcal/day, 105 g protein/day."))
        assertTrue(text.contains("Calorie goal 2200 kcal/day: 100 kcal/day over target (105% of target)."))
        assertTrue(text.contains("Weight: 80.2 kg on 2026-01-01 → 79.6 kg on 2026-01-07 (down 0.6 kg)."))
        assertTrue(text.contains("  - first insight"))
        assertTrue(text.contains("  - second insight"))
        // The severity head only: the remainder waits behind get_nutrition_report.
        assertFalse(text.contains("third insight"))
        assertTrue(text.split("\n").size <= 8)
    }

    @Test
    fun `compact snapshot without goals omits the goal line`() {
        val text = compactWeeklySnapshot(
            buckets = buckets(meal("1", 2000.0, 100.0, "2026-01-01T12:00:00Z")),
            goals = NutritionGoals(),
            weights = emptyList(),
            zone = utc,
            units = DisplayUnits("cm", "kg"),
            insights = emptyList(),
        )
        assertFalse(text.contains("Calorie goal"))
        assertFalse(text.contains("Weight:"))
        assertEquals(1, text.split("\n").size)
    }

    @Test
    fun `compact snapshot with no logged data is one plain line`() {
        val text = compactWeeklySnapshot(
            buckets = buckets(),
            goals = NutritionGoals(dailyCalories = 2000.0),
            weights = emptyList(),
            zone = utc,
            units = DisplayUnits("cm", "kg"),
            insights = emptyList(),
        )
        assertEquals("Weekly stats: nothing logged in the last 7 days.", text)
    }

    @Test
    fun `single weigh-in reports the value without a direction`() {
        val text = compactWeeklySnapshot(
            buckets = buckets(),
            goals = null,
            weights = listOf(WeightEntry("w1", 80_200.0, "2026-01-03T08:00:00Z")),
            zone = utc,
            units = DisplayUnits("cm", "kg"),
            insights = emptyList(),
        )
        assertTrue(text.contains("Weight: 80.2 kg on 2026-01-03 (one weigh-in this week)."))
    }
}
