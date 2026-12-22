package app.frank.nutrition

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class FrequentFoodsTest {

    private val zone: ZoneId = ZoneOffset.UTC

    private fun meal(
        id: String,
        description: String,
        loggedAtIso: String,
        mealType: String = "dinner",
        calories: Double? = null,
        proteinG: Double? = null,
        carbsG: Double? = null,
        fatG: Double? = null,
        fiberG: Double? = null,
        sugarG: Double? = null,
        caffeineMg: Double? = null,
        sodiumMg: Double? = null,
    ) = Meal(
        id = id,
        description = description,
        mealType = mealType,
        calories = calories,
        proteinG = proteinG,
        carbsG = carbsG,
        fatG = fatG,
        fiberG = fiberG,
        sugarG = sugarG,
        caffeineMg = caffeineMg,
        sodiumMg = sodiumMg,
        loggedAtIso = loggedAtIso,
    )

    private fun daysAgo(days: Long): String =
        Instant.now().minusSeconds(days * 86_400L).toString()

    @Test
    fun `descriptions normalize into one group`() {
        val variations = groupMealVariations(
            listOf(
                meal("a", "Chicken Salad.", daysAgo(1)),
                meal("b", "chicken salad", daysAgo(2)),
                meal("c", "CHICKEN   SALAD", daysAgo(3)),
            ),
            zone,
        )
        assertEquals(1, variations.size)
        assertEquals("chicken salad", variations.first().description)
        assertEquals(3, variations.first().count)
    }

    @Test
    fun `display keeps the latest entry casing while the key stays normalized`() {
        val variations = groupMealVariations(
            listOf(
                meal("a", "CHICKEN SALAD", daysAgo(2)),
                meal("b", "Chicken Salad.", daysAgo(1)),
            ),
            zone,
        )
        assertEquals(1, variations.size)
        assertEquals("chicken salad", variations.single().description)
        assertEquals("Chicken Salad.", variations.single().display)
    }

    @Test
    fun `median macros average even counts`() {
        val variations = groupMealVariations(
            listOf(
                meal("a", "rice", daysAgo(1), calories = 400.0),
                meal("b", "rice", daysAgo(2), calories = 500.0),
                meal("c", "rice", daysAgo(3), calories = 600.0),
                meal("d", "rice", daysAgo(4), calories = 400.0),
            ),
            zone,
        )
        assertEquals(450, variations.first().calories)
    }

    @Test
    fun `meal type comes from the latest entry`() {
        val variations = groupMealVariations(
            listOf(
                meal("a", "eggs", daysAgo(2), mealType = "dinner"),
                meal("b", "eggs", daysAgo(1), mealType = "breakfast"),
            ),
            zone,
        )
        assertEquals("breakfast", variations.first().mealType)
    }

    @Test
    fun `secondary nutrients stay on the variation`() {
        val variations = groupMealVariations(
            listOf(
                meal("a", "soup", daysAgo(1), fiberG = 4.0, sugarG = 5.0, caffeineMg = 10.0, sodiumMg = 300.0),
                meal("b", "soup", daysAgo(2), fiberG = 6.0, sugarG = null, caffeineMg = 30.0, sodiumMg = 500.0),
                meal("c", "soup", daysAgo(3), fiberG = 8.0, sugarG = 7.0, caffeineMg = null, sodiumMg = 400.0),
            ),
            zone,
        )
        val variation = variations.single()
        assertEquals(6.0, variation.fiberG)
        // Only the entries that recorded a value take part in the median.
        assertEquals(6.0, variation.sugarG)
        assertEquals(20.0, variation.caffeineMg)
        assertEquals(400.0, variation.sodiumMg)
    }

    @Test
    fun `groups sort by count then recency`() {
        val variations = groupMealVariations(
            listOf(
                meal("a", "common", daysAgo(9), calories = 100.0),
                meal("b", "common", daysAgo(8)),
                meal("c", "common", daysAgo(7)),
                meal("d", "frequent", daysAgo(6)),
                meal("e", "frequent", daysAgo(5)),
                meal("f", "frequent", daysAgo(4)),
                meal("g", "frequent", daysAgo(3)),
            ),
            zone,
        )
        assertEquals("frequent", variations[0].description)
        assertEquals("common", variations[1].description)
    }

    @Test
    fun `ties in count break by most recent log`() {
        val variations = groupMealVariations(
            listOf(
                meal("a", "old tie", daysAgo(9)),
                meal("b", "new tie", daysAgo(1)),
            ),
            zone,
        )
        assertEquals("new tie", variations.first().description)
    }

    private fun variation(
        description: String,
        mealType: String = "dinner",
        count: Int = 1,
        lastLogged: String = daysAgo(1),
    ) = MealVariation(
        description = description,
        display = description,
        count = count,
        lastLogged = lastLogged,
        lastDate = "",
        calories = null,
        proteinG = null,
        carbsG = null,
        fatG = null,
        fiberG = null,
        sugarG = null,
        caffeineMg = null,
        sodiumMg = null,
        mealType = mealType,
    )

    @Test
    fun `ranking puts the requested meal type first and keeps count order as tie-breaker`() {
        val variations = listOf(
            variation("pasta", mealType = "dinner", count = 5, lastLogged = daysAgo(1)),
            variation("salad", mealType = "lunch", count = 4, lastLogged = daysAgo(2)),
            variation("oatmeal", mealType = "breakfast", count = 3, lastLogged = daysAgo(3)),
            variation("paella", mealType = "dinner", count = 2, lastLogged = daysAgo(4)),
        )
        assertEquals(
            listOf("oatmeal", "pasta", "salad", "paella"),
            rankMealVariations(variations, "breakfast").map { it.description },
        )
        assertEquals(
            listOf("pasta", "paella", "salad", "oatmeal"),
            rankMealVariations(variations, "dinner").map { it.description },
        )
        assertEquals(
            listOf("pasta", "salad", "oatmeal", "paella"),
            rankMealVariations(variations, "snack").map { it.description },
        )
    }

    @Test
    fun `ranking preserves the existing order for tied entries and for the fill tail`() {
        val variations = listOf(
            variation("first", mealType = "dinner", count = 3, lastLogged = daysAgo(1)),
            variation("second", mealType = "breakfast", count = 3, lastLogged = daysAgo(1)),
            variation("third", mealType = "dinner", count = 3, lastLogged = daysAgo(1)),
            variation("fourth", mealType = "breakfast", count = 3, lastLogged = daysAgo(1)),
        )
        assertEquals(
            listOf("second", "fourth", "first", "third"),
            rankMealVariations(variations, "breakfast").map { it.description },
        )
        assertEquals(
            listOf("first", "third", "second", "fourth"),
            rankMealVariations(variations, "dinner").map { it.description },
        )
    }

    @Test
    fun `fewer than five matches fill the shelf with the remaining variations in order`() {
        val variations = listOf(
            variation("d1", mealType = "dinner", count = 7),
            variation("d2", mealType = "dinner", count = 6),
            variation("b1", mealType = "breakfast", count = 5),
            variation("d3", mealType = "dinner", count = 4),
            variation("d4", mealType = "dinner", count = 3),
            variation("b2", mealType = "breakfast", count = 2),
            variation("d5", mealType = "dinner", count = 1),
        )
        assertEquals(
            listOf("b1", "b2", "d1", "d2", "d3"),
            rankMealVariations(variations, "breakfast").map { it.description },
        )
    }

    @Test
    fun `ranking keeps the shelf fixed at five items`() {
        val variations = (1..8).map { i ->
            variation("meal $i", mealType = if (i % 2 == 0) "lunch" else "dinner", count = 10 - i)
        }
        val ranked = rankMealVariations(variations, "lunch")
        assertEquals(MEAL_RECALL_SHELF_SIZE, ranked.size)
        assertEquals(5, ranked.size)
        assertEquals(listOf("meal 2", "meal 4", "meal 6", "meal 8", "meal 1"), ranked.map { it.description })

        val short = variations.take(3)
        assertEquals(3, rankMealVariations(short, "lunch").size)
        assertEquals(listOf("meal 2", "meal 1", "meal 3"), rankMealVariations(short, "lunch").map { it.description })
        assertEquals(listOf("meal 1", "meal 2", "meal 3"), rankMealVariations(short, null).map { it.description })
    }

    @Test
    fun `grouped history ranks the draft meal type ahead of a higher-count other type`() {
        val variations = groupMealVariations(
            listOf(
                meal("a1", "Pasta", daysAgo(5), mealType = "dinner"),
                meal("a2", "Pasta", daysAgo(4), mealType = "dinner"),
                meal("a3", "Pasta", daysAgo(3), mealType = "dinner"),
                meal("b1", "Oatmeal", daysAgo(2), mealType = "breakfast"),
                meal("b2", "Oatmeal", daysAgo(1), mealType = "breakfast"),
            ),
            zone,
        )
        assertEquals(listOf("Pasta", "Oatmeal"), variations.map { it.display })
        assertEquals(
            listOf("Oatmeal", "Pasta"),
            rankMealVariations(variations, "breakfast").map { it.display },
        )
        assertEquals(
            listOf("Pasta", "Oatmeal"),
            rankMealVariations(variations, "dinner").map { it.display },
        )
    }

}
