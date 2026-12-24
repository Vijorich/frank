package app.frank.nutrition

import java.time.LocalDate
import java.time.ZoneId

object MeasurementStats {

    data class Summary(
        val latest: Double?,
        val latestDay: Long?,
        val deltaWeek: Double?,
        val deltaMonth: Double?,
        val deltaYear: Double?,
        val min: DailyValue?,
        val max: DailyValue?,
        val median: Double?,
        val currentStreak: Int,
        val bestStreak: Int,
        /** Distinct days with a measurement; statistics compare days. */
        val loggedDays: Int,
    )

    fun summary(
        points: List<DailyValue>,
        strength: TrendSmoothStrength,
        todayEpochDay: Long,
        latest: MeasurementEntry?,
        zone: ZoneId,
    ): Summary {
        // One value per day, matching the trend's own daily deduplication.
        val days = points.groupBy { it.day }
            .toSortedMap()
            .map { (day, values) -> DailyValue(day, mean(values.map { it.value })) }
        val loggedDays = days.map { it.day }
        val lowPoint = if (days.size >= 2) WeightStats.minPoint(days) else null
        val highPoint = if (days.size >= 2) WeightStats.maxPoint(days) else null
        val hasRange = lowPoint != null && highPoint != null && lowPoint.value != highPoint.value
        return Summary(
            latest = latest?.value,
            latestDay = latest?.let {
                dayKeyOrNull(it.loggedAtIso, zone)?.let(LocalDate::parse)?.toEpochDay()
            },
            deltaWeek = WeightStats.periodDelta(points, strength, todayEpochDay, 7),
            deltaMonth = WeightStats.periodDelta(points, strength, todayEpochDay, 30),
            deltaYear = WeightStats.periodDelta(points, strength, todayEpochDay, 365),
            min = lowPoint.takeIf { hasRange },
            max = highPoint.takeIf { hasRange },
            // A median needs a middle: with two days it is just their mean.
            median = days.takeIf { it.size >= 3 }
                ?.let { WeightStats.medianValue(it.map { p -> p.value }) },
            currentStreak = WeightStats.currentStreakDays(loggedDays, todayEpochDay),
            bestStreak = WeightStats.bestStreakDays(loggedDays),
            loggedDays = days.size,
        )
    }
}
