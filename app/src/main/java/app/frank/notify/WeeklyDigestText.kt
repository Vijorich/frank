package app.frank.notify

import android.content.Context
import app.frank.R
import app.frank.nutrition.NarrativeTexts
import app.frank.nutrition.NutritionFormats
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.computeWeeklyDigest
import app.frank.nutrition.uiNumber
import app.frank.nutrition.weeklyDigestInputs
import timber.log.Timber

fun weeklyDigestText(context: Context, repo: NutritionRepository): String = try {
    val settings = repo.settings.value
    val inputs = weeklyDigestInputs(repo)
    val locale = context.resources.configuration.locales[0]
    computeWeeklyDigest(
        inputs.buckets,
        inputs.goals,
        zone = inputs.zone,
        measurements = inputs.measurements,
        units = inputs.units,
        texts = NarrativeTexts.fromResources(context),
        formatDate = { NutritionFormats.formatDate(it, settings.dateFormat, locale) },
        // A notification is user-facing copy: its figures take the locale's
        // separator and digits, not the machine rule.
        formatNumber = uiNumber(locale),
        includeWater = settings.waterTrackingEnabled,
    )
} catch (t: Throwable) {
    Timber.w(t, "weekly digest computation failed")
    // The generic body, not the title: ReminderReceiver sets title = notif_weekly_title,
    // so returning the title here rendered the same string twice in the notification.
    context.getString(R.string.notif_weekly_text_generic)
}
