package app.frank.nutrition

import java.time.LocalDate
import java.time.temporal.ChronoUnit

object TargetPace {

    fun deriveWeeklyPaceKg(
        targetGrams: Double?,
        trendGramsToday: Double?,
        today: LocalDate,
        targetDate: LocalDate?,
    ): Double? {
        if (targetGrams == null || trendGramsToday == null || targetDate == null) return null
        val days = ChronoUnit.DAYS.between(today, targetDate)
        if (days <= 0) return null
        val pace = (targetGrams - trendGramsToday) / GRAMS_PER_KG / days.toDouble() * 7.0
        return pace.takeIf { it.isFinite() }
    }
}