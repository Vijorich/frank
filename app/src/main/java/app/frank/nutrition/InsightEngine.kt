package app.frank.nutrition

import java.time.LocalDate
import kotlin.math.roundToLong

/** Deterministic, local trend/anomaly detection over data the app already
 *  stores. The engine emits FACTS (numbers, directions, band changes) in
 *  English for the coach prompt — interpretation stays with the LLM, which is
 *  why the lines never say what to do.
 *
 *  AGENT-FACING: do not render these lines as ordinary user copy. The only
 *  allowed UI surface is the exact-prompt preview, which intentionally shows
 *  the English text the model receives. User-facing analytics use
 *  `NarrativeTexts`, not this engine.
 *
 *  A few lines deliberately carry a
 *  standard physiological framing (a sodium/water context for fast weight
 *  swings, luteal-phase expectations) — those are properties of the data, not
 *  coaching advice.
 *
 *  Every gate below is deliberately conservative: a false "you are losing
 *  muscle" or "this is just water" is worse for trust than a missing line,
 *  so sparse or contradictory data produces nothing. */
object InsightEngine {

    const val MAX_LINES = 6

    private const val PACE_MIN_ABS_KG_WEEK = 0.05
    private const val DIVERGENCE_MIN_WEIGHT_LOSS_KG = -1.0
    private const val DIVERGENCE_WAIST_TOLERANCE_MM = -5.0
    private const val DIVERGENCE_MAX_WAIST_LAG_DAYS = 7L
    private const val VISCERAL_CHANGE_LEVELS = 2.0
    private const val SLEEP_DEBT_MIN_MINUTES = 180L
    private const val SLEEP_DEBT_MIN_NIGHTS = 5
    private const val WATER_JUMP_GRAMS = 1000.0
    private const val WATER_JUMP_MAX_AGE_DAYS = 3L
    private const val COMPOSITION_MIN_WEIGHT_CHANGE_KG = 0.5
    private const val SPLIT_MIN_KCAL_DIFFERENCE = 100.0

    data class InsightInputs(
        val weightGramsByDay: List<DailyPoint> = emptyList(),
        val intakeKcalByDay: List<DailyPoint> = emptyList(),
        val bodyFatPermilleByDay: List<DailyPoint> = emptyList(),
        val waistMmByDay: List<DailyPoint> = emptyList(),
        val visceralLevelByDay: List<DailyPoint> = emptyList(),
        val restingHrByDay: List<DailyPoint> = emptyList(),
        val sleepMinutesByDay: List<DailyPoint> = emptyList(),
        val goals: NutritionGoals? = null,
        /** Trailing-7-day averages feeding the plateau explainer, computed only
         *  over days where the nutrient was actually logged. */
        val sodiumAvgMg: Double? = null,
        val waterAvgMl: Double? = null,
        val cycle: CyclePhase.CycleInfo? = null,
        val units: DisplayUnits = DisplayUnits("cm", "kg"),
        /** The day the inputs were assembled for; empty disables freshness
         *  wording (tests can pin absolute dates instead). */
        val todayIso: String = "",
    )

    fun compute(inputs: InsightInputs): List<String> {
        val adaptive = EnergyExpenditure.estimateAdaptive(
            inputs.weightGramsByDay,
            inputs.intakeKcalByDay,
        )
        val lines = mutableListOf<String>()
        paceLine(adaptive, inputs.goals, inputs.units, inputs.todayIso)?.let { lines += it }
        compositionLine(inputs)?.let { lines += it }
        waistDivergenceLine(inputs)?.let { lines += it }
        rhrLine(inputs)?.let { lines += it }
        sleepDebtLine(inputs)?.let { lines += it }
        sleepIntakeLine(inputs)?.let { lines += it }
        visceralLine(inputs)?.let { lines += it }
        waterSwingLine(inputs)?.let { lines += it }
        cycleLine(inputs.cycle)?.let { lines += it }
        return lines.take(MAX_LINES)
    }

    private fun weightText(kg: Double, units: DisplayUnits): String =
        nf(fromGrams(kg * GRAMS_PER_KG, units.weight)) + " " + units.weight

    private fun signedWeightText(kg: Double, units: DisplayUnits): String {
        val sign = if (kg > 0) "+" else ""
        return sign + weightText(kg, units)
    }

    /** "the last N days" while the window is current, "the N days ending
     *  <date>" once the data behind it has gone stale. */
    private fun periodText(endDate: String, days: Int, todayIso: String): String =
        if (todayIso.isEmpty() || endDate >= shiftLocalDate(todayIso, -2L)) {
            "the last $days days"
        } else {
            "the $days days ending $endDate"
        }

    private fun paceLine(
        adaptive: EnergyExpenditure.AdaptiveEstimate?,
        goals: NutritionGoals?,
        units: DisplayUnits,
        todayIso: String,
    ): String? {
        val estimate = adaptive ?: return null
        val weekly = estimate.weeklyWeightChangeKg
        if (kotlin.math.abs(weekly) < PACE_MIN_ABS_KG_WEEK) return null
        val target = goals?.weeklyWeightChangeKg
        val tail = if (target != null && target != 0.0) {
            "; target pace " + signedWeightText(target, units) + "/week"
        } else {
            ""
        }
        return "Weight trend: " + signedWeightText(weekly, units) +
            "/week over " + periodText(estimate.endDate, 28, todayIso) + " (" +
            estimate.intakeDays + " logged-intake days" + tail + ")"
    }

