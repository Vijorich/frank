package app.frank.notify

import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import app.frank.App
import app.frank.R
import app.frank.STARTUP_READY_TIMEOUT_MS
import app.frank.di.AppStartup
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.parseInstantOrNull
import app.frank.nutrition.todayInTz
import app.frank.settings.UiPrefs
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.android.BroadcastReceiverKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.time.ZoneId

/** Posts the scheduled reminder notification and re-arms the next one.
 *  A cold process may fire this before the stores finished loading (the weekly digest
 *  and the diary-aware skip gates read them), so `onReceive` goes async and waits
 *  for startup — bounded by [STARTUP_READY_TIMEOUT_MS]; when the data never
 *  arrives the digest falls back to a generic text and the skip gates let the
 *  reminder through instead of dropping it. Nothing here may crash the process or
 *  leave the [android.content.BroadcastReceiver.PendingResult] unfinished.
 *  Instantiated by [FrankAppComponentFactory] through constructor injection, hence the
 *  suppressed no-argument-constructor lint. */
@ContributesIntoMap(AppScope::class, binding<BroadcastReceiver>())
@BroadcastReceiverKey
@Inject
class ReminderReceiver(
    private val nutritionRepo: () -> NutritionRepository,
    private val appStartup: () -> AppStartup,
    private val uiPrefs: () -> UiPrefs,
) : BroadcastReceiver() {

    internal var readyTimeoutMs: Long = STARTUP_READY_TIMEOUT_MS

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        // No type extra at all means there is nothing to handle. A value this build
        // does not know (an alarm armed by another version) is different: it posts
        // nothing but still re-arms below, so it must not be dropped here.
        val wire = intent.getStringExtra(EXTRA_TYPE) ?: return
        val type = ReminderType.fromWire(wire)
        val requestCode = intent.getIntExtra(EXTRA_REQUEST_CODE, DEFAULT_REQUEST_CODE)
        val mealType = intent.getStringExtra(EXTRA_MEAL_TYPE)
        val oneShotId = intent.getStringExtra(EXTRA_ONESHOT_ID)
        val carriedMessage = intent.getStringExtra(EXTRA_ONESHOT_MESSAGE)
        val appContext = context.applicationContext
        // Null when the receiver is invoked directly instead of being dispatched by
        // the framework (tests drive it that way).
        val pending = goAsync()
        App.appScope.launch {
            try {
                handleReminder(appContext, type, requestCode, mealType, oneShotId, carriedMessage)
            } catch (e: Exception) {
                Timber.e(e, "ReminderReceiver: failed to handle %s reminder", wire)
            } finally {
                pending?.finish()
            }
        }
    }

    /** Posts one reminder and re-arms the schedule. The weekly digest and the
     *  meal/water skip gates read the stores, so they wait for startup
     *  (bounded); every other type is static text and posts without touching
     *  them.
     *
     *  [type] is null for a wire value this build does not know: such a fire has
     *  no notification spec, so it posts nothing — but it must still re-arm, or
     *  the reminder schedule it interrupted would silently stop. */
    internal suspend fun handleReminder(
        context: Context,
        type: ReminderType?,
        requestCode: Int = DEFAULT_REQUEST_CODE,
        mealType: String? = null,
        oneShotId: String? = null,
        carriedMessage: String? = null,
    ) {
        // Off the main thread: the ad-hoc store construction performs a blocking
        // DataStore seed read (a StrictMode penaltyLog hit in debug on every reminder).
        val (store, aiEnabled) = withContext(Dispatchers.IO) {
            // Fail closed: an unreadable pref must not re-enable AI features.
            val prefs = runCatching { uiPrefs().aiFeaturesEnabled.value }
                .onFailure { Timber.w(it, "AI features pref read failed; treating as off") }
                .getOrDefault(false)
            reminderStore(context) to prefs
        }
        val settings = store.settings.value

        if (type == ReminderType.RESUME) {
            // The pause expired. Re-arm from the fresh value: the snapshot taken
            // above is fine, but reading through the store keeps one code path.
            withContext(Dispatchers.IO) {
                runCatching { ReminderScheduler(context).schedule(store.settings.value, settings.zone()) }
                    .onFailure { Timber.w(it, "pause-resume re-arm failed") }
            }
            return
        }

        // Meal and water nudges are diary-aware: skip when the diary already says
        // the user did the thing. Evening reminders and the weekly digest are about
        // the day as a whole and stay unconditional. A store that is not ready in
        // the bounded window lets the reminder through — a nudge the diary cannot
        // vouch for is still due.
        val diaryAware = type == ReminderType.MEAL || type == ReminderType.WATER
        val ready = (type == ReminderType.WEEKLY || diaryAware) && awaitStoreReady()

        if (ready && diaryAware && shouldSkipNudge(type, mealType)) {
            Timber.d("reminder %s skipped: the diary already covers it", type)
        } else {
            val id = notificationIdFor(requestCode)
            // A null build is an orphan one-shot fire (entry already retired, no
            // carried message): nothing to post, but the flow continues — the
            // cleanup below still retires the slot and re-arms.
            buildNotification(
                context, type, ready, settings, id, oneShotId, carriedMessage, aiEnabled,
            )?.let { safeNotify(context, id, it) }
        }

        // Post-fire cleanup for one-shots: a fired commitment leaves the list so
        // get_reminders stops offering it for cancellation. The removal write
        // re-arms through the store's onSettingsChanged — from the post-removal
        // value, in the diary zone — so this branch runs no explicit re-arm:
        // scheduling the stale pre-removal snapshot would arm the fired instant
        // again (a past trigger fires immediately).
        if (type == ReminderType.ONESHOT && oneShotId != null) {
            withContext(Dispatchers.IO) {
                runCatching { store.removeOneShot(oneShotId) }
                    .onFailure { Timber.w(it, "one-shot post-fire cleanup failed") }
            }
        } else {
            withContext(Dispatchers.IO) {
                // The timezone snapshot persists in ReminderSettings, so a cold process
                // re-arms in the diary zone without opening Room.
                ReminderScheduler(context).schedule(store.settings.value, store.settings.value.zone())
            }
        }
    }

    /** The receiver's ad-hoc store. The zone provider reads the store's own
     *  current snapshot: a write re-arms through onSettingsChanged with that
     *  zone, and the re-arm must follow the persisted diary-zone snapshot, not
     *  the device zone. */
    private fun reminderStore(context: Context): ReminderSettingsStore {
        var store: ReminderSettingsStore? = null
        store = ReminderSettingsStore(
            context.applicationContext,
            zoneProvider = { store?.settings?.value?.zone() ?: ZoneId.systemDefault() },
        )
        return checkNotNull(store)
    }

    /** Diary-aware skip gate. A breakfast logged at 07:00 retires the 08:00
     *  breakfast nudge for the whole diary day (the user already ate — an
     *  off-schedule meal is the normal case the gate exists for). Snacks are
     *  per-occasion: one snack says nothing about the next, so only a snack
     *  logged within the last hour retires the nudge. Water retires once the
     *  day's total reaches the goal; without a goal there is nothing to reach
     *  and the nudge fires. Any failure answers "do not skip" — a gate that
     *  cannot read the diary must not eat the reminder. */
    private fun shouldSkipNudge(type: ReminderType?, mealType: String?): Boolean {
        val repo = runCatching { nutritionRepo() }.getOrNull() ?: return false
        return runCatching {
            val zone = repo.zone()
            val today = todayInTz(zone)
            when (type) {
                ReminderType.MEAL -> {
                    val meals = repo.mealsOn(today)
                    when (mealType) {
                        MealReminder.TYPE_SNACK -> meals.any { m ->
                            m.mealType == MealReminder.TYPE_SNACK &&
                                (parseInstantOrNull(m.loggedAtIso)?.toEpochMilli() ?: 0L) >=
                                System.currentTimeMillis() - SNACK_WINDOW_MS
                        }

                        in MealReminder.KNOWN_TYPES -> meals.any { m -> m.mealType == mealType }

                        // An alarm armed before the meal-type extra existed, or a
                        // fire that lost it: fire rather than guess.
                        else -> false
                    }
                }

                ReminderType.WATER -> {
                    val goal = repo.goals.value.dailyWaterMl
                    goal != null && goal > 0 &&
                        repo.waterOn(today).sumOf { it.amountMl } >= goal
                }

                // Evening reminders, the digests, one-shots and the pause expiry are
                // about the day or a promise, not a nudge; an unknown type has no
                // diary gate to answer either.
                ReminderType.EVENING,
                ReminderType.WEEKLY,
                ReminderType.MEASUREMENT,
                ReminderType.ONESHOT,
                ReminderType.RESUME,
                null -> false
            }
        }.getOrDefault(false)
    }

    private suspend fun awaitStoreReady(): Boolean =
        withTimeoutOrNull(readyTimeoutMs) {
            runCatching { appStartup().awaitDataReady() }.isSuccess
        } ?: false

    private fun safeNotify(context: Context, id: Int, notification: Notification) {
        val nm = NotificationManagerCompat.from(context)
        if (!nm.areNotificationsEnabled()) return
        try {
            nm.notify(id, notification)
        } catch (_: SecurityException) {
        }
    }

    private fun buildNotification(
        context: Context,
        type: ReminderType?,
        dataReady: Boolean,
        settings: ReminderSettings,
        notificationId: Int,
        oneShotId: String?,
        carriedMessage: String?,
        aiEnabled: Boolean,
    ): Notification? {
        ensureChannels(context)

        // A wire value this build does not know has no notification spec: nothing
        // to post (the caller still re-arms).
        if (type == null) return null
        // RESUME is a control fire: it carries no notification spec.
        val channel = type.channel ?: return null
        val titleRes = type.titleRes ?: return null
        val deepLink = type.deepLink ?: return null

        // The one-shot body: the armed alarm's carried message wins, then the
        // pending list, else there is nothing to post.
        val oneShotMessage = oneShotMessage(settings, oneShotId, carriedMessage)

        val title = context.getString(titleRes)
        // A blank prompt means no body: the title is the whole message, and a
        // generic "Tap to open" sentence under it was decoration, not content.
        val text: String? = when (type) {
            ReminderType.MEAL ->
                if (aiEnabled) settings.chatPrompt.ifBlank { null } else null

            ReminderType.WATER -> null

            // The evening prompt is its own field: one message is shown as the
            // meal reminder notification body, another as the evening reminder body.
            ReminderType.EVENING ->
                settings.eveningChatPrompt.ifBlank { context.getString(R.string.notif_evening_text) }

            ReminderType.WEEKLY ->
                if (dataReady) {
                    runCatching { weeklyDigestText(context, nutritionRepo()) }
                        .getOrDefault(context.getString(R.string.notif_weekly_text_generic))
                } else {
                    context.getString(R.string.notif_weekly_text_generic)
                }

            ReminderType.MEASUREMENT -> context.getString(R.string.notif_measurement_text)

            ReminderType.ONESHOT ->
                (oneShotMessage ?: return null).ifBlank { context.getString(R.string.notif_oneshot_text) }

            ReminderType.RESUME -> return null
        }
        // The weekly digest and the one-shot body are multi-sentence: expanded text.
        val bigText = when (type) {
            ReminderType.WEEKLY, ReminderType.ONESHOT -> text
            else -> null
        }

        val contentIntent = if (type == ReminderType.WATER) {
            // The water reminder's body tap logs one glass in place. The WATER
            // type keeps DEEP_LINK_WATER for the deep-link contract and external
            // links; this notification's content intent is the quick-log broadcast.
            quickWaterPendingIntent(context, notificationId)
        } else {
            linkPendingIntent(
                context,
                contentDeepLink(type, deepLink, oneShotMessage, aiEnabled),
                REQUEST_CONTENT_BASE + notificationId,
            )
        }

        val builder = NotificationCompat.Builder(context, channel)
            // White-on-transparent brand leaf: a platform drawable renders
            // inconsistently across OEM notification shading.
            .setSmallIcon(R.drawable.ic_stat_frank)
            .setContentTitle(title)
            .setContentText(text)
            // No action buttons: tapping the notification body is the action.
            .setContentIntent(contentIntent)
            // A failed quick-water tap leaves the reminder in place to retry.
            .setAutoCancel(type != ReminderType.WATER)

        if (bigText != null) {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
        }

        return builder.build()
    }

    /** The body a one-shot fire posts. The armed alarm's carried message wins,
     *  then the pending list by id; a fire that finds neither (already delivered
     *  and cleaned, or an orphan extras mismatch) has nothing to say and is
     *  dropped by the caller. */
    private fun oneShotMessage(
        settings: ReminderSettings,
        oneShotId: String?,
        carriedMessage: String?,
    ): String? = when {
        !carriedMessage.isNullOrEmpty() -> carriedMessage
        oneShotId != null -> settings.oneShots.firstOrNull { it.id == oneShotId }?.message
        else -> null
    }

    /** A one-shot opens the coach with the commitment pre-drafted while AI is on;
     *  every other type opens the screen its [ReminderType.deepLink] names
     *  (water's tap is special-cased to the quick-log broadcast). */
    private fun contentDeepLink(
        type: ReminderType,
        deepLink: String,
        oneShotMessage: String?,
        aiEnabled: Boolean,
    ): String = when {
        type == ReminderType.ONESHOT && !aiEnabled -> DEEP_LINK_NUTRITION
        type == ReminderType.ONESHOT && !oneShotMessage.isNullOrBlank() ->
            deepLink + "?draft=" + android.net.Uri.encode(oneShotMessage)

        else -> deepLink
    }

    private fun linkPendingIntent(
        context: Context,
        deepLink: String,
        requestCode: Int
    ): PendingIntent =
        PendingIntent.getActivity(
            context,
            requestCode,
            Intent(Intent.ACTION_VIEW, deepLink.toUri()).apply { setPackage(context.packageName) },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun quickWaterPendingIntent(context: Context, notificationId: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            REQUEST_CONTENT_WATER + notificationId,
            Intent(context, NotificationActionReceiver::class.java).apply {
                action = NotificationActionReceiver.ACTION_QUICK_WATER
                putExtra(EXTRA_NOTIFICATION_ID, notificationId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    companion object {

        const val ACTION = "app.frank.action.REMINDER"
        const val EXTRA_TYPE = "reminder_type"
        const val EXTRA_REQUEST_CODE = "reminder_request_code"
        const val EXTRA_NOTIFICATION_ID = "reminder_notification_id"
        const val EXTRA_MEAL_TYPE = "reminder_meal_type"
        const val EXTRA_ONESHOT_ID = "reminder_oneshot_id"

        /** Set on every one-shot alarm armed by [ReminderScheduler] so a fire
         *  still carries the armed commitment's message. */
        const val EXTRA_ONESHOT_MESSAGE = "reminder_oneshot_message"
        const val DEFAULT_REQUEST_CODE = 0

        /** A snack nudge retires only for a snack logged within this window. */
        internal const val SNACK_WINDOW_MS = 60 * 60 * 1000L

        /** Stable per-alarm notification id: one type can own several slots. */
        internal fun notificationIdFor(requestCode: Int): Int =
            NOTIFICATION_ID_BASE + requestCode.coerceAtLeast(0)

        private const val NOTIFICATION_ID_BASE = 10_000

        private const val REQUEST_CONTENT_BASE = 1_000
        private const val REQUEST_CONTENT_WATER = 2_003
    }
}
