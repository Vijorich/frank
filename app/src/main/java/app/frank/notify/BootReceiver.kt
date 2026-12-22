package app.frank.notify

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import app.frank.App
import app.frank.reArmAlarms
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        // Alarms are RTC_WAKEUP instants computed once: after a reboot, a timezone
        // change or a manual clock change they fire at the wrong local time (or long
        // past it) until each fires once — re-arm immediately instead.
        // The exact-alarm grant is its own trigger: alarms armed while the
        // permission was denied keep their Doze-batched inexact window until
        // each fires once, and no boot broadcast will upgrade them — this
        // broadcast is the moment to re-arm them exactly. (The revoke side needs
        // nothing: the system force-stops the app and cancels every alarm, and
        // the App.onCreate re-arm covers the next cold start.)
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
            -> reArm(context)

            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> {
                // Re-check per the platform contract: the user may have granted and
                // revoked almost immediately, and a revocation does not deliver
                // this broadcast with the grant still in place.
                val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
                // The broadcast action itself is API 31+, so the probe below is
                // unreachable on older levels — the guard says so for lint.
                if (am != null && Build.VERSION.SDK_INT >= 31 && am.canScheduleExactAlarms()) {
                    reArm(context)
                }
            }
        }
    }

    private fun reArm(context: Context) {
        // The shared App.appScope (SupervisorJob + handler) keeps a failure
        // here from crashing the process during BOOT_COMPLETED; Dispatchers.IO
        // because reArmAlarms performs a blocking DataStore seed read (a
        // StrictMode hit on Main). goAsync holds the broadcast window open.
        val pending = goAsync()
        val appContext = context.applicationContext
        App.appScope.launch(Dispatchers.IO) {
            try {
                // Same seam App.onCreate uses. The last diary timezone is kept
                // in ReminderSettings, so a cold receiver does not need Room.
                val settings = ReminderSettingsStore(appContext).settings.value
                reArmAlarms(appContext, settings)
            } finally {
                pending.finish()
            }
        }
    }
}