    private fun compositionLine(inputs: InsightInputs): String? {
        val change = CompositionTrends.compositionChange(
            inputs.weightGramsByDay,
            inputs.bodyFatPermilleByDay,
        ) ?: return null
        val fat = change.fatDeltaKg ?: return null
        val lean = change.leanDeltaKg ?: return null
        if (kotlin.math.abs(change.weightDeltaKg) < COMPOSITION_MIN_WEIGHT_CHANGE_KG) return null
        val share = change.leanShareOfLoss?.let { " (" + nf(it * 100) + "% of the loss was lean)" }
            ?: ""
        return "Body composition over " + periodText(change.endDate, change.windowDays, inputs.todayIso) +
            ": weight " + signedWeightText(change.weightDeltaKg, inputs.units) +
            ", fat " + signedWeightText(fat, inputs.units) +
            ", lean " + signedWeightText(lean, inputs.units) + share
    }

    private fun windowDeltaKg(points: List<DailyPoint>, days: Int): Double? {
        if (points.size < 2) return null
        val end = points.maxOf { it.date }
        val start = shiftLocalDate(end, -(days - 1L))
        val first = points.firstOrNull { it.date >= start } ?: return null
        val last = points.last()
        if (first.date == last.date) return null
        return (last.value - first.value) / GRAMS_PER_KG
    }

    private fun waistDivergenceLine(inputs: InsightInputs): String? {
        val weightsEnd = inputs.weightGramsByDay.maxOfOrNull { it.date } ?: return null
        val waistEnd = inputs.waistMmByDay.maxOfOrNull { it.date } ?: return null
        // Both series must describe the same period: a waist log that stopped
        // weeks ago cannot contradict a recent weight trend.
        if (waistEnd < shiftLocalDate(weightsEnd, -DIVERGENCE_MAX_WAIST_LAG_DAYS)) return null
        val weightDelta = windowDeltaKg(inputs.weightGramsByDay, 28) ?: return null
        if (weightDelta > DIVERGENCE_MIN_WEIGHT_LOSS_KG) return null
        val waistDelta = windowDeltaMm(inputs.waistMmByDay, 28) ?: return null
        if (waistDelta < DIVERGENCE_WAIST_TOLERANCE_MM) return null
        return "Weight is down " + signedWeightText(weightDelta, inputs.units) +
            " over " + periodText(weightsEnd, 28, inputs.todayIso) +
            " but the waist is not shrinking (" +
            signedMmText(waistDelta, inputs.units) + "); the loss may not be fat."
    }

    private fun windowDeltaMm(points: List<DailyPoint>, days: Int): Double? {
        if (points.size < 2) return null
        val end = points.maxOf { it.date }
        val start = shiftLocalDate(end, -(days - 1L))
        val first = points.firstOrNull { it.date >= start } ?: return null
        val last = points.last()
        if (first.date == last.date) return null
        return last.value - first.value
    }

    private fun signedMmText(mm: Double, units: DisplayUnits): String {
        val value = if (units.length == "in") mm / 25.4 else mm / 10.0
        val sign = if (value > 0) "+" else ""
        return sign + nf(roundTo(value, 1)) + " " + units.length
    }

    private fun rhrLine(inputs: InsightInputs): String? {
        val sustained = WellnessSignals.rhrSustainedDeviation(inputs.restingHrByDay) ?: return null
        val deviation = sustained.recentMedianBpm - sustained.baselineMedianBpm
        if (deviation < WellnessSignals.RHR_DEVIATION_THRESHOLD) return null
        return "Resting HR " + nf(roundTo(sustained.recentMedianBpm, 0)) + " bpm (median of the last " +
            WellnessSignals.RHR_RECENT_DAYS + " days) vs " + sustained.baselineDays + "-day baseline " +
            nf(roundTo(sustained.baselineMedianBpm, 0)) + " bpm (" +
            (if (deviation > 0) "+" else "") + nf(roundTo(deviation, 0)) + ")."
    }

    private fun sleepDebtLine(inputs: InsightInputs): String? {
        val stats = WellnessSignals.sleepStats(inputs.sleepMinutesByDay) ?: return null
        if (stats.nights < SLEEP_DEBT_MIN_NIGHTS) return null
        if (stats.debtMinutes < SLEEP_DEBT_MIN_MINUTES) return null
        return "Sleep: avg " + formatHours(stats.avgMinutes) + " over the last ${stats.nights} " +
            "nights, " + formatHours(stats.debtMinutes.toDouble()) +
            " below the 7 h/night minimum."
    }

    private fun formatHours(minutes: Double): String {
        val total = minutes.roundToLong()
        val h = total / 60
        val m = total % 60
        return if (m == 0L) "${h} h" else "${h} h ${m} min"
    }

