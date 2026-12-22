package app.frank.nutritionui

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.logManualMeal
import app.frank.nutrition.logManualWater
import app.frank.nutrition.TestRepos
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ManualWaterAddTest {

    private fun repo(): NutritionRepository =
        TestRepos.nutrition()

    @Test
    fun `same quick amount can be logged several times in a row`() {
        val r = repo()
        repeat(3) { logManualWater(r, ZoneId.of("UTC"), "2026-09-04", 250) }
        assertEquals(3, r.water.value.size)
        assertEquals(750, r.water.value.sumOf { it.amountMl })
    }

    @Test
    fun `replay of the same call still deduplicates`() {
        val r = repo()
        val first = r.logWater(250, "2026-09-04T12:00:00Z")
        val replay = r.logWater(250, "2026-09-04T12:00:00Z")
        assertEquals(1, r.water.value.size)
        assertEquals(first.entry.id, replay.entry.id)
        assertEquals(true, replay.deduplicated)
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ManualMealAddTest {

    private val oatmeal = NutritionRepository.MealFields(
        description = "Oatmeal",
        mealType = "breakfast",
        calories = 120.0,
        proteinG = null,
        carbsG = null,
        fatG = null,
        fiberG = null,
        sugarG = null,
        caffeineMg = null,
        notes = null,
    )

    @Test
    fun `same meal can be saved several times in a row`() {
        val r = TestRepos.nutrition()
        val iso = "2026-09-04T08:00:00Z"
        repeat(2) { logManualMeal(r, oatmeal, iso) }
        assertEquals(2, r.meals.value.size)
        assertEquals(2, r.mealsOn("2026-09-04").size)
    }
}
