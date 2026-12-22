package app.frank.nutrition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The one field -> ceiling table behind every nutrient write path. These tests pin the
 * mapping itself (a changed maximum fails here, not only inside a tool test) and the
 * inclusive 0..max window [NutrientBounds.require] enforces.
 */
class NutrientBoundsTest {

    /** The mapping the write paths rely on, restated with literal ceilings so a change
     *  to a `NutritionLimits` constant fails here too - not only a change to which
     *  field maps to which constant. */
    private val expected = mapOf(
        "calories" to 10_000.0,
        "protein_g" to 10_000.0,
        "carbs_g" to 10_000.0,
        "fat_g" to 10_000.0,
        "fiber_g" to 10_000.0,
        "sugar_g" to 10_000.0,
        "caffeine_mg" to 100_000.0,
        "sodium_mg" to 100_000.0,
        "saturated_fat_g" to 10_000.0,
        "added_sugar_g" to 10_000.0,
        "quantity" to 100_000.0,
        "grams" to 100_000.0,
        "daily_calories" to 10_000.0,
        "daily_protein_g" to 9_999.99,
        "daily_carbs_g" to 9_999.99,
        "daily_fat_g" to 9_999.99,
        "daily_fiber_g" to 9_999.99,
        "daily_sugar_g" to 9_999.99,
        "daily_caffeine_mg" to 99_999.99,
        "daily_sodium_mg" to 99_999.99,
        "daily_water_ml" to 100_000.0,
    )

    @Test
    fun `the shared ceilings still carry the numbers the table promises`() {
        assertEquals(10_000.0, NutritionLimits.MAX_CALORIES, 0.0)
        assertEquals(10_000.0, NutritionLimits.MAX_MACRO_G, 0.0)
        assertEquals(100_000.0, NutritionLimits.MAX_CAFFEINE_MG, 0.0)
        assertEquals(100_000.0, NutritionLimits.MAX_SODIUM_MG, 0.0)
        assertEquals(100_000.0, NutritionLimits.MAX_GRAMS_G, 0.0)
        assertEquals(9_999.99, NutritionLimits.MAX_GOAL_G, 0.0)
        assertEquals(99_999.99, NutritionLimits.MAX_GOAL_MG, 0.0)
    }

    @Test
    fun `the table carries exactly the fields the write paths bound`() {
        assertEquals(expected.keys, NutrientBounds.maxima.keys)
        expected.forEach { (field, max) ->
            assertEquals(field, max, NutrientBounds.maxOf(field)!!, 0.0)
        }
    }

    @Test
    fun `every field accepts its maximum and rejects maximum plus one`() {
        expected.forEach { (field, max) ->
            assertEquals(field, max, NutrientBounds.require(field, max)!!, 0.0)
            val failure = assertThrows(IllegalArgumentException::class.java) {
                NutrientBounds.require(field, max + 1.0)
            }
            assertTrue(failure.message!!.contains(field))
            assertEquals(
                "$field out of range (0..${nf(max)}): ${nf(max + 1.0)}",
                failure.message,
            )
        }
    }

    @Test
    fun `zero is accepted and a negative value is rejected`() {
        expected.keys.forEach { field ->
            assertEquals(field, 0.0, NutrientBounds.require(field, 0.0)!!, 0.0)
            val failure = assertThrows(IllegalArgumentException::class.java) {
                NutrientBounds.require(field, -0.1)
            }
            assertTrue(failure.message!!.contains(field))
        }
    }

    @Test
    fun `NaN and both infinities are rejected`() {
        // `value in 0.0..max` compares false for all three, which is why the check is a
        // range membership rather than an upper-bound comparison.
        val rejected = listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)
        expected.keys.forEach { field ->
            rejected.forEach { value ->
                val failure = assertThrows(IllegalArgumentException::class.java) {
                    NutrientBounds.require(field, value)
                }
                assertTrue(failure.message!!.contains(field))
            }
        }
    }

    @Test
    fun `null passes through`() {
        expected.keys.forEach { field -> assertNull(NutrientBounds.require(field, null)) }
    }

    @Test
    fun `an unknown field name is unbounded and passes through unchecked`() {
        // Deliberate choice: the table only guards fields some write path bounds, so a name
        // it does not know must not become a 0..0 window. It reads as unbounded and the
        // value (even a negative or non-finite one) is returned as given.
        assertNull(NutrientBounds.maxOf("not_a_nutrient"))
        assertEquals(1.0e9, NutrientBounds.require("not_a_nutrient", 1.0e9)!!, 0.0)
        assertEquals(-5.0, NutrientBounds.require("not_a_nutrient", -5.0)!!, 0.0)
        assertNull(NutrientBounds.require("not_a_nutrient", null))
    }
}
