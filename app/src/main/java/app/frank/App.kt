package app.frank

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.StrictMode
import app.frank.chatvm.ChatTurnService
import app.frank.crash.CrashLog
import app.frank.di.AppGraph
import app.frank.di.runCatchingNotCancelling
import app.frank.notify.ReminderScheduler
import app.frank.notify.ReminderSettings
import app.frank.onboarding.OnboardingPrefs
import app.frank.capture.CachePurge
import app.frank.ui.imageCacheEvictAll
import dev.zacsweers.metro.createGraphFactory
import dev.zacsweers.metrox.android.MetroAppComponentProviders
import dev.zacsweers.metrox.android.MetroApplication
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import timber.log.Timber
import java.io.File
import java.time.ZoneId

// open only so the Robolectric test application (app.frank.TestResetApp) can subclass it.
open class App : Application(), MetroApplication, androidx.work.Configuration.Provider {

    override val workManagerConfiguration: androidx.work.Configuration
        get() {
            val appGraph = appComponentProviders as AppGraph
            // Built on demand like every other graph consumer: the factory resolves
            // through the same local instance onCreate uses, and the worker's source
            // snapshot stays lazy so a fire-before-startup worker still waits on
            // AppStartup via the stores' awaitReady.
            return androidx.work.Configuration.Builder()
                .setWorkerFactory(
                    app.frank.backup.AutoBackupWorkerFactory(
                        prefs = { appGraph.backupPrefs },
                        secrets = { appGraph.backupSecrets },
                        sources = { appGraph.fullBackupSources },
                        exportDir = { java.io.File(cacheDir, "exports") },
                    )
                )
                .build()
        }

    companion object {
        /** Unhandled background failures are logged, not fatal: the process outlives any single consumer.
         *  CancellationException is never routed here by the coroutine machinery; the guard keeps that
         *  contract explicit should a failure ever carry one as its cause. */
        private val uncaughtHandler = CoroutineExceptionHandler { _, e ->
            if (e !is CancellationException) {
                Timber.e(e, "uncaught exception in appScope")
                CrashLog.recordNonFatal(e)
            }
        }

        /** The process coroutine scope. Production never reassigns it; it is a `var`
         *  only for the Robolectric test application (`app.frank.TestResetApp`), which
         *  swaps in a fresh scope per test: a fork shares one JVM across classes, and
         *  on a single scope every test's graph leaves long-lived consumers on it that
         *  pile onto the sandbox main looper for every later class in the fork. */
        var appScope: CoroutineScope =
            CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + uncaughtHandler)
            internal set

        /** The process dependency graph; created in `onCreate`, read everywhere else. */
        lateinit var graph: AppGraph
            internal set

