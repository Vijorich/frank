package app.frank.nutrition

import app.frank.widgetpayload.TrendsDay
import app.frank.widgetpayload.WidgetGoals
import app.frank.widgetpayload.WidgetTotals
import java.time.Instant
import java.time.ZoneId
import kotlin.math.round


data class DayTotals(
    val calories: Double = 0.0,
    val proteinG: Double = 0.0,
    val carbsG: Double = 0.0,
    val fatG: Double = 0.0,
    val fiberG: Double = 0.0,
    val sugarG: Double = 0.0,
    val caffeineMg: Double = 0.0,
    val sodiumMg: Double = 0.0,
    val waterMl: Int = 0,
)

fun sumMeals(meals: List<Meal>): DayTotals = DayTotals(
    calories = meals.sumOf { it.calories ?: 0.0 },
    proteinG = meals.sumOf { it.proteinG ?: 0.0 },
    carbsG = meals.sumOf { it.carbsG ?: 0.0 },
    fatG = meals.sumOf { it.fatG ?: 0.0 },
    fiberG = meals.sumOf { it.fiberG ?: 0.0 },
    sugarG = meals.sumOf { it.sugarG ?: 0.0 },
    caffeineMg = meals.sumOf { it.caffeineMg ?: 0.0 },
    sodiumMg = meals.sumOf { it.sodiumMg ?: 0.0 },
)

data class NutrientPresence(
    val calories: Boolean = true,
    val proteinG: Boolean = true,
    val carbsG: Boolean = true,
    val fatG: Boolean = true,
    val fiberG: Boolean,
    val sugarG: Boolean,
    val caffeineMg: Boolean,
    val sodiumMg: Boolean,
)

fun nutrientPresence(meals: List<Meal>): NutrientPresence = NutrientPresence(
    calories = dayCarries(meals, CALORIES),
    proteinG = dayCarries(meals, PROTEIN),
    carbsG = dayCarries(meals, CARBS),
    fatG = dayCarries(meals, FAT),
    fiberG = dayCarries(meals, FIBER),
    sugarG = dayCarries(meals, SUGAR),
    caffeineMg = dayCarries(meals, CAFFEINE),
    sodiumMg = dayCarries(meals, SODIUM),
)

enum class TargetBound { FLOOR, CEILING }

fun hasActiveTarget(target: Double?, direction: TargetBound = TargetBound.FLOOR): Boolean {
    return !(target == null || target.isNaN()) && if (direction == TargetBound.CEILING) target >= 0 else target > 0
}

internal fun hasActiveTargetCeiling(target: Double?): Boolean =
    hasActiveTarget(target, TargetBound.CEILING)

fun formatGoalLine(
    label: String,
    unit: String,
    actual: Double,
    target: Double?,
    direction: TargetBound = TargetBound.FLOOR,
    actualText: String? = null,
): String {
    val rounded = round(actual * 10) / 10
    if (!hasActiveTarget(target, direction)) {
        return label + ": " + (actualText ?: (nf(rounded) + unit))
    }
    val t = target!!
    val shown = actualText ?: nf(rounded)
    val delta = round((t - actual) * 10) / 10
    if (direction == TargetBound.CEILING) {
        val pct = if (t > 0) round((actual / t) * 100).toInt().toString() + "%, " else ""
        val state = if (delta < 0) nf(abs(delta)) + unit + " over"
        else if (t == 0.0) "clear" else "under"
        return "$label: $shown / ${nf(t)}$unit limit ($pct$state)"
    }
    val pct = round((actual / t) * 100).toInt()
    val deltaStr = if (delta > 0) "${nf(delta)}$unit to go" else "${nf(abs(delta))}$unit over"
    return "$label: $shown / ${nf(t)}$unit ($pct%, $deltaStr)"
}

private fun recordedGoalLine(
    label: String,
    unit: String,
    actual: Double,
    target: Double?,
    recorded: Boolean,
    direction: TargetBound,
): String? {
    if (recorded) return formatGoalLine(label, unit, actual, target, direction)
    if (!hasActiveTarget(target, direction)) return null
    val noun = if (direction == TargetBound.CEILING) "limit" else "target"
    return "$label: not recorded / " + nf(target!!) + unit + " " + noun
}

private val ALL_RECORDED =
    NutrientPresence(fiberG = true, sugarG = true, caffeineMg = true, sodiumMg = true)

/** How a goal is read. Sugar, caffeine and sodium are ceilings by nature
 *  ([ceilingByNature]); calories follow the stored excess-highlight choice, so an
 *  opted-in calorie ceiling keeps the "limit" wording and an opted-out one reads as
 *  a target. */
fun NutritionGoals?.boundFor(limit: GoalLimit): TargetBound =
    if (this != null && (limit.ceilingByNature || isHardCeiling(limit))) {
        TargetBound.CEILING
    } else {
        TargetBound.FLOOR
    }

/** Presence flags for an aggregate where no optional nutrient was recorded. */
val NO_NUTRIENTS_RECORDED = NutrientPresence(
    calories = false,
    proteinG = false,
    carbsG = false,
    fatG = false,
    fiberG = false,
    sugarG = false,
    caffeineMg = false,
    sodiumMg = false,
)

