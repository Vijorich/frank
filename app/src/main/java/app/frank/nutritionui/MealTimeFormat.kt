package app.frank.nutritionui

import app.frank.nutrition.NutritionFormats
import app.frank.nutrition.defaultTime
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale

internal fun defaultMealType(date: String, zone: ZoneId): String {
    val hour = LocalTime.now(zone).hour
    val today = LocalDate.now(zone).toString()
    if (date != today) return "snack"
    return when (hour) {
        in 4..10 -> "breakfast"
        in 11..15 -> "lunch"
        in 16..20 -> "dinner"
        else -> "snack"
    }
}

/** A row's clock time in its own zone. [is24Hour] is the system 12/24-hour
 *  setting and [locale] supplies the AM/PM text, so a display row and the time
 *  picker beside it agree. Pass `is24Hour = true` for the meal dialog's editable
 *  `HH:mm` seed, which is a stored value rather than a rendered clock. */
internal fun timeOf(
    loggedAtIso: String,
    zone: ZoneId,
    is24Hour: Boolean,
    locale: Locale,
): String =
    runCatching {
        NutritionFormats.formatTime(Instant.parse(loggedAtIso), zone, is24Hour, locale)
    }.getOrElse { defaultTime(zone) }

internal fun formatEpochDay(epochDay: Long?, dateFormat: String?, locale: Locale): String? =
    epochDay?.let {
        NutritionFormats.formatDate(LocalDate.ofEpochDay(it).toString(), dateFormat, locale)
    }
