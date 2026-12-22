package app.frank.nutrition

import java.time.ZoneId
import kotlin.math.round

internal data class MealVariation(
    /** Normalized lowercase key used for grouping and matching. */
    val description: String,
    /** The latest entry's description as typed, for display: grouping lowercases,
     *  and a lowercase headline in the recall list would read as sloppiness. */
    val display: String,
    val count: Int,
    val lastLogged: String,
    val lastDate: String,
    val calories: Int?,
    val proteinG: Double?,
    val carbsG: Double?,
    val fatG: Double?,
    /** The secondary nutrients travel with the variation: a recall must re-log the
     *  same meal, so dropping them here reported a 100 g day as 100 in total. */
    val fiberG: Double?,
    val sugarG: Double?,
    val caffeineMg: Double?,
    val sodiumMg: Double?,
    val mealType: String,
)

/** Fixed size of the meal dialog's starter recall shelf. */
internal const val MEAL_RECALL_SHELF_SIZE = 5

internal fun normalizeMealDescription(s: String): String =
    s.lowercase().trim().replace(Regex("\\s+"), " ").trimEnd('.', ',', '!')

/**
 * Orders variations for the meal dialog's starter shelf: variations whose latest
 * meal type matches [mealType] lead, keeping the existing count/recency order as
 * the tie-breaker, and the remaining variations fill the shelf in that same order
 * when fewer than [MEAL_RECALL_SHELF_SIZE] match. Stable within each group, and
 * the result is always capped at the shelf size. Pure: the ranking depends on the
 * variation list and the meal type only, never on what is being typed.
 */
internal fun rankMealVariations(
    variations: List<MealVariation>,
    mealType: String?,
): List<MealVariation> {
    val expected = mealType?.trim()?.lowercase().orEmpty()
    if (expected.isEmpty()) return variations.take(MEAL_RECALL_SHELF_SIZE)
    val (matching, rest) = variations.partition {
        it.mealType.trim().lowercase() == expected
    }
    return (matching + rest).take(MEAL_RECALL_SHELF_SIZE)
}

internal fun groupMealVariations(meals: List<Meal>, zone: ZoneId): List<MealVariation> =
    meals.groupBy { normalizeMealDescription(it.description) }.map { (desc, ms) ->
        val sorted = ms.sortedByLoggedAtDescending { it.loggedAtIso }
        val last = sorted.first()
        MealVariation(
            description = desc,
            display = last.description,
            count = ms.size,
            lastLogged = last.loggedAtIso,
            lastDate = last.diaryDayKey(zone) ?: "",
            calories = WeightStats.medianValue(sorted.mapNotNull { it.calories })
                ?.let { round(it).toInt() },
            proteinG = WeightStats.medianValue(sorted.mapNotNull { it.proteinG }),
            carbsG = WeightStats.medianValue(sorted.mapNotNull { it.carbsG }),
            fatG = WeightStats.medianValue(sorted.mapNotNull { it.fatG }),
            fiberG = WeightStats.medianValue(sorted.mapNotNull { it.fiberG }),
            sugarG = WeightStats.medianValue(sorted.mapNotNull { it.sugarG }),
            caffeineMg = WeightStats.medianValue(sorted.mapNotNull { it.caffeineMg }),
            sodiumMg = WeightStats.medianValue(sorted.mapNotNull { it.sodiumMg }),
            mealType = last.mealType,
        )
    }.sortedWith(compareByDescending<MealVariation> { it.count }.thenByDescending { it.lastLogged })
