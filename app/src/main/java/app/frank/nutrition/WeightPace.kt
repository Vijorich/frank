package app.frank.nutrition

import app.frank.health.GoalDirection
import kotlin.math.abs

object WeightPace {

    /** Energy density of body fat (Wishnofsky's 3500 kcal/lb). One constant for
     *  goal suggestions, analytics and forecasts — never a second value. */
    const val KCAL_PER_KG_PER_WEEK = 7700.0

    const val MIN_WEEKLY_KG = 0.1f
    const val MAX_WEEKLY_KG = 1.0f

    /** Under-18s must not run aggressive unsupervised deficits (growth needs). */
    const val MAX_WEEKLY_KG_MINOR = 0.5f

    fun maxWeeklyKg(age: Int?): Float =
        if (age != null && age < 18) MAX_WEEKLY_KG_MINOR else MAX_WEEKLY_KG

    fun defaultMagnitude(direction: GoalDirection?): Float = when (direction) {
        GoalDirection.LOSE -> 0.5f
        GoalDirection.GAIN -> 0.25f
        else -> 0.5f
    }

    fun defaultWeeklyChange(direction: GoalDirection?): Double = when (direction) {
        GoalDirection.LOSE -> -0.5
        GoalDirection.GAIN -> 0.25
        else -> 0.0
    }

    fun calorieDeltaPerDay(weeklyKg: Double): Double = weeklyKg * KCAL_PER_KG_PER_WEEK / 7.0

    fun signed(magnitudeKg: Float, direction: GoalDirection?): Double? = when (direction) {
        GoalDirection.LOSE -> -magnitudeKg.toDouble()
        GoalDirection.GAIN -> magnitudeKg.toDouble()
        else -> null
    }

    fun magnitude(weeklyKg: Double?, maxKg: Float = MAX_WEEKLY_KG): Float =
        weeklyKg?.let { abs(it).toFloat().coerceIn(MIN_WEEKLY_KG, maxKg) } ?: MIN_WEEKLY_KG
}