    private fun sleepIntakeLine(inputs: InsightInputs): String? {
        val split = WellnessSignals.sleepIntakeSplit(
            inputs.sleepMinutesByDay,
            inputs.intakeKcalByDay,
        ) ?: return null
        if (kotlin.math.abs(split.shortSleepAvgKcal - split.adequateSleepAvgKcal) <
            SPLIT_MIN_KCAL_DIFFERENCE
        ) {
            return null
        }
        return "Days after <6 h sleep: avg " + nf(roundTo(split.shortSleepAvgKcal, 0)) + " kcal (n=" +
            split.shortSleepDays + "); days after >=7 h: " +
            nf(roundTo(split.adequateSleepAvgKcal, 0)) + " kcal (n=" + split.adequateSleepDays + ")."
    }

    private fun visceralLine(inputs: InsightInputs): String? {
        if (inputs.visceralLevelByDay.isEmpty()) return null
        val latest = inputs.visceralLevelByDay.last()
        val windowStart = shiftLocalDate(latest.date, -27L)
        val before = inputs.visceralLevelByDay
            .filter { it.date < latest.date && it.date >= windowStart }
            .minByOrNull { it.date }
            ?: return null
        val delta = latest.value - before.value
        val band = BodyIndexes.visceralBand(latest.value) ?: return null
        val bandChanged = BodyIndexes.visceralBand(before.value) != band
        if (kotlin.math.abs(delta) < VISCERAL_CHANGE_LEVELS && !bandChanged) return null
        val bandWord = when (band) {
            BodyIndexes.VisceralBand.HEALTHY -> "healthy band (1-9)"
            BodyIndexes.VisceralBand.ELEVATED -> "elevated band (10-14)"
            BodyIndexes.VisceralBand.HIGH -> "high band (15+)"
        }
        val spanDays = LocalDate.parse(latest.date).toEpochDay() -
            LocalDate.parse(before.date).toEpochDay()
        val direction = if (delta > 0) "up" else "down"
        return "Visceral level " + nf(latest.value) + " (" + direction + " from " +
            nf(before.value) + " over the last $spanDays days): " + bandWord + "."
    }

    private fun waterSwingLine(inputs: InsightInputs): String? {
        val weights = inputs.weightGramsByDay
        if (weights.size < 4) return null
        val latest = weights.last()
        // The plateau explainer describes what just happened on the scale, not
        // an old jump the user has already lived through.
        if (inputs.todayIso.isNotEmpty() &&
            latest.date < shiftLocalDate(inputs.todayIso, -WATER_JUMP_MAX_AGE_DAYS)
        ) {
            return null
        }
        val previous = weights.filter { it.date < latest.date }.takeLast(7)
        if (previous.isEmpty()) return null
        val prevAvg = previous.map { it.value }.average()
        val jump = latest.value - prevAvg
        if (jump < WATER_JUMP_GRAMS) return null
        val sodiumHigh = inputs.goals?.dailySodiumMg?.let { goal ->
            inputs.sodiumAvgMg?.let { it > goal }
        } ?: false
        val waterLow = inputs.goals?.dailyWaterMl?.let { goal ->
            inputs.waterAvgMl?.let { it < goal * 0.7 }
        } ?: false
        if (!sodiumHigh && !waterLow) return null
        val cause = when {
            sodiumHigh && waterLow -> "sodium is above the limit and water is low"
            sodiumHigh -> "sodium runs above the limit"
            else -> "water intake is low"
        }
        return "Daily weight jumped to " + weightText(latest.value / GRAMS_PER_KG, inputs.units) +
            " (average of the previous " + previous.size + " weigh-ins " +
            weightText(prevAvg / GRAMS_PER_KG, inputs.units) + "); with " +
            cause + " a swing this fast is water retention, not fat."
    }

    private fun cycleLine(cycle: CyclePhase.CycleInfo?): String? {
        val info = cycle ?: return null
        if (info.phase != CyclePhase.Phase.LUTEAL && info.phase != CyclePhase.Phase.MENSTRUAL) {
            return null
        }
        val phaseWord = when (info.phase) {
            CyclePhase.Phase.MENSTRUAL -> "menstrual"
            CyclePhase.Phase.FOLLICULAR -> "follicular"
            CyclePhase.Phase.OVULATORY -> "ovulatory"
            CyclePhase.Phase.LUTEAL -> "luteal"
        }
        return "Cycle day ${info.dayOfCycle} of ~${info.averageCycleDays} ($phaseWord phase): " +
            if (info.phase == CyclePhase.Phase.LUTEAL) {
                "water retention and higher appetite are typical this week."
            } else {
                "weight fluctuations are common now."
            } +
            // The opt-in flow log grounds the estimate in what the user's
            // tracker actually recorded: a heavy flow today beats a guessed
            // phase for hydration coaching.
            (info.recentFlow?.let { " Recent flow: ${it.substringAfter('|')} on ${it.substringBefore('|')}." } ?: "")
    }
}
