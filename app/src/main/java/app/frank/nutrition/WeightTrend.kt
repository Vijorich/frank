package app.frank.nutrition

import java.time.ZoneId
import kotlin.math.abs

/** Per-calendar-day averages of [valueOf], keyed by the entry's local date; [range] filters day keys before aggregation. */
internal fun <T> dailyAveragesOf(
    entries: List<T>,
    loggedAt: (T) -> String,
    valueOf: (T) -> Double,
    zone: ZoneId,
    range: ClosedRange<String>? = null,
): List<Pair<String, Double>> {
    val sums = LinkedHashMap<String, Pair<Double, Int>>()
    for (entry in entries) {
        val date = dayKeyOrNull(loggedAt(entry), zone) ?: continue
        if (range != null && date !in range) continue
        val current = sums[date]
        sums[date] = if (current == null) {
            valueOf(entry) to 1
        } else {
            (current.first + valueOf(entry)) to (current.second + 1)
        }
    }
    return sums.entries
        .map { (date, total) -> date to (total.first / total.second) }
        .sortedBy { it.first }
}

fun computeWeightTrend(
    entries: List<WeightEntry>,
    startDate: String,
    endDate: String,
    zone: ZoneId,
    targetWeightG: Double?,
    unit: String,
    texts: NarrativeTexts = NarrativeTexts.English,
    measurements: List<MeasurementEntry> = emptyList(),
    units: DisplayUnits = DisplayUnits("cm", "kg"),
    includeIds: Boolean = false,
    formatDate: (String) -> String = { it },
    includeHeader: Boolean = true,
    // False on screens whose summary card already shows latest/change/7-day average:
    // the narrative then keeps only what the header does not say (14/30-day averages,
    // range, goal). Tool results and the analytics digest keep the full text.
    includeSummary: Boolean = true,
    /** Formats every weight figure the narrative prints, at the decimals weights
     *  carry. The default [machineNumber] keeps tool text ASCII; the analytics
     *  card passes [uiNumber] so digits and the decimal separator follow the app
     *  locale. */
    formatNumber: (Double, Int) -> String = machineNumber,
): String {
    // Range-filtered: latest/change/min/max describe the REQUESTED window, not all
    // history — the header labels these figures with startDate..endDate.
    val days = dailyAveragesOf(
        entries,
        { it.loggedAtIso },
        { it.weightG },
        zone,
        range = startDate..endDate
    )

    if (days.isEmpty()) return texts.weightNone(formatDate(startDate), formatDate(endDate))

    fun fmt(g: Double) = formatNumber(fromGrams(g, unit), 1) + " " + texts.weightUnit(unit)
    fun fmtDelta(g: Double): String {
        // The sign comes from the rounded magnitude, so a delta that rounds to zero
        // prints no sign and never a signed zero.
        val rounded = formatNumber(fromGrams(abs(g), unit), 1)
        val sign = when {
            rounded == "0" -> ""
            g > 0 -> "+"
            g < 0 -> "-"
            else -> ""
        }
        return sign + rounded + " " + texts.weightUnit(unit)
    }

    val first = days.first()
    val last = days.last()
    fun trailing(n: Int): Double? {
        val cutoff = shiftLocalDate(endDate, -(n - 1L))
        val vals = days.filter { it.first >= cutoff }.map { it.second }
        return if (vals.isNotEmpty()) mean(vals) else null
    }

    val avg7 = trailing(7)
    val avg14 = trailing(14)
    val avg30 = trailing(30)

    val minDay = days.minByOrNull { it.second }!!
    val maxDay = days.maxByOrNull { it.second }!!

    val sections = mutableListOf<String>()
    if (includeHeader) {
        sections += texts.weightHeader(formatDate(startDate), formatDate(endDate), days.size)
    }

    if (includeSummary) {
        sections += listOf(
            texts.weightLatest(fmt(last.second), formatDate(last.first)),
            texts.weightChange(
                fmtDelta(last.second - first.second),
                fmt(first.second),
                formatDate(first.first)
            ),
        ).joinToString("\n")
    }

    val movingLines = mutableListOf(texts.movingTitle())
    if (avg7 != null && includeSummary) movingLines += texts.movingLine(7, fmt(avg7))
    if (avg14 != null) movingLines += texts.movingLine(14, fmt(avg14))
    if (avg30 != null) movingLines += texts.movingLine(30, fmt(avg30))
    sections += movingLines.joinToString("\n")

    sections += listOf(
        texts.rangeTitle(),
        texts.minLine(fmt(minDay.second), formatDate(minDay.first)),
        texts.maxLine(fmt(maxDay.second), formatDate(maxDay.first)),
    ).joinToString("\n")

    if (targetWeightG != null && targetWeightG > 0) {
        val delta = last.second - targetWeightG
        val remaining = fromGrams(abs(delta), unit)
        val goalLine: String
        if (remaining == 0.0) {
            goalLine = texts.atTarget(fmt(targetWeightG))
        } else {
            val direction = if (delta > 0) texts.dirLose() else texts.dirGain()
            goalLine = texts.goalDistance(
                formatNumber(remaining, 1),
                texts.weightUnit(unit),
                direction,
                fmt(targetWeightG)
            )
        }
        sections += texts.goalSection(goalLine)
    } else {
        sections += texts.goalTip()
    }

    bodyMetricsSection(
        measurements,
        texts,
        zone,
        units,
        sections,
        includeIds,
        formatNumber = formatNumber,
    )

    return sections.joinToString("\n\n")
}
