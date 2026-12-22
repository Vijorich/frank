package app.frank.nutritionui

import app.frank.nutrition.FoodResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PortionFactsTest {

    @Test
    fun `portion presets list 100 g then serving, package and half package`() {
        assertEquals(
            listOf(100.0, 250.0, 500.0),
            portionPresets(servingGrams = 250.0, packageGrams = 500.0),
        )
    }

    @Test
    fun `portion presets collapse equal grams`() {
        assertEquals(listOf(100.0), portionPresets(servingGrams = 100.0, packageGrams = null))
        // A 100 g package still offers its half, but the 100 g chip is one option.
        assertEquals(
            listOf(100.0, 50.0),
            portionPresets(servingGrams = null, packageGrams = 100.0),
        )
    }

    @Test
    fun `portion presets ignore missing and non-positive geometry`() {
        assertEquals(listOf(100.0), portionPresets(servingGrams = null, packageGrams = null))
        assertEquals(
            listOf(100.0, 40.0),
            portionPresets(servingGrams = 40.0, packageGrams = 0.0),
        )
        assertEquals(
            listOf(100.0),
            portionPresets(servingGrams = -5.0, packageGrams = -10.0),
        )
    }

    @Test
    fun `portion presets never offer a portion the field rejects`() {
        // A bulk package and a sub-gram serving are both outside the 1-10000 g window.
        assertEquals(
            listOf(100.0),
            portionPresets(servingGrams = 0.5, packageGrams = 20_000.0),
        )
        // In-window geometry stays; the half package below 1 g is dropped.
        assertEquals(
            listOf(100.0, 3.0, 1.5),
            portionPresets(servingGrams = null, packageGrams = 3.0),
        )
        assertEquals(
            listOf(100.0, 1.5),
            portionPresets(servingGrams = null, packageGrams = 1.5),
        )
    }

    @Test
    fun `portion facts map the product record and flag completeness`() {
        val food = FoodResult(
            name = "Oat flakes",
            brand = "Myllyn Paras",
            serving = "40 g",
            calories = 370.0,
            proteinG = 13.0,
            carbsG = 60.0,
            fatG = 7.0,
            fiberG = 10.0,
            sugarG = 1.0,
            sodiumMg = 5.0,
            basisGrams = 100.0,
            barcode = "6411200012345",
            caffeineMg = 12.0,
            saturatedFatG = 1.5,
            addedSugarG = 0.8,
            modifiers = mapOf("sodiumMg" to "~"),
            imageFrontSmallUrl = "https://images.openfoodfacts.org/small.jpg",
            servingGrams = 40.0,
            packageGrams = 500.0,
        )

        val facts = PortionFacts.from(food)

        assertEquals("Oat flakes", facts.name)
        assertEquals("Myllyn Paras", facts.brand)
        assertEquals(370.0, facts.kcal!!, 0.0)
        assertEquals(13.0, facts.proteinG!!, 0.0)
        assertEquals(60.0, facts.carbsG!!, 0.0)
        assertEquals(7.0, facts.fatG!!, 0.0)
        assertEquals(10.0, facts.fiberG!!, 0.0)
        assertEquals(1.0, facts.sugarG!!, 0.0)
        assertEquals(5.0, facts.sodiumMg!!, 0.0)
        assertEquals(12.0, facts.caffeineMg!!, 0.0)
        assertEquals(1.5, facts.saturatedFatG!!, 0.0)
        assertEquals(0.8, facts.addedSugarG!!, 0.0)
        assertEquals("~", facts.modifiers["sodiumMg"])
        assertEquals("https://images.openfoodfacts.org/small.jpg", facts.imageUrl)
        assertEquals(100.0, facts.basisGrams, 0.0)
        assertEquals(40.0, facts.servingGrams!!, 0.0)
        assertEquals(500.0, facts.packageGrams!!, 0.0)
        assertTrue(facts.isComplete)
    }

    @Test
    fun `a record missing a macro is not complete`() {
        val facts = PortionFacts(
            name = "Cola",
            kcal = 20.4,
            proteinG = 0.0,
            carbsG = 5.1,
            fatG = null,
        )
        assertFalse(facts.isComplete)
    }
}
