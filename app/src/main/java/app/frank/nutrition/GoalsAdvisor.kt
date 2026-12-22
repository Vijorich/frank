package app.frank.nutrition

import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

/** What the diary dashboard suggests about the user's saved goals. */
sealed interface GoalsAdvice {
    /** Body weight has drifted [weightChangeKg] from the trend at the moment
     *  the target weight was set, or the goal has run for [weeksSinceSet] weeks —
     *  TDEE has shifted with the weight, the targets are stale. Action: rerun
     *  [GoalSuggestions] against current data. */
    data class Recalibrate(val weightChangeKg: Double, val weeksSinceSet: Int) : GoalsAdvice

    /** An active weight goal with [weeksFlat] weeks of flat TREND (smoothed, so
     *  water swings do not trigger it) while logged intake sits near the target:
     *  metabolic adaptation, not cheating. Action: nudge calories by
     *  [suggestedKcalDelta] (−125 losing / +125 gaining) or add activity. */
    data class Plateau(val weeksFlat: Int, val suggestedKcalDelta: Int) : GoalsAdvice
}

/**
 * Evidence-based goal maintenance triggers.
 *
 *  - Recalibrate after ~5 kg of trend change (TDEE moves with weight) or 4 weeks
 *    on the goal (weekly review cadence used by weight-management programs).
 *  - Plateau only after 3+ FLAT WEEKS ON THE SMOOTHED TREND with intake near the
 *    target on at least 4 of the last 14 days — two flat days are water, not
 *    adaptation. The 100-150 kcal nudge follows the standard clinical step.
 */
object GoalsAdvisor {

    const val RECALC_WEIGHT_CHANGE_KG = 5.0
    const val RECALC_WEEKS = 4
    const val PLATEAU_MIN_WEEKS = 3
    const val PLATEAU_FLAT_KG_PER_WEEK = 0.15
    const val PLATEAU_INTAKE_TOLERANCE = 0.15
    const val PLATEAU_MIN_ADHERENT_DAYS = 4
    const val PLATEAU_KCAL_STEP = 125

    fun evaluate(
        goals: NutritionGoals,
        weight: List<WeightEntry>,
        meals: List<Meal>,
        settings: NutritionSettings,
        zone: ZoneId,
        today: LocalDate,
    ): GoalsAdvice? {
        if (goals.isEmpty) return null
        val setDay = goals.targetSetDateIso?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            ?: return null
        val pace = goals.weeklyWeightChangeKg?.takeIf { it.isFinite() && it != 0.0 } ?: return null
        if (today.isBefore(setDay)) return null

        val strength = TrendSmoothStrength.fromSetting(settings.trendSmoothing)
        val points = TrendSmoothing.weightDailyAverages(weight, zone)
        val trendAtSet = TrendSmoothing.pointAt(points, strength, setDay.toEpochDay().toDouble())
        val trendToday = TrendSmoothing.pointAt(points, strength, today.toEpochDay().toDouble())
        if (trendAtSet == null || trendToday == null) return null

        val daysOnPlan = today.toEpochDay() - setDay.toEpochDay()
        if (daysOnPlan < 7) return null

        val weightChangeKg = (trendToday.value - trendAtSet.value) / GRAMS_PER_KG
        val weeksSinceSet = (daysOnPlan / 7).toInt()

        // Priority: a real trend shift (TDEE moved) outranks the plateau nudge, which
        // outranks the plain 4-week recalibration cadence — each check would otherwise
        // permanently shadow the ones below it.
        if (abs(weightChangeKg) >= RECALC_WEIGHT_CHANGE_KG) {
            return GoalsAdvice.Recalibrate(weightChangeKg, weeksSinceSet)
        }

        // Plateau: flat smoothed trend over the last 3 weeks WITH near-target intake.
        val trendThreeWeeksAgo =
            TrendSmoothing.pointAt(points, strength, today.minusWeeks(3).toEpochDay().toDouble())
        if (trendThreeWeeksAgo != null && weeksSinceSet >= PLATEAU_MIN_WEEKS) {
            val threeWeekDeltaKg = (trendToday.value - trendThreeWeeksAgo.value) / GRAMS_PER_KG
            val weeklyKg = threeWeekDeltaKg / 3.0
            if (abs(weeklyKg) < PLATEAU_FLAT_KG_PER_WEEK && intakeNearTarget(
                    meals,
                    goals,
                    zone,
                    today
                )
            ) {
                val delta = if (pace < 0) -PLATEAU_KCAL_STEP else PLATEAU_KCAL_STEP
                return GoalsAdvice.Plateau(
                    weeksFlat = PLATEAU_MIN_WEEKS,
                    suggestedKcalDelta = delta
                )
            }
        }

        if (weeksSinceSet >= RECALC_WEEKS) {
            return GoalsAdvice.Recalibrate(weightChangeKg, weeksSinceSet)
        }
        return null
    }

    /** ≥4 of the last 14 days logged within ±15% of the calorie target: the plan
     *  is being followed closely enough that flat trend means adaptation. */
    private fun intakeNearTarget(
        meals: List<Meal>,
        goals: NutritionGoals,
        zone: ZoneId,
        today: LocalDate
    ): Boolean {
        val target = goals.dailyCalories?.takeIf { it > 0 } ?: return false
        val byDay = groupByDayKey(meals, zone, zoneOf = { it.logZone(zone) }) { it.loggedAtIso }
        var adherent = 0
        for (offset in 0 until 14) {
            val date = today.minusDays(offset.toLong()).toString()
            val dayMeals = byDay[date] ?: continue
            if (dayMeals.none { it.calories != null }) continue
            val kcal = dayMeals.sumOf { it.calories ?: 0.0 }
            if (abs(kcal - target) <= target * PLATEAU_INTAKE_TOLERANCE) adherent++
        }
        return adherent >= PLATEAU_MIN_ADHERENT_DAYS
    }
}
