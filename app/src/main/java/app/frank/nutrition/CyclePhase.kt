package app.frank.nutrition

/** Menstrual-cycle phase estimation from period-start dates imported from
 *  Health Connect (opt-in). Approximate by design: no ovulation tracking —
 *  ovulation is placed at cycle length − 14 so the luteal phase keeps the
 *  textbook ~14 days, with a 2-day ovulatory window ending on the estimated
 *  ovulation day. The cycle length comes from the user's own recent gaps
 *  (median, clamped to the 21–45 day clinical range, 28 when unknown).
 *
 *  The point is context, not medicine: in the luteal phase a stalled or up-
 *  ticking scale is usually water retention, and appetite runs genuinely
 *  higher — exactly the week where "you gained, cut harder" is the wrong
 *  coaching. */
object CyclePhase {

    const val DEFAULT_CYCLE_DAYS = 28
    const val MIN_CYCLE_DAYS = 21
    const val MAX_CYCLE_DAYS = 45
    private const val MAX_GAPS = 6
    private const val MENSTRUAL_DAYS = 5
    private const val LUTEAL_DAYS = 14

    enum class Phase { MENSTRUAL, FOLLICULAR, OVULATORY, LUTEAL }

    data class CycleInfo(
        val dayOfCycle: Int,
        val phase: Phase,
        val averageCycleDays: Int,
        /** The most recent flow entry ("YYYY-MM-DD|level") when the opt-in flow
         *  log has one near today; null otherwise. */
        val recentFlow: String? = null,
    )

    /** Phase on [todayIso] (YYYY-MM-DD) given ascending period-start dates.
     *  Null when no start date falls on/before today. [flowLog] carries the
     *  optional recent flow entries ("YYYY-MM-DD|light|medium|heavy") from the
     *  same opt-in Health Connect context. */
    fun info(periodStarts: List<String>, todayIso: String, flowLog: List<String> = emptyList()): CycleInfo? {
        val starts = periodStarts
            .filter { it <= todayIso }
            .sorted()
        val last = starts.lastOrNull() ?: return null
        val day = (dateDiffDays(last, todayIso) + 1L).toInt().coerceAtLeast(1)
        val cycle = averageCycleDays(starts)
        val ovulationDay = cycle - LUTEAL_DAYS
        val phase = when {
            day <= MENSTRUAL_DAYS -> Phase.MENSTRUAL
            day <= ovulationDay - 2 -> Phase.FOLLICULAR
            day <= ovulationDay -> Phase.OVULATORY
            day <= cycle -> Phase.LUTEAL
            else -> Phase.MENSTRUAL // overdue: treat as a new late cycle starting
        }
        val recentFlow = flowLog
            .filter { it.substringBefore('|') <= todayIso }
            .maxByOrNull { it.substringBefore('|') }
        return CycleInfo(dayOfCycle = day, phase = phase, averageCycleDays = cycle, recentFlow = recentFlow)
    }

    /** Median gap between the recent starts, clamped to the clinical range. */
    fun averageCycleDays(sortedStarts: List<String>): Int {
        val gaps = sortedStarts
            .zipWithNext { a, b -> dateDiffDays(a, b) }
            .filter { it > 0 }
            .takeLast(MAX_GAPS)
            .map { it.toDouble() }
        val median = WeightStats.medianValue(gaps) ?: DEFAULT_CYCLE_DAYS.toDouble()
        return median.toInt().coerceIn(MIN_CYCLE_DAYS, MAX_CYCLE_DAYS)
    }
}
