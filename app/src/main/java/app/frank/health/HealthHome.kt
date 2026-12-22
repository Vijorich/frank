package app.frank.health

import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/** Time-of-day bucket for the hub greeting: morning 05:00-11:59, afternoon
 *  12:00-16:59, evening 17:00-04:59 in the diary zone. */
enum class GreetingPeriod { MORNING, AFTERNOON, EVENING }

fun greetingPeriodAt(hour: Int): GreetingPeriod = when (hour) {
    in 5..11 -> GreetingPeriod.MORNING
    in 12..16 -> GreetingPeriod.AFTERNOON
    else -> GreetingPeriod.EVENING
}

fun greetingPeriodAt(instant: Instant, zone: ZoneId): GreetingPeriod =
    greetingPeriodAt(instant.atZone(zone).hour)

/** The profile name a greeting may address; null when blank so the hub renders
 *  no greeting row at all. */
fun greetingNameOrNull(name: String): String? = name.trim().takeIf { it.isNotEmpty() }

/** Milliseconds from [instant] to the next greeting period boundary in [zone].
 *  Aligned to the zone's wall clock so a DST shift lands on 05:00/12:00/17:00
 *  local time, not on a fixed offset. */
fun millisUntilNextGreetingBoundary(instant: Instant, zone: ZoneId): Long {
    val local = instant.atZone(zone)
    val boundary = when (local.hour) {
        in 5..11 -> local.toLocalDate().atTime(12, 0).atZone(zone)
        in 12..16 -> local.toLocalDate().atTime(17, 0).atZone(zone)
        else -> {
            val date = if (local.hour >= 17) local.toLocalDate().plusDays(1) else local.toLocalDate()
            date.atTime(5, 0).atZone(zone)
        }
    }
    return Duration.between(instant, boundary.toInstant()).toMillis().coerceAtLeast(1L)
}
