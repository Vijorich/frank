package app.frank.nutrition

import kotlin.math.abs
import kotlin.math.sqrt

data class CorrelationResult(
    val metric: MetricKind,
    val r: Double,
    val days: Int,
)

enum class CorrelationStrength { WEAK, MODERATE, STRONG }

const val MIN_CORRELATION_DAYS = 14

fun pearson(xs: List<Double>, ys: List<Double>): Double? {
    val n = minOf(xs.size, ys.size)
    if (n < 2 || xs.size != ys.size) return null
    val meanX = xs.average()
    val meanY = ys.average()
    var cov = 0.0
    var varX = 0.0
    var varY = 0.0
    for (i in 0 until n) {
        val dx = xs[i] - meanX
        val dy = ys[i] - meanY
        cov += dx * dy
        varX += dx * dx
        varY += dy * dy
    }
    if (varX == 0.0 || varY == 0.0) return null
    return cov / sqrt(varX * varY)
}

fun nutritionCorrelations(
    dailyKcal: Map<Long, Double>,
    metricSeries: Map<MetricKind, Map<Long, Double>>,
): List<CorrelationResult> =
    metricSeries.mapNotNull { (metric, series) ->
        val commonDays = series.keys.filter { dailyKcal.containsKey(it) }
        if (commonDays.size < MIN_CORRELATION_DAYS) return@mapNotNull null
        pearson(
            commonDays.map { dailyKcal.getValue(it) },
            commonDays.map { series.getValue(it) },
        )?.let { CorrelationResult(metric, it, commonDays.size) }
    }

fun correlationStrength(r: Double): CorrelationStrength {
    val a = abs(r)
    return when {
        a < 0.3 -> CorrelationStrength.WEAK
        a < 0.6 -> CorrelationStrength.MODERATE
        else -> CorrelationStrength.STRONG
    }
}
