package app.frank.nutrition

import java.time.LocalDate

/** Fat-vs-lean split of a weight change, from paired weight + body-fat
 *  measurements (both are already in the journal — no new data needed).
 *
 *  fatKg = weight × BF%, leanKg = weight − fatKg. The split turns a weight
 *  number into a deficit-quality signal: losing weight while lean stays flat
 *  is the good case; a large lean share of the loss is the classic
 *  too-aggressive-deficit / too-little-protein signature. Body-fat
 *  measurements are noisy, so the window is long (28 days) and sparse data
 *  simply yields null instead of a made-up split. */
object CompositionTrends {

    private const val WINDOW_DAYS = 28
    private const val MAX_PAIR_DISTANCE_DAYS = 7L

    data class CompositionChange(
        val windowDays: Int,
        /** The anchor day the window is measured back from (the newest
         *  weigh-in) — lets prompt text date the period when it is stale. */
        val endDate: String,
        val weightDeltaKg: Double,
        val fatDeltaKg: Double?,
        val leanDeltaKg: Double?,
        /** Lean share of a weight LOSS (0..1+): how much of what went away was
         *  lean mass. Null for gains or when the split is unavailable. */
        val leanShareOfLoss: Double?,
    )

    fun compositionChange(
        weightGramsByDay: List<DailyPoint>,
        bodyFatPermilleByDay: List<DailyPoint>,
        windowDays: Int = WINDOW_DAYS,
    ): CompositionChange? {
        if (weightGramsByDay.isEmpty()) return null
        val end = weightGramsByDay.maxOf { it.date }
        val start = shiftLocalDate(end, -(windowDays - 1L))

        val startWeight = nearestOnOrBefore(weightGramsByDay, start, start, end) ?: return null
        val endWeight = nearestOnOrBefore(weightGramsByDay, end, start, end) ?: return null
        if (startWeight.date == endWeight.date) return null
        val weightDeltaKg = (endWeight.value - startWeight.value) / GRAMS_PER_KG

        val startFat = nearestWithin(bodyFatPermilleByDay, startWeight.date) ?: return splitless(
            end,
            windowDays,
            weightDeltaKg
        )
        val endFat = nearestWithin(bodyFatPermilleByDay, endWeight.date) ?: return splitless(
            end,
            windowDays,
            weightDeltaKg
        )
        if (startFat.date == endFat.date) return splitless(end, windowDays, weightDeltaKg)

        val startFatKg = startWeight.value / GRAMS_PER_KG * startFat.value / 1000.0
        val endFatKg = endWeight.value / GRAMS_PER_KG * endFat.value / 1000.0
        val fatDeltaKg = endFatKg - startFatKg
        val leanDeltaKg = weightDeltaKg - fatDeltaKg
        val leanShare = if (weightDeltaKg < -0.1) leanDeltaKg / weightDeltaKg else null
        return CompositionChange(
            windowDays = windowDays,
            endDate = end,
            weightDeltaKg = roundTo(weightDeltaKg, 2),
            fatDeltaKg = roundTo(fatDeltaKg, 2),
            leanDeltaKg = roundTo(leanDeltaKg, 2),
            leanShareOfLoss = leanShare?.takeIf { it.isFinite() }?.let { roundTo(it, 3) },
        )
    }

    private fun splitless(end: String, windowDays: Int, weightDeltaKg: Double) = CompositionChange(
        windowDays = windowDays,
        endDate = end,
        weightDeltaKg = roundTo(weightDeltaKg, 2),
        fatDeltaKg = null,
        leanDeltaKg = null,
        leanShareOfLoss = null,
    )

    /** The last point on or before [anchor] inside the window; the window start
     *  itself accepts a look-back so a weigh-in just before the window can open
     *  the period. */
    private fun nearestOnOrBefore(
        points: List<DailyPoint>,
        anchor: String,
        windowStart: String,
        windowEnd: String,
    ): DailyPoint? = points
        .filter { it.date <= anchor && it.date >= shiftLocalDate(windowStart, -7L) && it.date <= windowEnd }
        .maxByOrNull { it.date }

    /** A body-fat point within ±[MAX_PAIR_DISTANCE_DAYS] of a weigh-in day. */
    private fun nearestWithin(points: List<DailyPoint>, anchorDate: String): DailyPoint? {
        val anchor = LocalDate.parse(anchorDate).toEpochDay()
        return points
            .map { it to kotlin.math.abs(LocalDate.parse(it.date).toEpochDay() - anchor) }
            .filter { (_, dist) -> dist <= MAX_PAIR_DISTANCE_DAYS }
            .minByOrNull { (_, dist) -> dist }
            ?.first
    }
}
