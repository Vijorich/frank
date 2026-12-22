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
    )

    fun summary(
        points: List<DailyValue>,
        strength: TrendSmoothStrength,
        todayEpochDay: Long,
        latest: MeasurementEntry?,
        zone: ZoneId,
    ): Summary {
        val loggedDays = points.map { it.day }
        return Summary(
            latest = latest?.value,
            latestDay = latest?.let {
                dayKeyOrNull(it.loggedAtIso, zone)?.let(LocalDate::parse)?.toEpochDay()
            },
            deltaWeek = WeightStats.periodDelta(points, strength, todayEpochDay, 7),
            deltaMonth = WeightStats.periodDelta(points, strength, todayEpochDay, 30),
            deltaYear = WeightStats.periodDelta(points, strength, todayEpochDay, 365),
            min = WeightStats.minPoint(points),
            max = WeightStats.maxPoint(points),
            median = WeightStats.medianValue(points.map { it.value }),
            currentStreak = WeightStats.currentStreakDays(loggedDays, todayEpochDay),
            bestStreak = WeightStats.bestStreakDays(loggedDays),
        )
    }
}
