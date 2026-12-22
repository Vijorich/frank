package app.frank.nutrition

import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.round

/** The shared seven-day window every weekly snapshot/digest reads. */
internal class WeeklyDigestInputs(
    val buckets: List<DailyBucket>,
    val goals: NutritionGoals?,
    val measurements: List<MeasurementEntry>,
    val units: DisplayUnits,
    val zone: ZoneId,
    val end: String,
)

internal fun weeklyDigestInputs(repo: NutritionRepository): WeeklyDigestInputs {
    val zone = repo.zone()
    val end = todayInTz(zone)
    val start = shiftLocalDate(end, -6)
    val settings = repo.settings.value
    // Water-free buckets while tracking is off: the digest's water line and the
    // insight hydration facts key off the bucket totals and the water goal.
    val buckets = buildDailyBuckets(
        repo.meals.value,
        if (settings.waterTrackingEnabled) repo.water.value else emptyList(),
        start,
        end,
        zone,
    )
    val enabled = settings.enabledMetricKinds()
    return WeeklyDigestInputs(
        buckets = buckets,
        goals = repo.goals.value.takeUnless { it.isEmpty },
        measurements = measurementsInWindow(repo.measurements.value, enabled, zone, start, end),
        units = DisplayUnits(settings.lengthUnit ?: "cm", settings.weightUnit ?: "kg"),
        zone = zone,
        end = end,
    )
}

