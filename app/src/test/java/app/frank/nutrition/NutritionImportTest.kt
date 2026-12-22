package app.frank.nutrition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NutritionImportTest {

    @Test
    fun `strips a UTF-8 BOM from the first header`() {
        val csv = "\uFEFFDate,Meal,Calories\n2026-01-15,snack,120"
        val out = parseMealCsv(csv)
        assertEquals(1, out.rows.size)
        assertEquals("2026-01-15", out.rows[0].loggedAtIso)
        assertEquals("snack", out.rows[0].mealType)
        assertEquals(120.0, out.rows[0].calories!!, 0.0)
    }

    @Test
    fun `skips totals rows`() {
        val csv = "Date,Meal,Calories\n2026-01-15,Breakfast,300\n2026-01-15,Lunch,700\nTotals,,1000"
        val out = parseMealCsv(csv)
        assertEquals(2, out.rows.size)
        assertEquals(ImportWarning.SkippedTotals(1), out.warnings.single { it is ImportWarning.SkippedTotals })
    }

    @Test
    fun `maps the Fat (g) alias to fatG`() {
        val csv =
            "Date,Meal,Calories,Fat (g),Carbohydrates (g),Protein (g)\n2026-01-15,Lunch,700,20,80,35"
        val out = parseMealCsv(csv)
        assertEquals(20.0, out.rows[0].fatG!!, 0.0)
        assertEquals(80.0, out.rows[0].carbsG!!, 0.0)
        assertEquals(35.0, out.rows[0].proteinG!!, 0.0)
    }

    @Test
    fun `reports unknown columns`() {
        val csv = "Date,Meal,Calories,Icon,Category\n2026-01-15,snack,120,fruit,Snacks"
        val out = parseMealCsv(csv)
        assertEquals(
            ImportWarning.UnrecognizedColumns(listOf("Icon", "Category")),
            out.warnings.single { it is ImportWarning.UnrecognizedColumns },
        )
    }

    @Test
    fun `imports comma decimal numbers from a semicolon file`() {
        val csv = "Datum;Mahlzeit;Kalorien;Fett\n2026-01-15;Mittag;700;62,5"
        val out = parseMealCsv(csv)
        assertEquals(62.5, out.rows[0].fatG!!, 0.0)
        assertEquals(700.0, out.rows[0].calories!!, 0.0)
    }

    @Test
    fun `combines a date column with a separate AM PM time column`() {
        val csv = "Day,Time,Meal,Calories\n2026-01-15,9:15 AM,Breakfast,300"
        val out = parseMealCsv(csv)
        assertEquals("2026-01-15T09:15", out.rows[0].loggedAtIso)
    }

    @Test
    fun `detects source apps from the header`() {
        assertEquals(
            "cronometer",
            parseMealCsv("Day,Time,Food Name,Amount,Energy (kcal)\n").detectedApp
        )
        assertEquals("myfitnesspal", parseMealCsv("Date,Meal,Calories\n").detectedApp)
        assertEquals("loseit", parseMealCsv("Date,Name,Deleted,Calories\n").detectedApp)
        assertEquals(
            "macrofactor",
            parseMealCsv("Date,Food Name,Serving Size,Calories\n").detectedApp
        )
        assertNull(parseMealCsv("Date,Name,Calories\n").detectedApp)
    }

    @Test
    fun `skips rows with no description and no calories`() {
        val csv = "Date,Food,Calories\n2026-01-15,Apple,95\n2026-01-15,,\n2026-01-15,Banana,105"
        val out = parseMealCsv(csv)
        assertEquals(2, out.rows.size)
        assertEquals("Apple", out.rows[0].description)
        assertEquals("Banana", out.rows[1].description)
    }
}
