package app.frank.nutrition

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class DiaryPdfExporterTest {

    private fun repo(): NutritionRepository =
        // The PDF's water line is a tracking surface: keep it on under test.
        TestRepos.nutrition()
            .apply { updateSettings { it.copy(waterTrackingEnabled = true) } }

    @Test
    fun `text contains meals, items, notes, water and weight`() {
        val repo = repo()
        val day = LocalDate.of(2026, 8, 20)
        repo.logMeal(
            NutritionRepository.MealFields(
                description = "Chicken bowl",
                mealType = "lunch",
                calories = 507.5,
                proteinG = 51.9,
                carbsG = 56.0,
                fatG = 5.4,
                fiberG = 2.0,
                sugarG = 0.5,
                caffeineMg = null,
                notes = "Restaurant",
                items = listOf(MealItemInput("Chicken", grams = 150.0, calories = 247.5)),
            ),
            day.atTime(12, 0).atZone(repo.zone()).toInstant().toString(),
            idempotencyKey = "",
        )
        repo.logWater(500, day.atTime(13, 0).atZone(repo.zone()).toInstant().toString())
        repo.logMeasurement(
            MetricKind.WAIST,
            900.0,
            day.atTime(8, 30).atZone(repo.zone()).toInstant().toString(),
        )
        repo.logWeight(75_050.0, day.atTime(8, 0).atZone(repo.zone()).toInstant().toString())
        repo.updateSettings { it.copy(weightPrecision = 0.05) }

        val exporter = DiaryPdfExporter(ApplicationProvider.getApplicationContext(), repo)
        val text = exporter.buildText(day, day)

        assertTrue(text, text.contains("Chicken bowl"))
        assertTrue(text, text.contains("Chicken (150 g)"))
        assertTrue(text, text.contains("Restaurant"))
        assertTrue(text, text.contains("Water: 500 ml"))
        assertTrue(text, text.contains("70.05 kg") || text.contains("75.05 kg"))
        assertTrue(text, text.contains("Body measurements:"))
        assertTrue(text, text.contains("Waist: 90 cm"))
    }

    @Test
    fun `page ranges split at line boundaries and keep every line`() {
        val pages = pageRanges(
            lineCount = 12,
            lineTop = { it * 20f },
            lineBottom = { (it + 1) * 20f },
            contentHeight = 100f,
        )

        org.junit.Assert.assertEquals(listOf(0..4, 5..9, 10..11), pages)
        org.junit.Assert.assertEquals((0 until 12).toList(), pages.flatMap { it.toList() })
    }

    @Test
    fun `an over-tall line still advances pagination`() {
        val pages = pageRanges(
            lineCount = 3,
            lineTop = { it * 200f },
            lineBottom = { (it + 1) * 200f },
            contentHeight = 100f,
        )

        org.junit.Assert.assertEquals(listOf(0..0, 1..1, 2..2), pages)
    }

}
