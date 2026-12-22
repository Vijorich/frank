package app.frank.nutrition

import app.frank.widgetpayload.NutritionHeroPayload

/**
 * The single producer of the nutrition-hero card payload.
 *
 * The hero card describes one day (energy and macros against the goals, plus the
 * fiber/sugar/caffeine/sodium/water rows), and three call sites show it:
 * get_goal_progress's 'hero' view, get_day's day-progress card and the water
 * writes' confirmation card. One builder keeps those three from drifting apart.
 */
internal object HeroCard {

    /** Payload for a day whose meals and water the caller has already loaded.
     *  [water] false strips the water row while water tracking is off — callers
     *  pass an empty [waterEntries] then, so the count and the total agree. */
    fun payload(
        date: String,
        meals: List<Meal>,
        waterEntries: List<WaterEntry>,
        totals: DayTotals,
        goals: NutritionGoals?,
        water: Boolean = true,
    ): NutritionHeroPayload = NutritionHeroPayload(
        date = date,
        mealCount = meals.size,
        waterEntries = if (water) waterEntries.size else 0,
        goals = goalsPayload(goals, water),
        totals = totalsPayload(totals, nutrientPresence(meals), water),
    )

    /** Payload for [date], loaded straight from the store: a write holds no day
     *  snapshot, and the card must describe the day as it now stands. */
    fun payloadFor(repo: NutritionRepository, date: String): NutritionHeroPayload {
        val meals = repo.mealsOn(date)
        val waterOn = repo.settings.value.waterTrackingEnabled
        val waterEntries = if (waterOn) repo.waterOn(date) else emptyList()
        return payload(
            date = date,
            meals = meals,
            waterEntries = waterEntries,
            totals = sumMeals(meals).copy(waterMl = waterEntries.sumOf { it.amountMl }),
            goals = repo.goals.value.takeUnless { it.isEmpty },
            water = waterOn,
        )
    }
}