fun formatMg(mg: Double): String = nfInt(mg) + " mg"

fun formatProgress(
    totals: DayTotals,
    goals: NutritionGoals?,
    present: NutrientPresence = ALL_RECORDED,
    /** Water is a coach-visible surface too: while tracking is off the line is
     *  omitted entirely, not zeroed (a missing value is not a zero). */
    includeWater: Boolean = true,
): String {
    val lines = mutableListOf<String?>()
    lines += recordedGoalLine(
        "Calories",
        " kcal",
        totals.calories,
        goals?.dailyCalories,
        present.calories,
        goals.boundFor(GoalLimit.CALORIES),
    )
    lines += recordedGoalLine(
        "Protein",
        "g",
        totals.proteinG,
        goals?.dailyProteinG,
        present.proteinG,
        TargetBound.FLOOR,
    )
    lines += recordedGoalLine(
        "Carbs",
        "g",
        totals.carbsG,
        goals?.dailyCarbsG,
        present.carbsG,
        TargetBound.FLOOR,
    )
    lines += recordedGoalLine(
        "Fat",
        "g",
        totals.fatG,
        goals?.dailyFatG,
        present.fatG,
        TargetBound.FLOOR,
    )
    lines += recordedGoalLine(
        "Fiber",
        "g",
        totals.fiberG,
        goals?.dailyFiberG,
        present.fiberG,
        TargetBound.FLOOR
    )
    lines += recordedGoalLine(
        "Sugar",
        "g",
        totals.sugarG,
        goals?.dailySugarG,
        present.sugarG,
        goals.boundFor(GoalLimit.SUGAR),
    )
    lines += recordedGoalLine(
        "Caffeine",
        " mg",
        round(totals.caffeineMg),
        goals?.dailyCaffeineMg,
        present.caffeineMg,
        goals.boundFor(GoalLimit.CAFFEINE),
    )
    lines += recordedGoalLine(
        "Sodium",
        " mg",
        round(totals.sodiumMg),
        goals?.dailySodiumMg,
        present.sodiumMg,
        goals.boundFor(GoalLimit.SODIUM),
    )
    if (includeWater) {
        lines += formatGoalLine(
            "Water",
            " ml",
            totals.waterMl.toDouble(),
            goals?.dailyWaterMl?.toDouble()
        )
    }
    return lines.filterNotNull().joinToString("\n")
}

fun formatGoals(
    goals: NutritionGoals?,
    weightUnit: String = "kg",
    /** Omitted while water tracking is off: the goal stays stored but is not a
     *  coach-visible surface until tracking is turned back on. */
    includeWater: Boolean = true,
): String {
    if (goals == null || goals.isEmpty) {
        return "No nutrition goals set. Use set_nutrition_goals to define daily targets."
    }
    fun floor(v: Double?, render: (Double) -> String) =
        if (hasActiveTarget(v)) render(v!!) else "not set"

    fun ceiling(v: Double?, render: (Double) -> String) =
        if (hasActiveTargetCeiling(v)) render(v!!) else "not set"

    val parts = mutableListOf("Current daily goals:")
    fun limitSuffix(limit: GoalLimit): String =
        if (goals.boundFor(limit) == TargetBound.CEILING) " [limit]" else ""

    parts += "- Calories: " + floor(goals.dailyCalories) { n -> nfInt(n) + " kcal" } +
        limitSuffix(GoalLimit.CALORIES)
    parts += "- Protein: " + floor(goals.dailyProteinG) { n -> nf1(n) + "g" }
    parts += "- Carbs: " + floor(goals.dailyCarbsG) { n -> nf1(n) + "g" }
    parts += "- Fat: " + floor(goals.dailyFatG) { n -> nf1(n) + "g" }
    parts += "- Fiber: " + floor(goals.dailyFiberG) { n -> nf1(n) + "g" }
    parts += "- Sugar (total): " + ceiling(goals.dailySugarG) { n -> nf1(n) + "g" } +
        limitSuffix(GoalLimit.SUGAR)
    parts += "- Caffeine: " + ceiling(goals.dailyCaffeineMg) { formatMg(it) } +
        limitSuffix(GoalLimit.CAFFEINE)
    parts += "- Sodium: " + ceiling(goals.dailySodiumMg) { formatMg(it) } +
        limitSuffix(GoalLimit.SODIUM)
    if (includeWater) {
        parts += "- Water: " + floor(goals.dailyWaterMl?.toDouble()) { n ->
            nfInt(n) + " ml"
        }
    }
    parts += "- Target weight: " + if (goals.targetWeightG != null) formatWeight(
        goals.targetWeightG,
        weightUnit
    ) else "not set"
    return parts.joinToString("\n")
}

