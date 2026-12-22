package app.frank.nutrition

import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.sqrt


data class DailyBucket(
    val date: String,
    val meals: List<Meal>,
    val waterMl: Int,
    val calories: Double,
    val proteinG: Double,
    val carbsG: Double,
    val fatG: Double,
    val fiberG: Double,
    val sugarG: Double,
    val caffeineMg: Double,
    val sodiumMg: Double,
    val mealTypes: Set<String>,
) {
    val nonEmpty: Boolean
        get() = meals.isNotEmpty() || waterMl > 0
}

fun parseInstantOrNull(iso: String): Instant? = runCatching { Instant.parse(iso) }.getOrNull()

internal fun mean(values: List<Double>): Double {
    if (values.isEmpty()) return 0.0
    return values.sum() / values.size
}

internal fun stdDev(values: List<Double>): Double {
    if (values.size < 2) return 0.0
    val m = mean(values)
    var sq = 0.0
    for (v in values) sq += (v - m) * (v - m)
    return sqrt(sq / (values.size - 1))
}

fun buildDailyBuckets(
    meals: List<Meal>,
    water: List<WaterEntry>,
    startDate: String,
    endDate: String,
    zone: ZoneId,
): List<DailyBucket> {
    val buckets = LinkedHashMap<String, MutableDailyBucket>()
    val totalDays = dateDiffDays(startDate, endDate)
    for (i in 0..totalDays) {
        val date = shiftLocalDate(startDate, i)
        buckets[date] = MutableDailyBucket(date)
    }
    for (m in meals) {
        // Meals bucket by the zone they were logged in (Meal.zoneId); water below keeps
        // the current profile zone, like every non-meal table.
        val date = m.diaryDayKey(zone) ?: continue
        val b = buckets[date] ?: continue
        b.meals += m
        b.calories += m.calories ?: 0.0
        b.proteinG += m.proteinG ?: 0.0
        b.carbsG += m.carbsG ?: 0.0
        b.fatG += m.fatG ?: 0.0
        b.fiberG += m.fiberG ?: 0.0
        b.sugarG += m.sugarG ?: 0.0
        b.caffeineMg += m.caffeineMg ?: 0.0
        b.sodiumMg += m.sodiumMg ?: 0.0
        if (m.mealType.isNotBlank()) b.mealTypes += m.mealType
    }
    for (w in water) {
        val instant = parseInstantOrNull(w.loggedAtIso) ?: continue
        val b = buckets[dateInTz(instant, zone)] ?: continue
        b.waterMl += w.amountMl
    }
    return buckets.values.map { it.toBucket() }
}

private class MutableDailyBucket(val date: String) {
    val meals = mutableListOf<Meal>()
    var waterMl = 0
    var calories = 0.0
    var proteinG = 0.0
    var carbsG = 0.0
    var fatG = 0.0
    var fiberG = 0.0
    var sugarG = 0.0
    var caffeineMg = 0.0
    var sodiumMg = 0.0
    val mealTypes = mutableSetOf<String>()

    fun toBucket() = DailyBucket(
        date, meals.toList(), waterMl, calories, proteinG, carbsG, fatG,
        fiberG, sugarG, caffeineMg, sodiumMg, mealTypes.toSet(),
    )
}

typealias PartialNutrient = (Meal) -> Double?

val CALORIES: PartialNutrient = { it.calories }
val PROTEIN: PartialNutrient = { it.proteinG }
val CARBS: PartialNutrient = { it.carbsG }
val FAT: PartialNutrient = { it.fatG }
val FIBER: PartialNutrient = { it.fiberG }
val SUGAR: PartialNutrient = { it.sugarG }
val CAFFEINE: PartialNutrient = { it.caffeineMg }
val SODIUM: PartialNutrient = { it.sodiumMg }

fun dayCarries(meals: List<Meal>, nutrient: PartialNutrient): Boolean =
    meals.any { nutrient(it) != null }


