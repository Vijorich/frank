package app.frank.nutrition

import java.time.LocalDate

/** Value-position analysis for the zone strip tap: the ℹ icon explains the
 *  metric (static reference), the strip analyzes where tonight's/latest
 *  reading sits and which way the week is moving. Facts only — the same
 *  discipline as InsightEngine: distances and directions, no interpretation. */
object ZoneAnalysis {

    enum class TrendDirection { TOWARD_RANGE, AWAY_FROM_RANGE }

    /** Where [current] sits relative to [zone]. A one-sided zone (high edge is
     *  the axis end, not a real bound — the hip/WHR strip) reports the margin
     *  to its only bound instead of "inside a range". */
    data class Position(
        val belowLowerBy: Double?,
        val aboveUpperBy: Double?,
        val marginInsideBy: Double?,
        val upperUnbounded: Boolean,
    )

    fun position(zone: Zone, current: Double, upperUnbounded: Boolean): Position = when {
        current < zone.low ->
            Position(zone.low - current, null, null, upperUnbounded)

        current > zone.high && !upperUnbounded ->
            Position(null, current - zone.high, null, false)

        else -> {
            val margin = if (upperUnbounded) current - zone.low
            else minOf(current - zone.low, zone.high - current)
            Position(null, null, margin, upperUnbounded)
        }
    }

    /** Which way a non-zero week delta moves the reading relative to the band.
     *  Inside the band the direction is noise, so it stays unclaimed. */
    fun trendDirection(status: ZoneStatus, weekDelta: Double?): TrendDirection? {
        if (weekDelta == null || weekDelta == 0.0) return null
        return when (status) {
            ZoneStatus.BELOW -> if (weekDelta > 0.0) TrendDirection.TOWARD_RANGE else TrendDirection.AWAY_FROM_RANGE
            ZoneStatus.IN -> null
            else -> if (weekDelta < 0.0) TrendDirection.TOWARD_RANGE else TrendDirection.AWAY_FROM_RANGE
        }
    }

    /** Change of the latest daily value vs the last daily value at least a
     *  week older; null when the series does not span 7 days. Inputs are
     *  (date, canonical value) pairs in ascending date order. */
    fun weekDelta(daily: List<Pair<String, Double>>): Double? {
        if (daily.isEmpty()) return null
        val lastDay = runCatching { LocalDate.parse(daily.last().first) }.getOrNull() ?: return null
        val cutoff = lastDay.minusDays(7)
        val prior = daily.lastOrNull { pair ->
            runCatching { LocalDate.parse(pair.first) }.getOrNull()?.let { it <= cutoff } == true
        } ?: return null
        return daily.last().second - prior.second
    }
}