        /** True once [graph] was assigned in `onCreate`; see [appComponentProviders]. */
        internal val graphInitialized: Boolean get() = ::graph.isInitialized
    }

    /** Read by `MetroAppComponentFactory` when instantiating injected components.
     *  The graph is materialized on demand: on device `onCreate` runs before any
     *  injected component is instantiated, but Robolectric (4.17+, which routes
     *  bootstrap through `instantiateApplication`) instantiates manifest receivers
     *  right after the Application object exists and before `onCreate`. Providers
     *  must therefore hand out the very same graph `onCreate` uses — an empty
     *  stand-in would drop constructor-injected receivers onto a no-arg reflection
     *  fallback that cannot exist for them. Graph creation is pure wiring (every
     *  provider resolves lazily), so materializing it early touches no context
     *  state and starts no IO — `appStartup.start()` still happens in `onCreate`. */
    override val appComponentProviders: MetroAppComponentProviders
        get() = synchronized(this) {
            if (!graphInitialized) {
                graph = createGraphFactory<AppGraph.Factory>().create(this, appScope, "providers")
            }
            graph
        }

    /** The process's single Health Connect auto-sync owner; every trigger site (cold
     *  start, the first post-onboarding frame, resume) asks it instead of the
     *  controller directly. Created on first use rather than in [onCreate] so the
     *  activity can resolve it without another lateinit read. */
    internal val healthConnectAutoSync: HealthConnectAutoSync by lazy {
        HealthConnectAutoSync(appScope)
    }

    override fun onCreate() {
        super.onCreate()
        // First, so a crash during graph creation or startup still leaves a record.
        CrashLog.install(this)
        if (BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
            // Logs (never crashes on) main-thread IO and object leaks; triage findings,
            // do not blanket-suppress: the DataStore seeds and ChatStore write lock are
            // documented intentional blocking IO.
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder().detectAll().penaltyLog().build()
            )
            StrictMode.setVmPolicy(
                StrictMode.VmPolicy.Builder()
                    .detectLeakedClosableObjects().detectActivityLeaks().penaltyLog().build()
            )
        }
        val appGraph = appComponentProviders as AppGraph
        appGraph.appStartup.start()
        // Every store-ready consumer below must wait for dataReady: database and the
        // stores are assigned/loaded on the IO loader, never eagerly. awaitDataReady
        // fails when startup failed, so a broken startup stops these consumers instead
        // of parking them on dataReady forever; the failure itself is logged once by
        // AppStartup and surfaced through startupError.
        //
        // One launch, five jobs: none reads another's result, so they start together
        // under a supervisor — a job that fails is recorded as a non-fatal by
        // [uncaughtHandler] and must not cancel its siblings. The reminder re-arm is
        // the one job that does not take the dataReady gate (see it below).
        appScope.launch(Dispatchers.IO) {
            supervisorScope {
                // Reminder re-arm waits for no store: ReminderSettingsStore is its own
                // DataStore (not Room), so a slow or broken DB open must not delay
                // reminders coming back after a force-stop — the receivers stay stopped,
                // so no boot broadcast will ever do it instead.
                // Robolectric boots this whole Application per test (see DatabaseFactory
                // for the same branch); an async alarm landing in the shared
                // ShadowAlarmManager leaks into unrelated scheduler assertions.
                launch {
                    if (Build.FINGERPRINT.contains("robolectric", ignoreCase = true)) return@launch
                    reArmAlarms(this@App, appGraph.reminderSettingsStore.settings.value)
                }
                if (!appGraph.awaitDataReadyOrCancel()) return@supervisorScope

                launch {
                    val dropped = runCatchingNotCancelling {
                        CachePurge.purge(
                            File(cacheDir, "images"),
                            System.currentTimeMillis()
                        )
                    }
                        .onFailure { Timber.w(it, "photo cache purge failed") }
                        .getOrDefault(0)
                    if (dropped > 0) Timber.d("purged %d orphan captures", dropped)
                    val evicted = runCatchingNotCancelling { appGraph.chatStore.evictOldPhotos() }
                        .onFailure { Timber.w(it, "chat photo eviction failed") }
                        .getOrDefault(0)
                    if (evicted > 0) Timber.d("evicted %d old photos", evicted)
                    val orphaned =
                        runCatchingNotCancelling { appGraph.chatStore.sweepOrphanPhotos() }
                            .onFailure { Timber.w(it, "orphan photo sweep failed") }
                            .getOrDefault(0)
                    if (orphaned > 0) Timber.d("swept %d orphan chat photos", orphaned)
                }
                launch {
                    if (Build.FINGERPRINT.contains("robolectric", ignoreCase = true)) return@launch
                    // The auto-backup schedule mirrors BackupPrefs (its own DataStore, so
                    // no store gate needed); OFF cancels any stale periodic job.
                    runCatchingNotCancelling {
                        appGraph.backupPrefs.schedule(appGraph.backupPrefs.settings.value)
                    }.onFailure { Timber.w(it, "auto-backup schedule failed") }
                }
                launch {
                    // Water tracking gates the water alarms, and a diary-timezone change
                    // (UI or coach tool) must reach cold receivers too: both snapshots have
                    // one owner now (ReminderMirror), so no writer can bypass either by
                    // forgetting its collector. Skipped under Robolectric like every other
                    // alarm-writing job here: the mirror re-arms the real scheduler, and a
                    // test process must not leak alarms into its shared ShadowAlarmManager.
                    if (Build.FINGERPRINT.contains("robolectric", ignoreCase = true)) {
                        return@launch
                    }
                    appGraph.reminderMirror.start(this)
                }
                launch {
                    appGraph.chatRunManager.anyActive.collect { active ->
                        if (active && appGraph.uiPrefs.aiFeaturesEnabled.value) {
                            // A background auto-retry can flip anyActive while the app is
                            // backgrounded: startForegroundService then throws
                            // ForegroundServiceStartNotAllowedException on Android 12+. The
                            // turn must keep running without the keep-alive service
                            // (killable mid-stream) instead of the global handler eating a
                            // crash.
                            runCatchingNotCancelling { ChatTurnService.start(this@App) }
                                .onFailure {
                                    Timber.w(
                                        it,
                                        "chat turn service start rejected (backgrounded)"
                                    )
                                }
                        }
                    }
                }
            }
        }
        // The debounced diff writers can lose the last edit when the process dies
        // inside the 300 ms window (or a retry backoff), so drain them the moment
        // the last activity leaves the foreground. ChatStore persists eagerly and
        // needs no drain.
        registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            private var started = 0

            override fun onActivityStarted(activity: Activity) {
                started++
            }

            override fun onActivityStopped(activity: Activity) {
                started--
                if (started > 0) return
                started = 0
                appScope.launch(Dispatchers.IO) {
                    if (!appGraph.awaitDataReadyOrCancel()) return@launch
                    runCatchingNotCancelling {
                        appGraph.nutritionStore.flush()
                        appGraph.householdStore.flush()
                        appGraph.healthProfileStore.flush()
                    }.onFailure { Timber.w(it, "background store flush failed") }
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: android.os.Bundle?) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: android.os.Bundle) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
        // Cold start: one of three triggers (the other two are MainActivity's first
        // post-onboarding frame and every resume). All go through the single owner,
        // which awaits the readiness/onboarding gates once and coalesces overlaps.
        healthConnectAutoSync.request(appGraph, "cold-start")
    }

    // SDK 37 deprecates the ComponentCallbacks2 trim-level constants with no
    // replacement; the values are contractual platform levels, so suppress and
    // keep the comparison.
    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // The 24 MB decoded-bitmap LruCache never self-trims on system events.
        if (level >= TRIM_MEMORY_RUNNING_LOW) {
            imageCacheEvictAll()
        }
    }
}