fun coveredDailyAverage(
    mealsByDay: List<List<Meal>>,
    nutrient: PartialNutrient,
): Pair<Double?, Int> {
    val totals = mealsByDay
        .filter { dayCarries(it, nutrient) }
        .map { dayMeals -> dayMeals.sumOf { nutrient(it) ?: 0.0 } }
    return if (totals.isEmpty()) null to 0 else mean(totals) to totals.size
}

private val WINDOWS = listOf(7, 14, 30)

private data class Trailing(
    val n: Int,
    val avg: Double?,
    val days: Int,
    val window: Int,
    val loggedDays: Int,
)

private data class StatSeries(
    val values: List<Double>,
    val trailing: List<Trailing>,
    val partial: Boolean,
)

private fun fullSeries(
    buckets: List<DailyBucket>,
    field: (DailyBucket) -> Double,
): StatSeries {
    val values = buckets.map(field)
    return StatSeries(
        values = values,
        trailing = WINDOWS.map { n ->
            val slice = buckets.takeLast(n)
            val vals = slice.map(field)
            Trailing(
                n, if (vals.isNotEmpty()) mean(vals) else null, vals.size, slice.size,
                slice.count { it.nonEmpty })
        },
        partial = false,
    )
}

private fun coveredSeries(
    buckets: List<DailyBucket>,
    nutrient: PartialNutrient,
    field: (DailyBucket) -> Double
): StatSeries {
    val valuesOf = { bs: List<DailyBucket> ->
        bs.filter { dayCarries(it.meals, nutrient) }.map(field)
    }
    return StatSeries(
        values = valuesOf(buckets),
        trailing = WINDOWS.map { n ->
            val slice = buckets.takeLast(n)
            val vals = valuesOf(slice)
            Trailing(
                n, if (vals.isNotEmpty()) mean(vals) else null, vals.size, slice.size,
                slice.count { it.nonEmpty })
        },
        partial = true,
    )
}

private fun longestStreak(buckets: List<DailyBucket>, predicate: (DailyBucket) -> Boolean): Int {
    var best = 0
    var cur = 0
    for (b in buckets) {
        if (predicate(b)) {
            cur++; if (cur > best) best = cur
        } else cur = 0
    }
    return best
}

private fun currentStreak(buckets: List<DailyBucket>, predicate: (DailyBucket) -> Boolean): Int {
    var count = 0
    for (i in buckets.indices.reversed()) {
        if (predicate(buckets[i])) count++ else break
    }
    return count
}

private fun formatStatLine(
    label: String,
    unit: String,
    series: StatSeries,
    target: Double?,
    direction: TargetBound = TargetBound.FLOOR,
    decimals: Int = 1,
    texts: NarrativeTexts = NarrativeTexts.English,
    formatNumber: (Double, Int) -> String = machineNumber,
): String? {
    if (series.partial && series.values.isEmpty()) return null
    val of =
        if (series.partial) texts.statPartialSuffix(series.values.size) else texts.statAllSuffix(
            series.values.size
        )
    val parts = mutableListOf<String>()
    parts += "$label:"
    for (t in series.trailing) {
        if (t.avg == null) {
            parts += "  " + texts.statNoDataAvg(t.n)
            continue
        }
        val note = if (series.partial) {
            if (t.days < t.window) texts.statNotePartial(t.days, t.window) else ""
        } else {
            if (t.loggedDays < t.window) texts.statNoteFull(t.loggedDays, t.window) else ""
        }
        parts += texts.statAvgLine(
            t.n,
            formatNumber(roundTo(t.avg, decimals), decimals) + unit,
            note
        )
    }
    if (hasActiveTarget(target, direction)) {
        val limit = target!!
        val shownLimit = formatNumber(roundTo(limit, decimals), decimals)
        if (direction == TargetBound.CEILING) {
            val daysOver = series.values.count { it > limit }
            parts += texts.statLimit(shownLimit, unit)
            parts += texts.statDaysOver(daysOver, of)
        } else {
            val daysOnTarget = series.values.count { it >= limit * 0.9 && it <= limit * 1.1 }
            parts += texts.statTarget(shownLimit, unit)
            parts += texts.statDaysOnTarget(daysOnTarget, of)
        }
    }
    val sd = stdDev(series.values)
    val m = mean(series.values)
    val cv = if (m > 0) (sd / m) * 100 else 0.0
    parts += texts.statStdDev(
        formatNumber(roundTo(sd, decimals), decimals),
        unit,
        formatNumber(roundTo(cv, 0), 0),
    )
    return parts.joinToString("\n")
}

