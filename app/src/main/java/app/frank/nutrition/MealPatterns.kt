package app.frank.nutrition

import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.round

fun computeMealPatterns(
    buckets: List<DailyBucket>,
    zone: ZoneId = ZoneId.systemDefault(),
    texts: NarrativeTexts = NarrativeTexts.English,
    measurements: List<MeasurementEntry> = emptyList(),
    units: DisplayUnits = DisplayUnits("cm", "kg"),
    includeIds: Boolean = false,
    formatDate: (String) -> String = { it },
    includeHeader: Boolean = true,
    /** While water tracking is off the breakfast-effect lines drop their water
     *  figure instead of reading "0 ml" (a missing value is not a zero). */
    includeWater: Boolean = true,
    /** Formats every figure the pattern report prints, at the decimals that
     *  figure carries. The default [machineNumber] keeps tool text ASCII; the
     *  analytics card passes [uiNumber] so digits and the decimal separator
     *  follow the app locale. */
    formatNumber: (Double, Int) -> String = machineNumber,
): String {
    // The water-free wording swaps the two breakfast-effect templates only;
    // every other line is untouched, and callers pass water-free buckets so
    // the averages behind them agree.
    val texts = if (includeWater) texts else texts.copy(
        daysWithBreakfast = { n, kcal, p, _ -> texts.daysWithBreakfastNoWater(n, kcal, p) },
        daysWithoutBreakfast = { n, kcal, p, _ -> texts.daysWithoutBreakfastNoWater(n, kcal, p) },
    )
    val logged = buckets.filter { it.nonEmpty }
    if (logged.isEmpty()) return texts.noData()

    val sections = mutableListOf<String>()
    if (includeHeader) {
        sections += texts.patternsHeader(
            formatDate(buckets.first().date),
            formatDate(buckets.last().date),
            logged.size,
            buckets.size,
        )
    }

    val mealTypes = listOf("breakfast", "lunch", "dinner", "snack")
    val presenceLines = mutableListOf<String>()
    for (t in mealTypes) {
        val withType = logged.count { it.mealTypes.contains(t) }
        val rate = withType.toDouble() / logged.size * 100
        presenceLines += texts.presenceLine(
            texts.mealTypeName(t),
            withType,
            logged.size,
            formatNumber(roundTo(rate, 0), 0)
        )
    }
    sections += (listOf(texts.presenceTitle()) + presenceLines).joinToString("\n")

    val withBreakfast = logged.filter { it.mealTypes.contains("breakfast") }
    val withoutBreakfast = logged.filter { !it.mealTypes.contains("breakfast") }
    if (withBreakfast.isNotEmpty() && withoutBreakfast.isNotEmpty()) {
        fun avg(xs: List<DailyBucket>, f: (DailyBucket) -> Double) =
            formatNumber(roundTo(mean(xs.map(f)), 0), 0)
        sections += listOf(
            texts.breakfastTitle(),
            texts.daysWithBreakfast(
                withBreakfast.size,
                avg(withBreakfast) { it.calories },
                avg(withBreakfast) { it.proteinG },
                avg(withBreakfast) { it.waterMl.toDouble() },
            ),
            texts.daysWithoutBreakfast(
                withoutBreakfast.size,
                avg(withoutBreakfast) { it.calories },
                avg(withoutBreakfast) { it.proteinG },
                avg(withoutBreakfast) { it.waterMl.toDouble() },
            ),
            texts.breakfastDelta(
                formatNumber(
                    roundTo(
                        mean(withBreakfast.map { it.calories }) - mean(withoutBreakfast.map { it.calories }),
                        0
                    ),
                    0
                ),
            ),
        ).joinToString("\n")
    }

    fun lunchKcal(b: DailyBucket): Double =
        b.meals.filter { it.mealType == "lunch" }.sumOf { it.calories ?: 0.0 }

    val bigLunchDays = logged.filter { lunchKcal(it) >= 900 }
    val normalLunchDays = logged.filter { lunchKcal(it) in 0.1..899.9 }
    if (bigLunchDays.isNotEmpty() && normalLunchDays.isNotEmpty()) {
        sections += listOf(
            texts.bigLunchTitle(),
            texts.frequencyLine(bigLunchDays.size, logged.size),
            texts.bigLunchAvg(formatNumber(roundTo(mean(bigLunchDays.map { it.calories }), 0), 0)),
            texts.normalLunchAvg(
                formatNumber(roundTo(mean(normalLunchDays.map { it.calories }), 0), 0)
            ),
        ).joinToString("\n")
    }

    fun isLateDinner(b: DailyBucket): Boolean = b.meals.any { m ->
        if (m.mealType != "dinner") return@any false
        val instant = parseInstantOrNull(m.loggedAtIso) ?: return@any false
        // Read the hour in the meal's own zone: the day it is bucketed under is
        // pinned there, so a profile-zone change must not re-classify it.
        val h = hourInTz(instant, m.logZone(zone))
        h !in 4..19
    }

    val lateDinnerDays = logged.filter { isLateDinner(it) }
    val earlyDinnerDays = logged.filter { it.mealTypes.contains("dinner") && !isLateDinner(it) }
    if (lateDinnerDays.isNotEmpty() && earlyDinnerDays.isNotEmpty()) {
        sections += listOf(
            texts.lateDinnerTitle(),
            texts.lateDinnerDays(
                lateDinnerDays.size,
                formatNumber(roundTo(mean(lateDinnerDays.map { it.calories }), 0), 0),
                formatNumber(roundTo(mean(lateDinnerDays.map { it.proteinG }), 0), 0)
            ),
            texts.earlyDinnerDays(
                earlyDinnerDays.size,
                formatNumber(roundTo(mean(earlyDinnerDays.map { it.calories }), 0), 0),
                formatNumber(roundTo(mean(earlyDinnerDays.map { it.proteinG }), 0), 0)
            ),
        ).joinToString("\n")
    }

    fun isWeekend(b: DailyBucket): Boolean {
        val d = dayOfWeekOf(b.date).value % 7
        return d == 0 || d == 6
    }

    val weekendDays = logged.filter { isWeekend(it) }
    val weekdayDays = logged.filter { !isWeekend(it) }
    if (weekendDays.isNotEmpty() && weekdayDays.isNotEmpty()) {
        sections += listOf(
            texts.weekendTitle(),
            texts.weekdayAvg(
                formatNumber(roundTo(mean(weekdayDays.map { it.calories }), 0), 0),
                formatNumber(roundTo(mean(weekdayDays.map { it.proteinG }), 0), 0)
            ),
            texts.weekendAvg(
                formatNumber(roundTo(mean(weekendDays.map { it.calories }), 0), 0),
                formatNumber(roundTo(mean(weekendDays.map { it.proteinG }), 0), 0)
            ),
        ).joinToString("\n")
    }

    val m = mean(logged.map { it.calories })
    val sd = stdDev(logged.map { it.calories })
    val outliers = logged.filter { abs(it.calories - m) > 2 * sd }
    if (outliers.isNotEmpty() && sd > 0) {
        val lines = outliers
            .sortedByDescending { abs(it.calories - m) }
            .take(5)
            .map { b ->
                texts.outlierLine(
                    b.date,
                    formatNumber(round(b.calories), 0),
                    (if (b.calories > m) "+" else "") +
                        formatNumber(roundTo(b.calories - m, 0), 0),
                )
            }
        sections += (listOf(texts.outliersTitle()) + lines).joinToString("\n")
    }

    bodyMetricsSection(
        measurements,
        texts,
        zone,
        units,
        sections,
        includeIds,
        formatNumber = formatNumber,
    )

    return sections.joinToString("\n\n")
}
