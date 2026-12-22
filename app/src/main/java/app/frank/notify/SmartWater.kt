package app.frank.notify

import kotlin.math.ceil

fun smartWaterHours(goalMl: Int?, wakeHour: Int, sleepHour: Int): List<Int> {
    val slots = ceil((goalMl ?: 2000) / 250.0).toInt().coerceAtMost(SMART_WATER_MAX_SLOTS)
    if (slots <= 0) return emptyList()
    val first = wakeHour + 1
    val last = sleepHour - 1
    if (last < first) return emptyList()
    val size = last - first + 1
    if (slots >= size) return (first..last).toList()
    if (slots == 1) return listOf(first + (last - first) / 2)
    return (0 until slots)
        .map { i -> first + i * (last - first) / (slots - 1) }
        .distinct()
        .sorted()
}

const val SMART_WATER_MAX_SLOTS = 8

/** Hours the manual picker offers. Smart mode may schedule outside this range (an
 *  early wake hour), so leaving smart mode trims the persisted hours back into it —
 *  otherwise an orphan alarm keeps firing with no chip to deselect it. */
val MANUAL_WATER_HOUR_RANGE = 8..22

/** The store's default water hours (single source of truth for the ifEmpty fallbacks). */
val DEFAULT_WATER_HOURS = listOf(10, 14, 17, 20)
