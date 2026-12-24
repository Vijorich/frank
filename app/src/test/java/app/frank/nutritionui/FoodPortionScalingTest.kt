package app.frank.nutritionui

import app.frank.nutrition.FoodResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FoodPortionScalingTest {

    private val oats = FoodResult(
        name = "Oats",
        brand = "Farm",
        serving = null,
        calories = 380.0,
        proteinG = 13.0,
        carbsG = 67.0,
        fatG = 7.0,
        fiberG = 10.0,
        sugarG = 1.0,
        sodiumMg = 6.0,
        caffeineMg = 20.0,
        saturatedFatG = 2.0,
        addedSugarG = 4.0,
        barcode = "12345678",
    )

    @Test
    fun `a 150 g portion scales every per-100 g value`() {
        val item = scaledFoodItem(oats, 150.0)

        assertEquals("Oats · Farm", item.name)
        assertEquals(150.0, item.grams!!, 0.0)
        assertEquals(570.0, item.calories!!, 0.0)
        assertEquals(19.5, item.proteinG!!, 0.0)
        assertEquals(100.5, item.carbsG!!, 0.0)
        assertEquals(10.5, item.fatG!!, 0.0)
        assertEquals(15.0, item.fiberG!!, 0.0)
        assertEquals(1.5, item.sugarG!!, 0.0)
        assertEquals(9.0, item.sodiumMg!!, 0.0)
        assertEquals(30.0, item.caffeineMg!!, 0.0)
        assertEquals(3.0, item.saturatedFatG!!, 0.0)
        assertEquals(6.0, item.addedSugarG!!, 0.0)
        // A scanned product keeps the barcode provenance.
        assertEquals("barcode", item.source)
        assertEquals("12345678", item.sourceId)
    }

    @Test
    fun `a search hit keeps its own provenance through the shared scaling path`() {
        // The sheet and the barcode scanner share scaledFoodItem, so the tag rides on
        // the FoodResult: a Search-a-licious hit must not be stored as a barcode row.
        val item = scaledFoodItem(oats.copy(source = "search"), 100.0)

        assertEquals("search", item.source)
        assertEquals("12345678", item.sourceId)
    }

    @Test
    fun `several portions become one row each at the per-portion weight`() {
        val items = scaledFoodItems(oats, 100.0, 3)

        assertEquals(3, items.size)
        for (item in items) {
            assertEquals("Oats · Farm", item.name)
            assertEquals(100.0, item.grams!!, 0.0)
            assertEquals(380.0, item.calories!!, 0.0)
            assertEquals(13.0, item.proteinG!!, 0.0)
            assertEquals("barcode", item.source)
            assertEquals("12345678", item.sourceId)
        }
    }

    @Test
    fun `a per-serving basis scales by its own serving weight`() {
        // Open Food Facts can express the values per serving instead of per 100 g.
        val item = scaledFoodItem(oats.copy(basisGrams = 34.0), 68.0)

        assertEquals(760.0, item.calories!!, 0.0)
        assertEquals(26.0, item.proteinG!!, 0.0)
        assertEquals(68.0, item.grams!!, 0.0)
    }

    @Test
    fun `missing nutrients stay missing instead of becoming zero`() {
        val item = scaledFoodItem(oats.copy(proteinG = null, sodiumMg = null), 50.0)

        assertNull(item.proteinG)
        assertNull(item.sodiumMg)
        assertEquals(190.0, item.calories!!, 0.0)
    }
}
