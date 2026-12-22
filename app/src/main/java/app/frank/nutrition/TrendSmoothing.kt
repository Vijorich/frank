package app.frank.nutrition

import app.frank.nutrition.TrendSmoothing.WEIGHT_FLOOR
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.exp

enum class TrendSmoothStrength(val sigmaDays: Double) {
    NONE(0.0),
    SOFT(1.5),
    MEDIUM(3.0),
    STRONG(6.0),
    ;

    val settingKey: String?
        get() = when (this) {
            NONE -> "none"
            SOFT -> "soft"
            STRONG -> "strong"
            MEDIUM -> null
        }

    companion object {
        val DEFAULT = MEDIUM

        fun fromSetting(value: String?): TrendSmoothStrength = when (value) {
            "none" -> NONE
            "soft" -> SOFT
            "strong" -> STRONG
            else -> MEDIUM
        }
    }
}

data class DailyValue(val day: Long, val value: Double)

data class TrendPoint(val value: Double, val slopePerDay: Double)

object TrendSmoothing {

    fun weightDailyAverages(entries: List<WeightEntry>, zone: ZoneId): List<DailyValue> =
        groupByDayKey(entries, zone) { it.loggedAtIso }.map { (date, dayEntries) ->
            DailyValue(
                LocalDate.parse(date).toEpochDay(),
                dayEntries.sumOf { it.weightG } / dayEntries.size)
        }

    fun pointAt(
        points: List<DailyValue>,
        strength: TrendSmoothStrength,
        queryDay: Double
    ): TrendPoint? =
        trendPointAtSorted(sortedDistinct(points), strength, queryDay)

    fun series(
        points: List<DailyValue>,
        strength: TrendSmoothStrength,
        queryDays: List<Double>
    ): List<TrendPoint> {
        val sorted = sortedDistinct(points)
        if (sorted.isEmpty()) return emptyList()
        return queryDays.map { trendPointAtSorted(sorted, strength, it)!! }
    }

    fun slopeAtLast(points: List<DailyValue>, strength: TrendSmoothStrength): Double? =
        points.maxByOrNull { it.day }
            ?.let { pointAt(points, strength, it.day.toDouble())?.slopePerDay }

    private fun sortedDistinct(points: List<DailyValue>): List<DailyValue> =
        points.groupBy { it.day }
            .map { (day, values) -> DailyValue(day, values.sumOf { it.value } / values.size) }
            .sortedBy { it.day }

    private fun trendPointAtSorted(
        sorted: List<DailyValue>,
        strength: TrendSmoothStrength,
        x: Double
    ): TrendPoint? {
        if (sorted.isEmpty()) return null
        if (sorted.size == 1) return TrendPoint(sorted.single().value, 0.0)
        if (strength == TrendSmoothStrength.NONE) return interpolate(sorted, x)
        // A kernel needs a neighbourhood. With a handful of records, or with gaps far
        // wider than the kernel itself, the local fit has nothing to average: it
        // degenerates into flat shelves joined by a jump, and the chart shows a broken
        // step instead of the records. Those series are bridged straight between
        // records (with the endpoint value carried outside them), which is what the
        // data actually says.
        if (sorted.size < SMOOTH_MIN_RECORDS ||
            medianGapDays(sorted) > strength.sigmaDays * SMOOTH_MAX_GAP_SIGMAS
        ) {
            return bridged(sorted, x)
        }
        return gaussianRegression(sorted, bracketingSigma(sorted, strength.sigmaDays, x), x)
    }

    /** Linear between records, endpoint value carried outside the recorded range: a
     *  straight line projected a year ahead is a forecast nobody should ship. */
    private fun bridged(sorted: List<DailyValue>, x: Double): TrendPoint {
        val first = sorted.first()
        val last = sorted.last()
        return when {
            x < first.day -> TrendPoint(first.value, 0.0)
            x > last.day -> TrendPoint(last.value, 0.0)
            else -> interpolate(sorted, x)
        }
    }

