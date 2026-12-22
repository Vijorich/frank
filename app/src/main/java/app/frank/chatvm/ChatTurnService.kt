package app.frank.chatvm

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.frank.di.runCatchingNotCancelling
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.android.ServiceKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import timber.log.Timber

/** Foreground service keeping the process alive while a coach turn is running.
 *  Instantiated by [FrankAppComponentFactory] through constructor injection, hence the
 *  suppressed no-argument-constructor lint. */
@ContributesIntoMap(AppScope::class, binding<Service>())
@ServiceKey
@Inject
class ChatTurnService(
    private val runManager: ChatRunManager,
) : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** One collector per service lifecycle; repeated onStartCommand calls must not
     *  stack new collectors that outlive the start that launched them. */
    private var activeCollector: Job? = null

    override fun onCreate() {
        super.onCreate()
        ChatTurnNotification.createChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Entering the foreground can fail: a background-start rejection on Android
        // 12+ (the app-scope starter already guards that, but the platform can still
        // refuse) or a notification failure. Both used to crash the process. Log the
        // failure and stop the service instead — the turn itself keeps running
        // without the keep-alive.
        // The API-29 type constant is inlined, but ServiceCompat ignores the
        // foreground-service type below API 29 — safe on minSdk 28.
        val foreground = runCatchingNotCancelling {
            val notification = ChatTurnNotification.build(this)
            @Suppress("InlinedApi")
            ServiceCompat.startForeground(
                this,
                ChatTurnNotification.NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        }
        foreground.exceptionOrNull()?.let { e ->
            Timber.e(e, "ChatTurnService could not enter the foreground; stopping")
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }

        if (activeCollector?.isActive != true) {
            activeCollector = serviceScope.launch {
                runManager.anyActive.collect { active ->
                    if (!active) stopForegroundAndSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        Timber.w("ChatTurnService timed out (type=%s); stopping", fgsType)
        stopForegroundAndSelf()
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun stopForegroundAndSelf() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    companion object {
        fun start(context: Context) {
            ChatTurnNotification.createChannel(context)
            val intent = Intent(context, ChatTurnService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