internal suspend fun AppGraph.awaitDataReadyOrCancel(): Boolean = try {
    appStartup.awaitDataReady()
    true
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    false
}

/** Full re-arm of every reminder. The boot path — the database is not readable
 *  there, so [zone] must be explicit or the device default. Internal seam so
 *  Robolectric can drive it directly (the onCreate path is gated on
 *  Build.FINGERPRINT to keep the app-scope alarm out of the shared
 *  ShadowAlarmManager). */
internal fun reArmAlarms(
    context: Context,
    settings: ReminderSettings,
    zone: ZoneId = settings.zone(),
) {
    val scheduler = ReminderScheduler(context)
    runCatching { scheduler.schedule(settings, zone) }
        .onFailure { Timber.w(it, "reminder re-arm failed") }
}

/**
 * The single owner of Health Connect auto-sync. Three entry points used to call the
 * controller themselves (cold start in [App.onCreate], the first composed frame after
 * onboarding in `MainActivity`, and every `onResume`), relying on the controller's
 * internal throttle alone; a cold start fires the first two within the same frame, so
 * two reads could race the cooldown before either wrote `lastSyncIso`.
 *
 * Trigger sites now just [request]; the coordinator owns the explicit process state
 * ([inFlight]) and the readiness/onboarding gates, so overlapping triggers coalesce
 * into one attempt. The controller keeps its 15-minute cooldown and its foreground
 * re-check as the backstop.
 */
internal class HealthConnectAutoSync(
    private val scope: CoroutineScope,
) {
    private val lock = Any()
    private var inFlight = false
    private var attempts = 0

    /** Requests an auto-sync attempt. Returns false when one is already running — the
     *  usual cold-start case, where resume and the first post-onboarding frame both
     *  ask before the first attempt's read returns. The graph is resolved per request
     *  so the owner never pins a stale one. */
    fun request(graph: AppGraph, reason: String): Boolean {
        val attempt = synchronized(lock) {
            if (inFlight) return false
            inFlight = true
            ++attempts
        }
        scope.launch(Dispatchers.IO) {
            try {
                if (!graph.awaitDataReadyOrCancel()) return@launch
                // Onboarding owns the first body values: no Health Connect import may
                // land before the user confirmed height/weight in the wizard.
                if (!OnboardingPrefs.isDone.value) return@launch
                val synced = runCatchingNotCancelling {
                    graph.healthConnectController.autoSyncIfEnabled()
                }
                    .onFailure {
                        Timber.w(it, "Health Connect auto-sync failed (%s)", reason)
                    }
                    .getOrNull()
                if (synced?.changed == true) {
                    Timber.d(
                        "Health Connect auto-sync #%d imported %d entries",
                        attempt,
                        synced.imported,
                    )
                }
            } finally {
                synchronized(lock) { inFlight = false }
            }
        }
        return true
    }
}

/** The process graph for this application, resolved through the on-demand
 *  [App.appComponentProviders] instead of the [App.graph] lateinit: a UI entry point
 *  then materializes the graph in an unusual startup order instead of throwing
 *  `UninitializedPropertyAccessException` before the handled error path can render. */
internal fun Application.appGraph(): AppGraph {
    val app = this as? App
        ?: error("Application ${this::class.java.name} is not app.frank.App")
    return app.appComponentProviders as AppGraph
}

/** Asks the process's single [HealthConnectAutoSync] owner for a sync attempt. */
internal fun Application.requestHealthConnectSync(reason: String) {
    val app = this as? App
        ?: error("Application ${this::class.java.name} is not app.frank.App")
    app.healthConnectAutoSync.request(app.appGraph(), reason)
}
