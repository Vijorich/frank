package app.frank.healthconnect

import app.frank.nutrition.MeasurementEntry
import app.frank.nutrition.MetricKind
import app.frank.nutrition.dayKeyOrNull
import app.frank.nutrition.maxByLoggedAt
import app.frank.nutrition.shiftLocalDate
import java.time.ZoneId

/** What a rolling window of one metric says: today's latest reading, and the average of
 *  the latest reading of each day that has one. */
internal data class MeasurementWindowFacts(
    val todayValue: Double?,
    val average: Double?,
)

/**
 * The window rule the Health Connect rows read: one reading per day counts (the latest
 * of that day), and the average is over the days that have a reading - a day with three
 * weigh-ins is one day, not three. [days] counts backwards from [today] inclusive.
 *
 * Pure on purpose: the window used to live inside the parameter-row builder, so getting a
 * time zone or a same-day duplicate wrong could only be seen by rendering the screen.
 */
internal fun measurementWindowFacts(
    measurements: List<MeasurementEntry>,
    kind: MetricKind,
    today: String,
    zone: ZoneId,
    days: Int = 7,
): MeasurementWindowFacts {
    val window = generateSequence(today) { shiftLocalDate(it, -1) }.take(days).toSet()
    val byDay = measurements
        .filter { it.metric == kind }
        .mapNotNull { entry -> dayKeyOrNull(entry.loggedAtIso, zone)?.let { day -> day to entry } }
        .filter { (day, _) -> day in window }
        .groupBy({ it.first }, { it.second })
        .mapValues { (_, dayEntries) -> dayEntries.maxByLoggedAt { it.loggedAtIso }!!.value }
    return MeasurementWindowFacts(
        todayValue = byDay[today],
        average = byDay.values.takeIf { it.isNotEmpty() }?.average(),
    )
}