fun formatMeal(meal: Meal): String {
    val parts = mutableListOf<String?>()
    parts += "ID: " + meal.id
    parts += "Time: " + meal.loggedAtIso
    if (meal.mealType.isNotBlank()) parts += "Type: " + meal.mealType
    parts += "Description: " + meal.description
    meal.calories?.let { parts += "Calories: " + nfInt(it) }
    meal.proteinG?.let { parts += "Protein: " + nf1(it) + "g" }
    meal.carbsG?.let { parts += "Carbs: " + nf1(it) + "g" }
    meal.fatG?.let { parts += "Fat: " + nf1(it) + "g" }
    meal.fiberG?.let { parts += "Fiber: " + nf1(it) + "g" }
    meal.sugarG?.let { parts += "Sugar: " + nf1(it) + "g" }
    meal.caffeineMg?.let { parts += "Caffeine: " + formatMg(it) }
    meal.sodiumMg?.let { parts += "Sodium: " + formatMg(it) }
    meal.notes?.let { parts += "Notes: $it" }
    return parts.filterNotNull().joinToString("\n")
}

fun missingNutrientNote(meal: Meal): String {
    val missing = mutableListOf<String>()
    if (meal.fiberG == null) missing += "fiber_g"
    if (meal.sugarG == null) missing += "sugar_g"
    if (missing.isEmpty()) return ""
    return "\n\n(Not recorded on this meal: " + missing.joinToString(", ") +
        ". A missing value is not a zero: it leaves the whole day out of that nutrient's totals, averages and goal line. Estimate the value from the ingredients (0 where the food genuinely has none) and fill it in with update_meal, id " + meal.id + ".)"
}

fun formatClockLine(zone: ZoneId): String {
    val now = Instant.now()
    return "Local time now: " + weekdayNameInTz(now, zone) + " " + formatLocalDateTime(now, zone) +
        " (" + zone.id + "). UTC now: " + now + "."
}

/** [water] false hides the water goal from widget payloads while tracking is
 *  off; the renderer hides its row when neither the goal nor a logged value
 *  exists, so a null is the whole mechanism. */
fun goalsPayload(goals: NutritionGoals?, water: Boolean = true): WidgetGoals? {
    if (goals == null || goals.isEmpty) return null
    return WidgetGoals(
        // The goal is a Double end to end (NutritionGoals.dailyCalories): rounding it
        // here made a stored transcript render a different goal than the live card.
        calories = goals.dailyCalories,
        proteinG = goals.dailyProteinG,
        carbsG = goals.dailyCarbsG,
        fatG = goals.dailyFatG,
        fiberG = goals.dailyFiberG,
        sugarG = goals.dailySugarG,
        caffeineMg = goals.dailyCaffeineMg,
        sodiumMg = goals.dailySodiumMg,
        waterMl = if (water) goals.dailyWaterMl else null,
        hardCeilings = goals.hardCeilings.map { it.name },
    )
}

/**
 * Widget/structured payload for a day or an average. [present] gates every
 * nutrient: a value the day never recorded reports null, never 0, because a
 * missing value is not a zero.
 */
fun totalsPayload(
    totals: DayTotals,
    present: NutrientPresence = ALL_RECORDED,
    water: Boolean = true,
): WidgetTotals = WidgetTotals(
    calories = if (present.calories) round(totals.calories) else null,
    proteinG = if (present.proteinG) round(totals.proteinG * 10) / 10 else null,
    carbsG = if (present.carbsG) round(totals.carbsG * 10) / 10 else null,
    fatG = if (present.fatG) round(totals.fatG * 10) / 10 else null,
    fiberG = if (present.fiberG) round(totals.fiberG * 10) / 10 else null,
    sugarG = if (present.sugarG) round(totals.sugarG * 10) / 10 else null,
    caffeineMg = if (present.caffeineMg) round(totals.caffeineMg * 10) / 10 else null,
    sodiumMg = if (present.sodiumMg) round(totals.sodiumMg) else null,
    waterMl = if (water) totals.waterMl else null,
)

fun trendsDayPayload(bucket: DailyBucket, water: Boolean = true): TrendsDay {
    val totals = totalsPayload(
        DayTotals(
            calories = bucket.calories,
            proteinG = bucket.proteinG,
            carbsG = bucket.carbsG,
            fatG = bucket.fatG,
            fiberG = bucket.fiberG,
            sugarG = bucket.sugarG,
            caffeineMg = bucket.caffeineMg,
            sodiumMg = bucket.sodiumMg,
            waterMl = bucket.waterMl,
        ),
        nutrientPresence(bucket.meals),
        water = water,
    )
    return TrendsDay(
        calories = totals.calories,
        proteinG = totals.proteinG,
        carbsG = totals.carbsG,
        fatG = totals.fatG,
        fiberG = totals.fiberG,
        sugarG = totals.sugarG,
        caffeineMg = totals.caffeineMg,
        sodiumMg = totals.sodiumMg,
        waterMl = totals.waterMl,
        date = bucket.date,
    )
}

private fun abs(v: Double): Double = kotlin.math.abs(v)

/** Shared "no goals" footnote appended by meal-progress and analytics results. */
internal const val NO_GOALS_NOTE =
    "\n\nNo nutrition goals set: use the set_nutrition_goals tool to track progress against daily targets."
