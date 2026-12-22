package app.frank.nutrition

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "ru")
class DiaryPdfExporterRuTest {

    @Test
    fun `body measurement labels and units follow the Russian locale`() {
        val repo = TestRepos.nutrition()
            .apply { updateSettings { it.copy(waterTrackingEnabled = true) } }
        val day = LocalDate.of(2026, 8, 20)
        repo.logMeal(
            NutritionRepository.MealFields(
                description = "Суп",
                mealType = "lunch",
                calories = 320.0,
                proteinG = 18.0,
                carbsG = 24.0,
                fatG = 12.0,
                fiberG = null,
                sugarG = null,
                caffeineMg = null,
                notes = "Домашний",
                items = listOf(MealItemInput("Бульон", grams = 250.0, calories = 80.0)),
            ),
            day.atTime(13, 0).atZone(repo.zone()).toInstant().toString(),
            idempotencyKey = "",
        )
        repo.logWater(400, day.atTime(14, 0).atZone(repo.zone()).toInstant().toString())
        repo.logWeight(74_500.0, day.atTime(8, 30).atZone(repo.zone()).toInstant().toString())
        repo.logMeasurement(
            MetricKind.WAIST,
            900.0,
            day.atTime(8, 0).atZone(repo.zone()).toInstant().toString(),
        )

        val exporter = DiaryPdfExporter(
            ApplicationProvider.getApplicationContext(),
            repo,
            Locale.forLanguageTag("ru"),
        )
        val text = exporter.buildText(day, day)

        assertTrue(text, text.contains("Дневник питания Frank"))
        assertTrue(text, text.contains("Обед"))
        assertTrue(text, text.contains("Бульон (250 г) · 80 ккал"))
        assertTrue(text, text.contains("Заметки: Домашний"))
        assertTrue(text, text.contains("Вода: 400 мл"))
        assertTrue(text, text.contains("Вес:"))
        assertTrue(text, text.contains("Измерения тела:"))
        assertTrue(text, text.contains("Талия: 90 см"))
    }
}