    /** Median distance between consecutive records, in days: the typical spacing the
     *  kernel would have to average over. */
    private fun medianGapDays(sorted: List<DailyValue>): Double {
        if (sorted.size < 2) return 0.0
        val gaps =
            (1 until sorted.size).map { (sorted[it].day - sorted[it - 1].day).toDouble() }.sorted()
        return gaps[gaps.size / 2]
    }

    /**
     * Widens [sigmaDays] just enough that the records bracketing x keep weight
     * exp(-18) above [WEIGHT_FLOOR]. With a narrow window, sparse records fall out
     * of the regression one by one and the curve degenerates into flat shelves
     * around each record with kinked ramps between them; clamped to the bracketing
     * span, the whole gap renders as one smooth ramp.
     */
    private fun bracketingSigma(sorted: List<DailyValue>, sigmaDays: Double, x: Double): Double {
        if (x < sorted.first().day || x > sorted.last().day) return sigmaDays
        val lower = sorted.indexOfLast { it.day.toDouble() <= x }
        val upper = sorted.indexOfFirst { it.day.toDouble() >= x }
        val left = if (lower >= 0) x - sorted[lower].day else 0.0
        val right = if (upper >= 0) sorted[upper].day - x else 0.0
        return maxOf(sigmaDays, maxOf(left, right) / BRACKET_SIGMAS)
    }

    private fun interpolate(sorted: List<DailyValue>, x: Double): TrendPoint {
        val first = sorted.first()
        val last = sorted.last()
        val index = sorted.indexOfLast { it.day.toDouble() <= x }
        val (a, b) = when {
            index < 0 -> first to sorted[1]
            index >= sorted.size - 1 -> sorted[sorted.size - 2] to last
            else -> sorted[index] to sorted[index + 1]
        }
        val slope = (b.value - a.value) / (b.day - a.day)
        return TrendPoint(a.value + slope * (x - a.day), slope)
    }

    private fun gaussianRegression(
        sorted: List<DailyValue>,
        sigmaDays: Double,
        x: Double
    ): TrendPoint {
        val twoSigma2 = 2.0 * sigmaDays * sigmaDays
        var w = 0.0
        var meanX = 0.0
        var meanY = 0.0
        for (p in sorted) {
            val dx = p.day - x
            val weight = exp(-(dx * dx) / twoSigma2)
            if (weight <= WEIGHT_FLOOR) continue
            w += weight
            meanX += weight * p.day
            meanY += weight * p.value
        }
        if (w <= 0.0) {
            val firstDay = sorted.first().day.toDouble()
            val lastDay = sorted.last().day.toDouble()
            if (x < firstDay || x > lastDay) {
                val end = if (x < firstDay) firstDay else lastDay
                return gaussianRegression(sorted, sigmaDays, end)
            }
            return interpolate(sorted, x)
        }
        meanX /= w
        meanY /= w
        var sxx = 0.0
        var sxy = 0.0
        for (p in sorted) {
            val dx = p.day - x
            val weight = exp(-(dx * dx) / twoSigma2)
            if (weight <= WEIGHT_FLOOR) continue
            val cx = p.day - meanX
            sxx += weight * cx * cx
            sxy += weight * cx * (p.value - meanY)
        }
        val slope = if (sxx > SLOPE_FLOOR) sxy / sxx else 0.0
        return TrendPoint(meanY + slope * (x - meanX), slope)
    }

    private const val WEIGHT_FLOOR = 1e-12

    private const val SLOPE_FLOOR = 1e-9

    private const val BRACKET_SIGMAS = 6.0

    /** Below this many records there is nothing a kernel could average. */
    private const val SMOOTH_MIN_RECORDS = 5

    /** Records spaced wider than (sigma × this) are a series of steps, not a curve. */
    private const val SMOOTH_MAX_GAP_SIGMAS = 6.0
}
