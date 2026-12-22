package app.frank.nutrition

import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.ceil

object GoalPace {

    const val HEALTHY_MAX_WEEKLY_KG = WeightPace.MAX_WEEKLY_KG

    fun sliderMaxKg(derivedPaceKg: Double?, baseMaxKg: Float = HEALTHY_MAX_WEEKLY_KG): Float {
        val derived = derivedPaceKg?.takeIf { it.isFinite() }?.let(::abs) ?: 0.0
        val max = derived.coerceAtLeast(baseMaxKg.toDouble())
        return (ceil(max * 20.0) / 20.0).toFloat()
    }

    fun clampMagnitude(magnitudeKg: Float, maxKg: Float): Float =
        magnitudeKg.coerceIn(WeightPace.MIN_WEEKLY_KG, maxKg)

    fun isRisky(paceKg: Double?, maxKg: Float = HEALTHY_MAX_WEEKLY_KG): Boolean =
        paceKg != null && paceKg.isFinite() && abs(paceKg) > maxKg

    fun estimateTargetDate(
        trendGramsToday: Double?,
        targetGrams: Double?,
        signedWeeklyPaceKg: Double?,
        today: LocalDate,
    ): LocalDate? {
        if (trendGramsToday == null || targetGrams == null) return null
        val pace = signedWeeklyPaceKg?.takeIf { it.isFinite() } ?: return null
        val gapKg = (targetGrams - trendGramsToday) / GRAMS_PER_KG
        if (gapKg == 0.0) return today
        if (pace == 0.0 || gapKg * pace < 0.0) return null
        val days = gapKg / pace * 7.0
        if (!days.isFinite() || days <= 0.0) return null
        return today.plusDays(ceil(days).toLong())
    }
}

