package app.frank.nutrition

import java.time.Instant
import java.time.ZoneId

data class DiarySearchFilter(
    val query: String? = null,
    val mealType: String? = null,
    val days: Int? = null,
)

const val DIARY_SEARCH_MAX_RESULTS = 300

/** A diary-search result: a meal and the local day it belongs to (the screen
 *  groups rows by [dayKey]). */
data class MealHit(val meal: Meal, val dayKey: String)

fun filterDiaryHits(
    meals: List<Meal>,
    zone: ZoneId,
    filter: DiarySearchFilter,
    now: Instant,
    limit: Int = DIARY_SEARCH_MAX_RESULTS,
    mealItems: List<MealItem> = emptyList(),
): List<MealHit> = matchesMeals(meals, zone, filter, now, mealItems).take(limit)

fun countDiaryHits(
    meals: List<Meal>,
    zone: ZoneId,
    filter: DiarySearchFilter,
    now: Instant,
    mealItems: List<MealItem> = emptyList(),
): Int = matchesMeals(meals, zone, filter, now, mealItems).size

private fun matchesMeals(
    meals: List<Meal>,
    zone: ZoneId,
    filter: DiarySearchFilter,
    now: Instant,
    mealItems: List<MealItem>,
): List<MealHit> {
    val words = filter.query
        ?.lowercase()
        ?.split(Regex("\\s+"))
        ?.filter { it.isNotEmpty() }
        .orEmpty()
    val itemsByMeal = if (words.isEmpty() || mealItems.isEmpty()) {
        emptyMap()
    } else {
        mealItems.groupBy({ it.mealId }, { it.name })
    }
    val firstDay = filter.days
        ?.let { now.atZone(zone).toLocalDate().minusDays(it.toLong()).toString() }
    return meals.mapNotNull { meal ->
        val day = meal.diaryDayKey(zone) ?: return@mapNotNull null
        if (firstDay != null && day < firstDay) return@mapNotNull null
        if (filter.mealType != null && meal.mealType != filter.mealType) return@mapNotNull null
        if (words.isNotEmpty()) {
            val itemText = itemsByMeal[meal.id]?.joinToString(" ").orEmpty()
            val hay = (meal.description + " " + (meal.notes ?: "") + " " + itemText).lowercase()
            if (!words.all { hay.contains(it) }) return@mapNotNull null
        }
        MealHit(meal, day)
    }.sortedByLoggedAtDescending { it.meal.loggedAtIso }
}
