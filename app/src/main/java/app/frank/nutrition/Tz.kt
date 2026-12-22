package app.frank.nutrition

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

fun isValidTimeZone(tz: String): Boolean = runCatching { ZoneId.of(tz) }.isSuccess

fun resolveZone(tz: String?): ZoneId =
    if (tz != null) runCatching { ZoneId.of(tz) }.getOrDefault(ZoneId.systemDefault())
    else ZoneId.systemDefault()

fun dateInTz(instant: Instant, zone: ZoneId): String =
    instant.atZone(zone).toLocalDate().toString()

fun dayKeyOrNull(iso: String?, zone: ZoneId): String? {
    if (iso.isNullOrBlank()) return null
    val instant = parseInstantOrNull(iso) ?: return null
    return dateInTz(instant, zone)
}

fun dayKeyWithinRange(iso: String?, zone: ZoneId, start: String, end: String): Boolean =
    dayKeyOrNull(iso, zone)?.let { it in start..end } == true

/** A stored zone id, or null when it is absent, blank or unparseable (a corrupt value
 *  falls back to the caller's current zone instead of dropping the row's day key). */
fun zoneIdOrNull(id: String?): ZoneId? =
    id?.takeIf { it.isNotBlank() }?.let { runCatching { ZoneId.of(it) }.getOrNull() }

/** The zone a meal's diary day is read in: the profile zone stamped at log time
 *  ([Meal.zoneId]), or [currentZone] when the row carries no zone. Meals only —
 *  water, weight and measurements keep using [currentZone]. */
fun Meal.logZone(currentZone: ZoneId): ZoneId = zoneIdOrNull(zoneId) ?: currentZone

/** The diary day of a meal, pinned to its log-time zone. Every meal day-key read must
 *  go through this (not [dayKeyOrNull]) or a profile-zone change re-buckets history.
 *  A meal's wall-clock read follows the same rule — format the timestamp in
 *  [logZone], not the profile zone — so a row's time agrees with the day it sits
 *  under and re-saving an edit round-trips its instant. */
fun Meal.diaryDayKey(currentZone: ZoneId): String? =
    dayKeyOrNull(loggedAtIso, logZone(currentZone))

/** [Meal.diaryDayKey] against an inclusive YYYY-MM-DD range. */
fun Meal.isInDiaryDayRange(currentZone: ZoneId, start: String, end: String): Boolean =
    diaryDayKey(currentZone)?.let { it in start..end } == true

/** Groups rows by day key. [zoneOf] lets a caller bucket each row by its OWN zone
 *  (meals store the zone they were logged in); returning null means "use [zone]",
 *  which is the case for every other table. */
fun <T> groupByDayKey(
    rows: List<T>,
    zone: ZoneId,
    zoneOf: (T) -> ZoneId? = { null },
    keyOf: (T) -> String?,
): Map<String, List<T>> =
    rows.mapNotNull { r -> dayKeyOrNull(keyOf(r), zoneOf(r) ?: zone)?.let { it to r } }
        .groupBy({ it.first }, { it.second })
        .toSortedMap()

fun todayInTz(zone: ZoneId): String = LocalDate.now(zone).toString()

fun hourInTz(instant: Instant, zone: ZoneId): Int = instant.atZone(zone).hour

fun formatLocalDateTime(instant: Instant, zone: ZoneId): String =
    instant.atZone(zone).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))

fun dateDiffDays(start: String, end: String): Long =
    ChronoUnit.DAYS.between(LocalDate.parse(start), LocalDate.parse(end))

fun shiftLocalDate(date: String, days: Long): String =
    LocalDate.parse(date).plusDays(days).toString()

private val BARE_DATE_RE = Regex("^(\\d{4})-(\\d{2})-(\\d{2})$")
private val LOCAL_DATETIME_RE =
    Regex("^(\\d{4})-(\\d{2})-(\\d{2})[T ](\\d{2}):(\\d{2})(?::(\\d{2}))?(?:\\.\\d+)?$")
private val OFFSET_DATETIME_RE =
    Regex("^(\\d{4})-(\\d{2})-(\\d{2})T(\\d{2}):(\\d{2})(?::(\\d{2}))?(?:\\.\\d+)?(Z|[+-]\\d{2}:?\\d{2})$")

internal fun isRealCalendarDate(y: Int, mo: Int, d: Int): Boolean = runCatching {
    val ld = LocalDate.of(y, mo, d)
    ld.year == y && ld.monthValue == mo && ld.dayOfMonth == d
}.getOrDefault(false)

enum class LoggedAtFailure {
    MISSING, BARE_DATE_NOT_A_CALENDAR_DATE, LOCAL_TIME_DOES_NOT_EXIST,
    OFFSET_DATE_NOT_A_CALENDAR_DATE, UNRECOGNIZED_FORMAT, UNPARSEABLE,
}

data class ParsedLoggedAt(
    val instant: Instant,
    val fromBareDate: Boolean,
    val usedProfileTimezone: Boolean,
    val localDate: String?,
)

class LoggedAtException(val failure: LoggedAtFailure) :
    Exception("logged_at is invalid: $failure")

