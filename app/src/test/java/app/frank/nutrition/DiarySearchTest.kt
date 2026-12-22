package app.frank.nutrition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class DiarySearchTest {

    private val zone = ZoneOffset.UTC
    private val today = LocalDate.of(2026, 9, 10)
    private val now = today.atTime(12, 0).toInstant(ZoneOffset.UTC)

    private fun iso(date: LocalDate, hour: Int = 12): String =
        date.atTime(hour, 0).toInstant(ZoneOffset.UTC).toString()

    private fun meal(
        description: String,
        mealType: String = "lunch",
        date: LocalDate = today,
        notes: String? = null,
        id: String = description,
    ) = Meal(
        id = id,
        description = description,
        mealType = mealType,
        calories = 250.0,
        loggedAtIso = iso(date),
        notes = notes,
    )

    private fun search(
        meals: List<Meal>,
        filter: DiarySearchFilter,
        mealItems: List<MealItem> = emptyList(),
    ): List<Meal> = filterDiaryHits(meals, zone, filter, now, mealItems = mealItems)
        .map { it.meal }

    @Test
    fun `words are combined with AND and match partial words`() {
        val meals = listOf(
            meal("Oatmeal with berries"),
            meal("Oatmeal cookies"),
            meal("Berry smoothie"),
        )
        val result = search(meals, DiarySearchFilter(query = "oat ber"))
        assertEquals(listOf("Oatmeal with berries"), result.map { it.description })
    }

    @Test
    fun `search is case-insensitive including cyrillic`() {
        val meals = listOf(meal("Овсянка на молоке"), meal("Блины"))
        assertEquals(1, search(meals, DiarySearchFilter(query = "ОВСЯНКА")).size)
        assertEquals(1, search(meals, DiarySearchFilter(query = "овсянка")).size)
    }

    @Test
    fun `notes are searched together with description`() {
        val meals = listOf(meal("Salad", notes = "dressed with olive oil"))
        assertEquals(1, search(meals, DiarySearchFilter(query = "olive")).size)
        assertEquals(0, search(meals, DiarySearchFilter(query = "butter")).size)
    }

    @Test
    fun `meal type filter is exact`() {
        val meals = listOf(meal("Eggs", mealType = "breakfast"), meal("Soup", mealType = "lunch"))
        val result = search(meals, DiarySearchFilter(mealType = "breakfast"))
        assertEquals(listOf("Eggs"), result.map { it.description })
    }

    @Test
    fun `days window includes the boundary day and excludes older`() {
        val meals = listOf(
            meal("Fresh", date = today.minusDays(7)),
            meal("Stale", date = today.minusDays(8)),
            meal("Today", date = today),
        )
        val result = search(meals, DiarySearchFilter(days = 7))
        assertEquals(listOf("Today", "Fresh"), result.map { it.description })
    }

    @Test
    fun `results are sorted by logged time descending`() {
        val older = meal("Older", date = today, id = "older").let {
            it.copy(loggedAtIso = iso(today, 8))
        }
        val newer = meal("Newer", date = today, id = "newer").let {
            it.copy(loggedAtIso = iso(today, 20))
        }
        val result = search(listOf(older, newer), DiarySearchFilter())
        assertEquals(listOf("Newer", "Older"), result.map { it.description })
    }

    @Test
    fun `results are capped and the total count is available`() {
        val meals = (1..350).map {
            meal(
                "Meal $it",
                date = today.minusDays((it % 30).toLong()),
                id = it.toString()
            )
        }
        val filter = DiarySearchFilter(query = "meal")
        val capped = filterDiaryHits(meals, zone, filter, now)
        assertEquals(DIARY_SEARCH_MAX_RESULTS, capped.size)
        assertEquals(350, countDiaryHits(meals, zone, filter, now))
    }

    @Test
    fun `default filter returns everything`() {
        val meals = listOf(
            meal("Breakfast eggs", mealType = "breakfast", date = today.minusDays(400)),
            meal("Late snack", mealType = "snack", notes = "before bed"),
        )
        val result = search(meals, DiarySearchFilter())
        assertEquals(meals.size, result.size)
        assertTrue(result.all { it in meals })
    }

    @Test
    fun `item names match the query and hits carry their local day`() {
        val oats = meal("Oats")
        val hits = filterDiaryHits(
            listOf(oats),
            zone,
            DiarySearchFilter(query = "blueberries"),
            now,
            mealItems = listOf(MealItem(id = "i1", mealId = oats.id, name = "Wild blueberries")),
        )
        assertEquals(1, hits.size)
        assertEquals(today.toString(), hits.single().dayKey)
    }

    @Test
    fun `meals with unparseable time are excluded`() {
        val broken = meal("Broken", date = today).copy(loggedAtIso = "not-a-date")
        val result = search(listOf(broken, meal("Fine")), DiarySearchFilter())
        assertEquals(listOf("Fine"), result.map { it.description })
    }
}
