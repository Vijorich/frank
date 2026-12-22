package app.frank.chat

import android.content.res.Resources
import androidx.appcompat.app.AppCompatDelegate
import app.frank.R
import app.frank.nutrition.NutritionFormats
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

/** The app-language setting AppCompatDelegate carries (what
 *  [app.frank.ui.AppLanguage] writes); Locale.getDefault() alone misses an in-app
 *  override — the app never wraps the global default — and rendered English month
 *  names inside a Russian UI. Empty means "follow the system". */
private fun appLocale(): Locale =
    AppCompatDelegate.getApplicationLocales()[0] ?: Locale.getDefault()

fun formatRelativeTime(ts: Long, now: Long, res: Resources, dateFormat: String? = null): String {
    val elapsedSeconds = ((now - ts) / 1000L).coerceAtLeast(0)
    if (elapsedSeconds < 60) return res.getString(R.string.time_just_now)
    // Relative labels use the resources' locale so the date always agrees with the
    // strings interpolated around it; the date branches follow the user's setting.
    val locale = res.configuration.locales[0]
    val t = zoned(ts)
    val n = zoned(now)
    return when {
        elapsedSeconds < 3600 -> res.getQuantityString(
            R.plurals.time_minutes_ago, (elapsedSeconds / 60).toInt(), elapsedSeconds / 60,
        )

        t.toLocalDate() == n.toLocalDate() -> res.getQuantityString(
            R.plurals.time_hours_ago, (elapsedSeconds / 3600).toInt(), elapsedSeconds / 3600,
        )

        t.toLocalDate() == n.toLocalDate().minusDays(1) -> res.getString(R.string.time_yesterday)
        else -> NutritionFormats.formatDate(t.toLocalDate().toString(), dateFormat, locale)
    }
}

private fun zoned(ts: Long): ZonedDateTime =
    Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault())