private fun localizedDowNames(locale: java.util.Locale): List<String> =
    (1..7).map {
        java.time.DayOfWeek.of(it).getDisplayName(java.time.format.TextStyle.SHORT, locale)
    }

/** Day-of-week names follow [locale]: English for the model-facing default [texts],
 *  the app locale when a UI caller passes one ([app.frank.ui.uiLocale]). */
fun computeTrends(
    buckets: List<DailyBucket>,
    goals: NutritionGoals?,
    texts: NarrativeTexts = NarrativeTexts.English,
    weekStart: java.time.DayOfWeek = java.time.DayOfWeek.SUNDAY,
    formatDate: (String) -> String = { it },
    includeHeader: Boolean = true,
    locale: java.util.Locale = java.util.Locale.ENGLISH,
    /** Water is a coach-visible surface too: while tracking is off the stat line
     *  is omitted, and callers pass water-free buckets so water-only days do
     *  not count as logged. */
    includeWater: Boolean = true,
    /** Formats every figure the stats print, at the decimals that figure carries.
     *  The default [machineNumber] keeps tool text ASCII; the analytics card
     *  passes [uiNumber] so digits and the decimal separator follow the app
     *  locale. */
    formatNumber: (Double, Int) -> String = machineNumber,
): String {
    if (buckets.isEmpty()) return texts.noData()

    val logged = buckets.filter { it.nonEmpty }
    val caffeineSeries = coveredSeries(buckets, CAFFEINE) { it.caffeineMg }

    val sections = mutableListOf<String>()
    fun push(line: String?) {
        if (line != null) sections += line
    }

    if (includeHeader) {
        sections += texts.trendsHeader(
            formatDate(buckets.first().date),
            formatDate(buckets.last().date),
            buckets.size,
        )
    }

    sections += listOf(
        texts.loggingTitle(),
        texts.daysWithLog(
            logged.size,
            buckets.size,
            formatNumber(roundTo(logged.size.toDouble() / buckets.size * 100, 0), 0)
        ),
        texts.streakCurrent(currentStreak(buckets) { it.nonEmpty }),
        texts.streakLongest(longestStreak(buckets) { it.nonEmpty }),
    ).joinToString("\n")

    val kcalUnit = " " + texts.kcalUnit()
    val gramUnit = texts.gramUnit()
    val milligramUnit = " " + texts.milligramUnit()
    val milliliterUnit = " " + texts.milliliterUnit()

    push(
        formatStatLine(
            texts.nutrientName("Calories"),
            kcalUnit,
            coveredSeries(buckets, CALORIES) { it.calories },
            goals?.dailyCalories,
            goals.boundFor(GoalLimit.CALORIES),
            texts = texts,
            formatNumber = formatNumber,
        )
    )
    push(
        formatStatLine(
            texts.nutrientName("Protein"),
            gramUnit,
            coveredSeries(buckets, PROTEIN) { it.proteinG },
            goals?.dailyProteinG,
            texts = texts,
            formatNumber = formatNumber,
        )
    )
    push(
        formatStatLine(
            texts.nutrientName("Carbs"),
            gramUnit,
            coveredSeries(buckets, CARBS) { it.carbsG },
            goals?.dailyCarbsG,
            texts = texts,
            formatNumber = formatNumber,
        )
    )
    push(
        formatStatLine(
            texts.nutrientName("Fat"),
            gramUnit,
            coveredSeries(buckets, FAT) { it.fatG },
            goals?.dailyFatG,
            texts = texts,
            formatNumber = formatNumber,
        )
    )
    push(
        formatStatLine(
            texts.nutrientName("Fiber"),
            gramUnit,
            coveredSeries(buckets, FIBER) { it.fiberG },
            goals?.dailyFiberG,
            texts = texts,
            formatNumber = formatNumber,
        )
    )
    push(
        formatStatLine(
            texts.nutrientName("Sugar"),
            gramUnit,
            coveredSeries(buckets, SUGAR) { it.sugarG },
            goals?.dailySugarG,
            goals.boundFor(GoalLimit.SUGAR),
            texts = texts,
            formatNumber = formatNumber,
        )
    )
    push(
        formatStatLine(
            texts.nutrientName("Caffeine"),
            milligramUnit,
            caffeineSeries,
            goals?.dailyCaffeineMg,
            goals.boundFor(GoalLimit.CAFFEINE),
            decimals = 0,
            texts = texts,
            formatNumber = formatNumber,
        )
    )
    val sodiumSeries = coveredSeries(buckets, SODIUM) { it.sodiumMg }
    push(
        formatStatLine(
            texts.nutrientName("Sodium"),
            milligramUnit,
            sodiumSeries,
            goals?.dailySodiumMg,
            goals.boundFor(GoalLimit.SODIUM),
            decimals = 0,
            texts = texts,
            formatNumber = formatNumber,
        )
    )
    if (includeWater) {
        push(
            formatStatLine(
                texts.nutrientName("Water"),
                milliliterUnit,
                fullSeries(buckets) { it.waterMl.toDouble() },
                goals?.dailyWaterMl?.toDouble(),
                texts = texts,
                formatNumber = formatNumber,
            )
        )
    }

    if (logged.isNotEmpty()) {
        var best: DailyBucket? = null
        var worst: DailyBucket? = null
        val target = goals?.dailyCalories
        if (target != null && target > 0) {
            var bestDist = Double.MAX_VALUE
            var worstDist = -Double.MAX_VALUE
            for (b in logged) {
                val dist = abs(b.calories - target)
                if (dist < bestDist) {
                    bestDist = dist; best = b
                }
                if (dist > worstDist) {
                    worstDist = dist; worst = b
                }
            }
        } else {
            best = logged.minByOrNull { it.calories }
            worst = logged.maxByOrNull { it.calories }
        }
        if (best != null && worst != null) {
            sections += listOf(
                texts.extremesTitle(),
                texts.closestLine(
                    if (target != null) texts.wordTarget() else texts.wordLowest(),
                    best.date,
                    formatNumber(round(best.calories), 0),
                    formatNumber(round(best.proteinG), 0),
                ),
                texts.furthestLine(
                    worst.date,
                    formatNumber(round(worst.calories), 0),
                    formatNumber(round(worst.proteinG), 0)
                ),
            ).joinToString("\n")
        }
    }

    val dowTotals = DoubleArray(7)
    val dowCounts = IntArray(7)
    for (b in buckets) {
        if (!b.nonEmpty) continue
        val d = dayOfWeekOf(b.date).value % 7
        dowTotals[d] += b.calories
        dowCounts[d] += 1
    }
    val dowNames = localizedDowNames(locale)
    val dowLines = (0..6).map { i ->
        val dowValue = (weekStart.value - 1 + i) % 7 + 1
        val name = dowNames[dowValue - 1]
        val count = dowCounts[dowValue % 7]
        if (count == 0) texts.dowEmpty(name)
        else texts.dowAvg(name, formatNumber(round(dowTotals[dowValue % 7] / count), 0))
    }
    sections += (listOf(texts.dowTitle()) + dowLines).joinToString("\n")

    return sections.joinToString("\n\n")
}
