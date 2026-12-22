package app.frank.notify

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import app.frank.App
import app.frank.R
import app.frank.STARTUP_READY_TIMEOUT_MS
import app.frank.di.AppStartup
import app.frank.nutrition.NutritionRepository
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.android.BroadcastReceiverKey
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber

/**
 * Handles notification quick actions. The water reminder's "drink a glass" button logs a
 * glass of water without opening the app: the write waits for store readiness with a
 * bounded timeout. Only a successful write dismisses its notification; a failed one
 * leaves the reminder in place and posts an error notification.
 * Instantiated by [app.frank.FrankAppComponentFactory] through constructor injection, hence
 * the suppressed no-argument-constructor lint.
 */
@ContributesIntoMap(AppScope::class, binding<BroadcastReceiver>())
@BroadcastReceiverKey
@Inject
class NotificationActionReceiver(
    private val nutritionRepo: () -> NutritionRepository,
    private val appStartup: () -> AppStartup,
) : BroadcastReceiver() {

    /** Upper bound for waiting on store readiness; the broadcast window is ~10 s. */
    internal var readyTimeoutMs: Long = STARTUP_READY_TIMEOUT_MS

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_QUICK_WATER -> handleQuickWater(context, intent)
            ACTION_SNOOZE -> handleSnooze(context, intent)
        }
    }

    /** Dismisses the snoozed notification and arms one later fire through
     *  [ReminderScheduler.scheduleSnooze], carrying the wire value it was given.
     *  All synchronous and fast — no goAsync window is needed.
     *
     *  A wire value this build does not know (a notification posted by another
     *  version) is re-armed as given: the later fire posts nothing here, but the
     *  snooze the user asked for is not silently dropped. */
    private fun handleSnooze(context: Context, intent: Intent) {
        val wire = intent.getStringExtra(ReminderReceiver.EXTRA_TYPE) ?: return
        val mealType = intent.getStringExtra(ReminderReceiver.EXTRA_MEAL_TYPE)
        val requestCode = intent.getIntExtra(ReminderReceiver.EXTRA_REQUEST_CODE, ReminderReceiver.DEFAULT_REQUEST_CODE)
        val oneShotId = intent.getStringExtra(ReminderReceiver.EXTRA_ONESHOT_ID)
        val message = intent.getStringExtra(ReminderReceiver.EXTRA_ONESHOT_MESSAGE)
        val notificationId = intent.getIntExtra(ReminderReceiver.EXTRA_NOTIFICATION_ID, -1)
        val appContext = context.applicationContext
        runCatching {
            if (notificationId >= 0) {
                NotificationManagerCompat.from(appContext).cancel(notificationId)
            }
            ReminderScheduler(appContext).scheduleSnooze(
                wire,
                mealType,
                requestCode,
                oneShotId,
                message,
                SNOOZE_MINUTES,
            )
            if (ReminderType.fromWire(wire) == null) {
                Timber.w("snoozed fire re-armed for an unknown reminder type %s", wire)
            }
        }.onFailure { Timber.w(it, "snooze action failed") }
    }

    private fun handleQuickWater(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        val notificationId = intent.getIntExtra(ReminderReceiver.EXTRA_NOTIFICATION_ID, -1)
        val pending = goAsync()
        App.appScope.launch {
            var logged = false
            var trackingOff = false
            try {
                val ready = withTimeoutOrNull(readyTimeoutMs) {
                    runCatching { appStartup().awaitDataReady() }.isSuccess
                } ?: false
                if (ready) {
                    val repo = nutritionRepo()
                    if (!repo.settings.value.waterTrackingEnabled) {
                        // Tracking is off: the reminder never re-arms while it is,
                        // so this is a stale notification. Drop it quietly — the
                        // quick-add is a tracking surface, and the failure notice
                        // would point at a dialog the app would not show.
                        trackingOff = true
                        Timber.w("quick water skipped: water tracking is off")
                    } else {
                        repo.logWaterNow(NutritionRepository.QUICK_WATER_ML)
                        logged = true
                        repo.flush()
                    }
                } else {
                    Timber.w("quick water skipped: stores not ready within %d ms", readyTimeoutMs)
                }
            } catch (e: Exception) {
                Timber.e(e, "quick water action failed")
            } finally {
                runCatching {
                    when {
                        logged && notificationId >= 0 ->
                            NotificationManagerCompat.from(appContext).cancel(notificationId)

                        trackingOff && notificationId >= 0 ->
                            NotificationManagerCompat.from(appContext).cancel(notificationId)

                        !logged -> notifyFailure(appContext)
                    }
                }.onFailure { Timber.w(it, "quick water notification cleanup failed") }
                pending.finish()
            }
        }
    }

    private fun notifyFailure(context: Context) {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ensureChannels(context)
        val content = PendingIntent.getActivity(
            context,
            REQUEST_OPEN_WATER,
            Intent(Intent.ACTION_VIEW, "frank://app/water".toUri()).apply {
                setPackage(context.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_WATER)
            .setSmallIcon(R.drawable.ic_stat_frank)
            .setContentTitle(context.getString(R.string.notif_water_action_failed_title))
            .setContentText(context.getString(R.string.notif_water_action_failed_text))
            .setContentIntent(content)
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(FAILURE_NOTIFICATION_ID, notification) }
            .onFailure { Timber.w(it, "quick water failure notification failed") }
    }

    companion object {
        const val ACTION_QUICK_WATER = "app.frank.action.QUICK_WATER"
        const val ACTION_SNOOZE = "app.frank.action.SNOOZE"
        const val SNOOZE_MINUTES = 30
        private const val FAILURE_NOTIFICATION_ID = 10_500
        private const val REQUEST_OPEN_WATER = 10_501
    }
}