fun parseLoggedAt(raw: String?, zone: ZoneId): Result<ParsedLoggedAt> {
    if (raw.isNullOrBlank()) return Result.failure(LoggedAtException(LoggedAtFailure.MISSING))
    val text = raw.trim()

    BARE_DATE_RE.matchEntire(text)?.let { m ->
        val g = m.groupValues
        val y = g[1].toInt()
        val mo = g[2].toInt()
        val d = g[3].toInt()
        if (!isRealCalendarDate(y, mo, d)) {
            return Result.failure(LoggedAtException(LoggedAtFailure.BARE_DATE_NOT_A_CALENDAR_DATE))
        }
        val instant = LocalDateTime.of(y, mo, d, 12, 0).atZone(zone).toInstant()
        return Result.success(
            ParsedLoggedAt(
                instant,
                fromBareDate = true,
                usedProfileTimezone = true,
                localDate = text
            )
        )
    }

    LOCAL_DATETIME_RE.matchEntire(text)?.let { m ->
        val g = m.groupValues
        val y = g[1].toInt()
        val mo = g[2].toInt()
        val d = g[3].toInt()
        val hh = g[4].toInt()
        val mi = g[5].toInt()
        val se = g[6].ifEmpty { "0" }.toInt()
        if (!isRealCalendarDate(y, mo, d) || hh > 23 || mi > 59 || se > 59) {
            return Result.failure(LoggedAtException(LoggedAtFailure.LOCAL_TIME_DOES_NOT_EXIST))
        }
        val localDate = String.format(java.util.Locale.ROOT, "%04d-%02d-%02d", y, mo, d)
        val instant = LocalDateTime.of(y, mo, d, hh, mi, se).atZone(zone).toInstant()
        return Result.success(
            ParsedLoggedAt(
                instant,
                fromBareDate = false,
                usedProfileTimezone = true,
                localDate = localDate
            )
        )
    }

    OFFSET_DATETIME_RE.matchEntire(text)?.let { m ->
        val g = m.groupValues
        val y = g[1].toInt()
        val mo = g[2].toInt()
        val d = g[3].toInt()
        if (!isRealCalendarDate(y, mo, d)) {
            return Result.failure(LoggedAtException(LoggedAtFailure.OFFSET_DATE_NOT_A_CALENDAR_DATE))
        }
        val instant = try {
            OffsetDateTime.parse(text).toInstant()
        } catch (e: DateTimeParseException) {
            return Result.failure(LoggedAtException(LoggedAtFailure.UNPARSEABLE))
        }
        return Result.success(
            ParsedLoggedAt(
                instant,
                fromBareDate = false,
                usedProfileTimezone = false,
                localDate = null
            )
        )
    }

    return Result.failure(LoggedAtException(LoggedAtFailure.UNRECOGNIZED_FORMAT))
}

fun loggedAtFailureReason(reason: LoggedAtFailure): String = when (reason) {
    LoggedAtFailure.MISSING -> "no value was given"
    LoggedAtFailure.BARE_DATE_NOT_A_CALENDAR_DATE -> "that calendar date does not exist (a day/month swap is the usual cause)"
    LoggedAtFailure.LOCAL_TIME_DOES_NOT_EXIST -> "that local date or time does not exist"
    LoggedAtFailure.OFFSET_DATE_NOT_A_CALENDAR_DATE -> "that calendar date does not exist"
    LoggedAtFailure.UNRECOGNIZED_FORMAT -> "unrecognized format"
    LoggedAtFailure.UNPARSEABLE -> "could not be parsed"
}

fun resolveWriteLoggedAt(
    raw: String?,
    zone: ZoneId,
    nowMs: Long = System.currentTimeMillis(),
    toleranceMs: Long = 5 * 60 * 1000
): ParsedLoggedAt {
    val parsed = parseLoggedAt(raw, zone).getOrElse { e ->
        val le = e as? LoggedAtException
        throw IllegalArgumentException(
            "logged_at is invalid: " + if (le != null) loggedAtFailureReason(le.failure) else e.message,
        )
    }
    val future = if (parsed.fromBareDate) {
        parsed.localDate!! > dateInTz(Instant.ofEpochMilli(nowMs), zone)
    } else {
        parsed.instant.toEpochMilli() > nowMs + toleranceMs
    }
    if (future) throw IllegalArgumentException("logged_at is in the future. Log the time the entry was actually recorded.")
    return parsed
}

fun weekdayNameInTz(instant: Instant, zone: ZoneId): String =
    instant.atZone(zone).dayOfWeek.getDisplayName(
        java.time.format.TextStyle.FULL,
        java.util.Locale.ENGLISH
    )

internal fun dayOfWeekOf(date: String): java.time.DayOfWeek = LocalDate.parse(date).dayOfWeek

/** Latest entry by parsed instant: ISO instants differ in written length — a zero
 *  seconds part may be omitted ("…T10:00Z") and fractional seconds are written when
 *  present ("…T10:00:30.5Z") — so lexicographic comparison mis-orders same-second
 *  entries. */
inline fun <T> List<T>.maxByLoggedAt(isoOf: (T) -> String): T? =
    maxByOrNull { parseInstantOrNull(isoOf(it)) ?: Instant.EPOCH }

/** Sorts by parsed instant — never by the raw ISO string: ISO instants differ in
 *  written length (an omitted zero-seconds part, fractional seconds), so lexicographic
 *  comparison mis-orders entries within the same second. */
inline fun <T> List<T>.sortedByLoggedAt(crossinline isoOf: (T) -> String): List<T> =
    sortedBy { parseInstantOrNull(isoOf(it)) ?: Instant.EPOCH }

/** Newest-first counterpart of [sortedByLoggedAt], for the same reason. */
inline fun <T> List<T>.sortedByLoggedAtDescending(crossinline isoOf: (T) -> String): List<T> =
    sortedByDescending { parseInstantOrNull(isoOf(it)) ?: Instant.EPOCH }