fun computeWeeklyDigest(
    buckets: List<DailyBucket>,
    goals: NutritionGoals?,
    texts: NarrativeTexts = NarrativeTexts.English,
    formatDate: (String) -> String = { it },
    zone: ZoneId = ZoneId.systemDefault(),
    measurements: List<MeasurementEntry> = emptyList(),
    units: DisplayUnits = DisplayUnits("cm", "kg"),
    includeHeader: Boolean = true,
    /** Deterministic trend/anomaly facts from [InsightEngine]; empty for callers
     *  that don't compute them (the localized weekly notification). */
    insights: List<String> = emptyList(),
    /** While water tracking is off the water line is omitted, not zeroed. */
    includeWater: Boolean = true,
    /** Formats every figure the digest prints, at the decimals that figure carries.
     *  The default [machineNumber] keeps the model-facing text ASCII; the weekly
     *  notification and the analytics card pass [uiNumber] so digits and the
     *  decimal separator follow the app locale. */
    formatNumber: (Double, Int) -> String = machineNumber,
): String {
    if (buckets.isEmpty()) return texts.digestNoData()

    val logged = buckets.filter { it.nonEmpty }
    val avgCals = roundTo(mean(buckets.map { it.calories }), 0)
    val avgProtein = roundTo(mean(buckets.map { it.proteinG }), 0)
    val avgCarbs = roundTo(mean(buckets.map { it.carbsG }), 0)
    val avgFat = roundTo(mean(buckets.map { it.fatG }), 0)

    fun covered(nutrient: PartialNutrient, field: (DailyBucket) -> Double): Pair<Double?, Int> {
        val days = buckets.filter { dayCarries(it.meals, nutrient) }
        return (if (days.isNotEmpty()) roundTo(mean(days.map(field)), 0) else null) to days.size
    }

    val fiber = covered(FIBER) { it.fiberG }
    val sugar = covered(SUGAR) { it.sugarG }
    val caffeine = covered(CAFFEINE) { it.caffeineMg }
    val caffeineAvg = caffeine.first?.let { round(it) }
    val sodium = covered(SODIUM) { it.sodiumMg }
    val sodiumAvg = sodium.first?.let { round(it) }
    val avgWater = roundTo(mean(buckets.map { it.waterMl.toDouble() }), 0)
    val totalMeals = buckets.sumOf { it.meals.size }

    val lines = mutableListOf<String>()
    if (includeHeader) {
        lines += texts.digestHeader(
            formatDate(buckets.first().date),
            formatDate(buckets.last().date)
        )
        lines += ""
    }
    lines += texts.digestLogged(logged.size, buckets.size, totalMeals)
    lines += ""
    lines += if (logged.size < buckets.size) {
        texts.digestAvgsTitlePartial(logged.size, buckets.size)
    } else {
        texts.digestAvgsTitleFull()
    }
    fun line(
        label: String,
        value: Double,
        unit: String,
        target: Double?,
        isLimit: Boolean = false,
        days: Int? = null,
    ): String {
        val note = if (days != null && days < buckets.size) texts.digestNotePartial(
            days,
            buckets.size
        ) else ""
        // Averages, limits and percents are whole figures; a goal is what the user
        // entered and may carry a half gram, so it keeps one decimal.
        val shown = formatNumber(value, 0) + unit
        val direction = if (isLimit) TargetBound.CEILING else TargetBound.FLOOR
        if (!hasActiveTarget(target, direction)) return texts.digestStatPlain(
            label,
            shown,
            note
        )
        if (target == 0.0) {
            val verdict = if (value > 0) texts.digestOver(shown) else texts.digestClear()
            return texts.digestZeroLimit(
                label,
                shown,
                formatNumber(0.0, 0) + unit,
                verdict,
                note
            )
        }
        val pct = roundTo(value / target!! * 100, 0)
        return texts.digestTargetLine(
            label,
            shown,
            formatNumber(target, 1) + unit,
            formatNumber(pct, 0),
            note
        )
    }
    val kcalUnit = " " + texts.kcalUnit()
    val gramUnit = texts.gramUnit()
    val milligramUnit = " " + texts.milligramUnit()
    val milliliterUnit = " " + texts.milliliterUnit()
    lines += line(
        texts.nutrientName("Calories"),
        avgCals,
        kcalUnit,
        goals?.dailyCalories,
        isLimit = goals.boundFor(GoalLimit.CALORIES) == TargetBound.CEILING,
    )
    lines += line(texts.nutrientName("Protein"), avgProtein, gramUnit, goals?.dailyProteinG)
    lines += line(texts.nutrientName("Carbs"), avgCarbs, gramUnit, goals?.dailyCarbsG)
    lines += line(texts.nutrientName("Fat"), avgFat, gramUnit, goals?.dailyFatG)
    fiber.first?.let { v ->
        lines += line(
            texts.nutrientName("Fiber"),
            v,
            gramUnit,
            goals?.dailyFiberG,
            days = fiber.second
        )
    }
    sugar.first?.let { v ->
        lines += line(
            texts.nutrientName("Sugar"),
            v,
            gramUnit,
            goals?.dailySugarG,
            isLimit = goals.boundFor(GoalLimit.SUGAR) == TargetBound.CEILING,
            days = sugar.second
        )
    }
    if (caffeineAvg != null && caffeineAvg > 0) {
        lines += line(
            texts.nutrientName("Caffeine"), caffeineAvg, milligramUnit,
            goals?.dailyCaffeineMg?.let { round(it) },
            isLimit = goals.boundFor(GoalLimit.CAFFEINE) == TargetBound.CEILING,
            days = caffeine.second
        )
    }
    if (sodiumAvg != null && sodiumAvg > 0) {
        lines += line(
            texts.nutrientName("Sodium"), sodiumAvg, milligramUnit,
            goals?.dailySodiumMg?.let { round(it) },
            isLimit = goals.boundFor(GoalLimit.SODIUM) == TargetBound.CEILING,
            days = sodium.second
        )
    }
    if (includeWater) {
        lines += line(
            texts.nutrientName("Water"),
            avgWater,
            milliliterUnit,
            goals?.dailyWaterMl?.toDouble()
        )
    }

    if (logged.isNotEmpty()) {
        val target = goals?.dailyCalories
        var best: DailyBucket
        var worst: DailyBucket
        if (target != null && target > 0) {
            best = logged.minByOrNull { abs(it.calories - target) }!!
            worst = logged.maxByOrNull { abs(it.calories - target) }!!
        } else {
            best = logged.minByOrNull { it.calories }!!
            worst = logged.maxByOrNull { it.calories }!!
        }
        lines += ""
        lines += texts.bestDay(
            formatDate(best.date),
            formatNumber(round(best.calories), 0),
            formatNumber(round(best.proteinG), 0)
        )
        lines += texts.worstDay(
            formatDate(worst.date),
            formatNumber(round(worst.calories), 0),
            formatNumber(round(worst.proteinG), 0)
        )
    }

    if (goals == null || goals.isEmpty) {
        lines += ""
        lines += texts.digestTip()
    }

    // Bone mass stays out of the weekly picture: BIA bone estimates move on a
    // months scale and carry no coaching signal — it only pads the prompt.
    bodyMetricsSection(
        measurements,
        texts,
        zone,
        units,
        lines,
        excludeKinds = setOf(MetricKind.BONE_MASS),
        formatNumber = formatNumber,
    )

    if (insights.isNotEmpty()) {
        lines += ""
        lines += "Insights:"
        lines += insights.map { "  $it" }
    }

    return lines.joinToString("\n")
}
