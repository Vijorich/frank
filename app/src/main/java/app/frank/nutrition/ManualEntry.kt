package app.frank.nutrition

import app.frank.nutrition.NutritionFormats
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
internal fun manualEntryKey(): String = "manual:" + java.util.UUID.randomUUID()

internal fun logManualWater(repo: NutritionRepository, zone: ZoneId, date: String, amountMl: Int) {
    repo.logWater(
        amountMl,
        parseLocalToIso(date, defaultTime(zone), zone),
        idempotencyKey = manualEntryKey()
    )
}

internal fun logManualMeal(
    repo: NutritionRepository,
    fields: NutritionRepository.MealFields,
    loggedAtIso: String,
): NutritionRepository.LoggedMeal =
    repo.logMeal(fields, loggedAtIso, idempotencyKey = manualEntryKey())
internal fun parseLocalToIso(date: String, time: String, zone: ZoneId): String {
    val d = runCatching { LocalDate.parse(date) }.getOrNull() ?: LocalDate.now(zone)
    val parts = time.trim().split(":")
    val h = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 12
    val m = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0
    return java.time.LocalDateTime.of(d, LocalTime.of(h, m)).atZone(zone).toInstant().toString()
}

/** The formatted wall-clock time of this moment in [zone]; the default for a
 *  manually logged entry whose time the user did not type. */
internal fun defaultTime(zone: ZoneId): String =
    NutritionFormats.formatTime(java.time.Instant.now(), zone)
