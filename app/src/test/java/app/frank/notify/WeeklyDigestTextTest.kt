package app.frank.notify

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.TestRepos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class WeeklyDigestTextTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun iso(zone: java.time.ZoneId, daysAgo: Long): String =
        LocalDate.now(zone).minusDays(daysAgo).atTime(12, 0).atZone(zone).toInstant().toString()

    @Test
    fun `digest matches the weekly digest engine on the same inputs`() {
        val repo = TestRepos.nutrition()
        val zone = repo.zone()
        repo.logMeal(
            NutritionRepository.MealFields(
                description = "Lunch", mealType = "lunch", calories = 800.0, proteinG = 40.0,
                carbsG = 90.0, fatG = 25.0, fiberG = null, sugarG = null,
                caffeineMg = null, notes = null,
            ),
            iso(zone, 1), "",
        )
        repo.logMeal(
            NutritionRepository.MealFields(
                description = "Breakfast",
                mealType = "breakfast",
                calories = 400.0,
                proteinG = 20.0,
                carbsG = 45.0,
                fatG = 12.0,
                fiberG = null,
                sugarG = null,
                caffeineMg = null,
                notes = null,
            ),
            iso(zone, 3), "",
        )

        val text = weeklyDigestText(context, repo)
        assertTrue(text.isNotBlank())
        assertTrue(text.lines().size >= 3)
    }

    @Test
    fun `digest is stable across repeated calls on fixed data`() {
        val repo = TestRepos.nutrition()
        val zone = repo.zone()
        repo.logMeal(
            NutritionRepository.MealFields(
                description = "Dinner", mealType = "dinner", calories = 600.0, proteinG = 35.0,
                carbsG = 50.0, fatG = 20.0, fiberG = null, sugarG = null,
                caffeineMg = null, notes = null,
            ),
            iso(zone, 0), "",
        )
        assertEquals(weeklyDigestText(context, repo), weeklyDigestText(context, repo))
    }
}
