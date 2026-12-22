package app.frank.di

import android.app.Application
import android.os.Build
import app.frank.backup.BackupPrefs
import app.frank.backup.BackupRestorer
import app.frank.backup.BackupSecrets
import app.frank.backup.sweepStaleBackupTemp
import app.frank.chat.ChatStore
import app.frank.chatvm.ChatSettings
import app.frank.connections.AutoConnector
import app.frank.connections.SecureDropNoticePrefs
import app.frank.context.ContextSettings
import app.frank.crash.CrashLog
import app.frank.db.AppDatabase
import app.frank.db.DatabaseFactory
import app.frank.db.DatabaseSchemaMismatchException
import app.frank.health.HealthProfileStore
import app.frank.healthconnect.HealthConnectPrefs
import app.frank.household.HouseholdStore
import app.frank.models.ModelSelection
import app.frank.notify.ReminderSettingsStore
import app.frank.nutrition.NutritionStore
import app.frank.onboarding.OnboardingPrefs
import app.frank.personas.PersonaRepository
import app.frank.personas.PersonaStore
import app.frank.progressphotos.ProgressPhotoStore
import app.frank.progressphotos.reconcileProgressPhotos
import app.frank.settings.UiPrefs
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.File

/**
 * Process startup: connection-registry housekeeping plus the IO loader that opens the
 * database, warms every store, and flips [dataReady]. Started once from `App`'s
 * init — the same point in the launch sequence the container has always used.
 */
@SingleIn(AppScope::class)
@Inject
class AppStartup(
    private val app: Application,
    private val scope: CoroutineScope,
    private val autoConnector: AutoConnector,
    private val nutritionStore: () -> NutritionStore,
    private val householdStore: () -> HouseholdStore,
    private val chatStore: () -> ChatStore,
    private val personaStore: () -> PersonaStore,
    private val personaRepo: () -> PersonaRepository,
    private val healthProfileStore: () -> HealthProfileStore,
    private val modelSelection: () -> ModelSelection,
    private val settingsSeeds: StartupSettingsSeeds,
) {

    /** Assigned on the IO dispatcher during [start], before any store loads; reading it
     *  before that is a programming error and fails loudly. */
    lateinit var database: AppDatabase
        private set

    private val _dataReady = MutableStateFlow(false)

    /** True once every store finished its initial load; the UI gates first content on it.
     *  For awaiting readiness in a background consumer use [awaitDataReady], never this
     *  flow: a bare `dataReady.first()` returns the initial `false` immediately, and
     *  `first { it }` parks forever when startup failed. [awaitDataReady] is terminal on
     *  both outcomes. */
    val dataReady: StateFlow<Boolean> = _dataReady

    private val _startupError = MutableStateFlow<Throwable?>(null)

    /** Set when the database fails to open or a store's initial load fails; the UI shows
     *  a fatal error instead of waiting on [dataReady] forever. */
    val startupError: StateFlow<Throwable?> = _startupError

    private val _retryable = MutableStateFlow(true)

    /** Whether re-running [start] can plausibly succeed.
     *
     *  - A database-open failure cannot. The file on disk is exactly what it was, and
     *    [start] re-runs the same code over it: a missing migration, a migration that
     *    failed validation, an identity-hash mismatch and an unreadable directory all
     *    fail identically every time. Offering Retry there is a button that is
     *    guaranteed to fail again (the migration incident), so the error UI offers a
     *    reset/restart instead.
     *  - A singleton STORE load cannot either: its `CompletableDeferred` is already
     *    completed exceptionally and the graph returns the same cached instance.
     *  - A settings SEED is a function type: [retry] re-runs [start], which invokes the
     *    thunk again and constructs a fresh store from a fresh blocking read. A transient
     *    DataStore failure there is therefore worth retrying.
     */
    val retryable: StateFlow<Boolean> = _retryable

    private val _failureKind = MutableStateFlow<StartupFailureKind?>(null)

    /** Which stage produced [startupError]; the gate picks its actions and copy from
     *  it. Null while startup is still running and after it succeeded. */
    val failureKind: StateFlow<StartupFailureKind?> = _failureKind

    private val _unsupportedDevice = MutableStateFlow(false)

    /** True when this build cannot run on the device at all: the app ships only 64-bit
     *  native code, so a 32-bit-only device fails before any database open. Terminal,
     *  with no retry. */
    val unsupportedDevice: StateFlow<Boolean> = _unsupportedDevice

    /** Open step, overridable in tests; production opens the app database on IO. */
    internal var openDatabase: suspend (Application) -> AppDatabase = { DatabaseFactory.open(it) }

    /** Terminal outcome of the startup attempt: `null` once [dataReady], otherwise the
     *  failure that ended it. A cold merge (each collection subscribes afresh);
     *  [awaitDataReady] throws the emitted value and never re-reads [startupError],
     *  which `retry()` may have cleared in the meantime. */
    internal val startupOutcome: Flow<Throwable?> = merge(
        dataReady.filter { it }.map<Boolean, Throwable?> { null },
        startupError.filterNotNull(),
    )

    /** Blocks until [dataReady]; the container-side mirror of the `store.awaitReady()`
     *  convention for any consumer (UI gate, background worker, test) about to reach a
     *  lazy store or [database]. Reaching them before this returns is a programming error.
     *  Terminal on both outcomes: returns on success, rethrows the [startupError] when
     *  startup failed — so callers never hang forever on a broken startup. */
    suspend fun awaitDataReady() {
        // The merge carries the terminal outcome (null = success, else the exact
        // Throwable). Never re-read [startupError] after the merge resumes: retry()
        // clears it, and a re-read would turn an already-observed failure into a false
        // success while dataReady is still false.
        startupOutcome.first()?.let { throw it }
    }

    /** Retry a failed settings seed. Open and store-load failures are terminal (see
     *  [retryable]): the file is unchanged and the singleton stores cannot be
     *  reloaded, so the gate offers a reset or a process restart for those instead. */
    fun retry() {
        if (!_retryable.value) return
        _startupError.value = null
        _failureKind.value = null
        start()
    }

    /** Closes the opened database so a user-initiated reset can move its files.
     *  Only the startup gate's reset path calls this, immediately before the process
     *  is restarted: every store still holds this closed instance and must not be
     *  reached again in this process. */
    fun releaseDatabase() {
        if (!::database.isInitialized) return
        runCatching { database.close() }
            .onFailure { Timber.w(it, "database close for reset failed") }
    }

    fun start() {
        // A 32-bit-only device cannot open the bundled SQLite driver: the build's
        // abiFilters keep only 64-bit native libraries. Fail the startup gate before
        // any database work, and set startupError so every awaitDataReady consumer
        // stops instead of parking on dataReady forever. Retry is off: no retry can
        // add a missing ABI.
        if (deviceAbisProvider().none { it in SUPPORTED_DEVICE_ABIS }) {
            _unsupportedDevice.value = true
            _retryable.value = false
            _startupError.value =
                UnsupportedOperationException("device not supported: 64-bit required")
            return
        }
        autoConnector.runOnce()
        // Warm up every store on a background dispatcher so the main thread never
        // blocks on the initial DAO reads, and flip dataReady when all of them are in.
        scope.launch(Dispatchers.IO) {
            // uiPrefs is the one seed MainActivity races for: its first frame
            // resolves appGraph.uiPrefs for the theme before the loader's slower
            // pre-steps (or the database open) can finish. Construct it FIRST so
            // the blocking seed read runs on this IO thread instead of Main.
            // Every other settings seed stays below the database open:
            // reminderSettingsStore's provider depends on NutritionRepository —
            // and through it on the database — and the remaining seeds' readers
            // all gate on dataReady anyway. A uiPrefs failure stays a SEED
            // failure: it aggregates into `failures` below and [retry]
            // re-invokes the thunk.
            val uiPrefsFailure: Pair<StartupLoadKind, Throwable>? =
                runCatchingNotCancelling { settingsSeeds.uiPrefs() }
                    .exceptionOrNull()
                    ?.let { StartupLoadKind.SEED to it }
            // A database-open failure below reports the database error and returns
            // early, so a uiPrefs failure from the same run surfaces here — never
            // silently.
            uiPrefsFailure?.let { (_, error) -> Timber.e(error, "startup load failed") }
            // Finish a restore interrupted by process death (chat-photo and
            // progress-photo swaps + marker) before anything touches either photo
            // root; pure file ops, no database needed.
            runCatchingNotCancelling {
                BackupRestorer.finishInterruptedRestore(BackupRestorer.chatPhotosRoot(app.filesDir))
            }.onFailure { Timber.e(it, "finishInterruptedRestore failed") }
            // Photo-import and export temp files from a process that died mid-operation
            // would otherwise leak forever (nothing else knows their names).
            runCatchingNotCancelling { sweepStaleBackupTemp(app.cacheDir) }
                .onFailure { Timber.w(it, "stale backup temp sweep failed") }
            // Seed the onboarding mirror off-main: composition reads the StateFlow and
            // must never join a blocking DataStore read.
            runCatchingNotCancelling { OnboardingPrefs.seed(app) }
                .onFailure { Timber.w(it, "onboarding prefs seed failed") }
            // Retry-safe: a second [start] must not open a second connection.
            val opened = ::database.isInitialized || runCatchingNotCancelling { openDatabase(app) }
                .onSuccess { database = it }
                .onFailure { e ->
                    Timber.e(e, "database open failed; stores not started")
                    CrashLog.recordNonFatal(e)
                    // Never retryable: the file is unchanged, so the same code fails
                    // the same way (a missing/failed migration, an identity-hash
                    // mismatch, an unreadable directory). The gate offers a reset or a
                    // process restart; a Retry button here only ever loops.
                    _retryable.value = false
                    _failureKind.value = if (e is DatabaseSchemaMismatchException) {
                        StartupFailureKind.DATABASE_SCHEMA
                    } else {
                        StartupFailureKind.DATABASE
                    }
                    _startupError.value = e
                }
                .isSuccess
            if (!opened) return@launch
            // The backup password probe touches SharedPreferences and may generate a
            // Keystore key; resolve it here so AutoBackupViewModel never probes from the
            // main thread. Non-fatal: automatic backups are optional, and the ViewModel
            // re-probes on IO if this failed (its mirror starts at "not set").
            runCatchingNotCancelling { settingsSeeds.backupSecrets().refreshPasswordSet() }
                .onFailure { Timber.w(it, "backup password probe failed") }
            // The stores are independent — load them in parallel so dataReady (and with
            // it reportFullyDrawn and the first useful frame) waits for the SLOWEST load,
            // not the sum of all of them. Each load carries its kind, because a store
            // failure and a seed failure differ in whether [retry] can help (see
            // [retryable]).
            val loadFailures = coroutineScope {
                listOf(
                    StartupLoadKind.STORE to async {
                        runCatchingNotCancelling { nutritionStore().awaitReady() }
                    },
                    StartupLoadKind.STORE to async {
                        runCatchingNotCancelling { householdStore().awaitReady() }
                    },
                    StartupLoadKind.STORE to async {
                        runCatchingNotCancelling { chatStore().awaitReady() }
                    },
                    StartupLoadKind.STORE to async {
                        runCatchingNotCancelling { personaStore().awaitReady() }
                    },
                    // Selection hydration reads the persisted persona after the store
                    // load; dataReady gates the UI on it so the first frame has a
                    // selection.
                    StartupLoadKind.STORE to async {
                        runCatchingNotCancelling { personaRepo().awaitSelectionHydrated() }
                    },
                    StartupLoadKind.STORE to async {
                        runCatchingNotCancelling { healthProfileStore().awaitReady() }
                    },
                    // ModelSelection seeds its StateFlow with a one-time blocking
                    // DataStore read; constructing it here keeps that read off the main
                    // thread, so the first access from composition only touches an
                    // in-memory field. Its only failure mode is that constructor
                    // throwing — the same class as the SEED thunks below, and nothing
                    // caches a failed construction — so it is SEED, not STORE: a
                    // transient read failure stays retryable and [retry] re-invokes
                    // this thunk.
                    StartupLoadKind.SEED to async {
                        runCatchingNotCancelling { modelSelection() }
                    },
                    // Every other DataStore-backed singleton seeds its StateFlow with a
                    // one-time blocking read in its constructor. Constructing them here
                    // keeps those reads off the main thread, so the first composition
                    // (chat/context settings, reminders, backup, Health Connect) only
                    // touches an in-memory field — the theme's uiPrefs seed already ran
                    // above. A seed failure is a startup failure like every other
                    // parallel load: composing after it would just do the same read on
                    // main, and a silently repeated read is how this landed on the
                    // main thread in the first place. It is SEED, not STORE, so a
                    // transient read failure stays retryable: the thunks are function
                    // types and [retry] re-invokes them. reminderSettingsStore must
                    // stay here, after the database open: its provider depends on
                    // NutritionRepository and, through it, on the database.
                    StartupLoadKind.SEED to async {
                        runCatchingNotCancelling { settingsSeeds.backupPrefs() }
                    },
                    StartupLoadKind.SEED to async {
                        runCatchingNotCancelling { settingsSeeds.chatSettings() }
                    },
                    StartupLoadKind.SEED to async {
                        runCatchingNotCancelling { settingsSeeds.contextSettings() }
                    },
                    StartupLoadKind.SEED to async {
                        runCatchingNotCancelling { settingsSeeds.reminderSettingsStore() }
                    },
                    StartupLoadKind.SEED to async {
                        runCatchingNotCancelling { settingsSeeds.healthConnectPrefs() }
                    },
                    // Seeds the "secure value dropped" notice mirror off-main; the gate
                    // dialog reads the StateFlow, never the DataStore. A seed failure is
                    // a startup failure like every other parallel load: the notice must
                    // not silently re-show after an acknowledgement.
                    StartupLoadKind.SEED to async {
                        runCatchingNotCancelling { SecureDropNoticePrefs.seed(app) }
                    },
                ).mapNotNull { (kind, deferred) ->
                    deferred.await().exceptionOrNull()?.let { kind to it }
                }
            }
            val failures = listOfNotNull(uiPrefsFailure) + loadFailures
            if (failures.isEmpty()) {
                // Reconcile progress photos before the UI can read them: adopt
                // legacy files onto weights once, then reclaim old orphans.
                runCatchingNotCancelling {
                    val nutrition = nutritionStore()
                    reconcileProgressPhotos(
                        store = ProgressPhotoStore(
                            File(app.filesDir, ProgressPhotoStore.DIRECTORY_NAME),
                        ),
                        weights = nutrition.weight.value,
                        updateWeights = { transform -> nutrition.updateWeight(transform) },
                        flush = { nutrition.flush() },
                        writeFailed = { nutrition.lastWriteFailed.value },
                    )
                }.onFailure { Timber.w(it, "progress photo reconciliation failed") }
                _retryable.value = true
                _failureKind.value = null
                _startupError.value = null
                _dataReady.value = true
            } else {
                // The uiPrefs failure was logged when it happened above; the
                // parallel loads log here.
                loadFailures.forEach { (_, error) -> Timber.e(error, "startup load failed") }
                // Only a seed failure can be healed by re-running start(): the store
                // instances a failed store load would have produced are cached and
                // already completed exceptionally, so a Retry there is a dead button.
                val storeFailed = failures.any { (kind, _) -> kind == StartupLoadKind.STORE }
                _retryable.value = !storeFailed
                _failureKind.value =
                    if (storeFailed) StartupFailureKind.STORE else StartupFailureKind.SETTINGS
                val surfaced = failures.first().second
                CrashLog.recordNonFatal(surfaced)
                _startupError.value = surfaced
            }
        }
    }

    companion object {
        /** Test seam (same shape as [app.frank.connections.KeyVault.factory]): the
         *  device's ABIs. Production reports the platform's supported set. Robolectric
         *  runs on the host JVM and reports the host's ABIs, not a phone's, so it is
         *  treated as supported; cases that exercise the guard override this provider. */
        internal var deviceAbisProvider: () -> List<String> = {
            if (Build.FINGERPRINT.contains("robolectric", ignoreCase = true)) {
                listOf("arm64-v8a")
            } else {
                Build.SUPPORTED_ABIS.toList()
            }
        }

        /** ABIs this build ships native code for: `abiFilters` in app/build.gradle.kts. */
        internal val SUPPORTED_DEVICE_ABIS = setOf("arm64-v8a", "x86_64")
    }
}

/** Which parallel startup load failed; decides whether [AppStartup.retry] can help. */
internal enum class StartupLoadKind {
    /** A singleton store's initial load (or its selection hydration). The instance is
     *  cached and its readiness deferred is already completed exceptionally: terminal. */
    STORE,

    /** A re-invocable settings seed ([StartupSettingsSeeds] thunks and the object seed
     *  mirrors). [AppStartup.retry] re-runs start(), which invokes the thunk again and
     *  builds a fresh store from a fresh read: retryable. */
    SEED,
}

/** The stage a startup failure came from. The gate turns it into the right advice:
 *  a database failure is never a Retry, a settings seed failure usually is. */
enum class StartupFailureKind {
    /** The file could not be opened: a missing or failed migration, an unreadable
     *  directory. The data on disk is unchanged and a retry repeats the same failure. */
    DATABASE,

    /** The file is valid but was written by a different schema at the same version
     *  (identity-hash mismatch). Opening it can never succeed; only a reset can. */
    DATABASE_SCHEMA,

    /** A store's initial DAO read failed. The store is cached and finished
     *  exceptionally, so the process cannot recover without a restart. */
    STORE,

    /** A DataStore-backed settings seed failed; usually transient, [AppStartup.retry]
     *  re-runs it. */
    SETTINGS,
}

/**
 * The DataStore-backed singletons (plus the Keystore-backed backup vault) whose
 * constructors run a one-time blocking seed read. [AppStartup] resolves them on its
 * IO loader, so the first read from composition only touches an in-memory field.
 *
 * Function types, not instances, so injecting this holder starts no IO: only the
 * loader's own [AppStartup.start] block invokes them. The defaults exist for tests
 * that drive a startup path which cannot reach the IO loader; they fail loudly so a
 * missing production wiring is never silent.
 *
 * Being function types also makes a failed seed retryable: a constructor that threw
 * published no instance (every settings store builds its mirrors from one blocking
 * read in the constructor), so a second invocation simply constructs it again — the
 * StateFlow sinks are fresh, not double-seeded.
 */
class StartupSettingsSeeds(
    val uiPrefs: () -> UiPrefs = { error("uiPrefs seed not wired") },
    val backupPrefs: () -> BackupPrefs = { error("backupPrefs seed not wired") },
    val backupSecrets: () -> BackupSecrets = { error("backupSecrets probe not wired") },
    val chatSettings: () -> ChatSettings = { error("chatSettings seed not wired") },
    val contextSettings: () -> ContextSettings = { error("contextSettings seed not wired") },
    val reminderSettingsStore: () -> ReminderSettingsStore =
        { error("reminderSettingsStore seed not wired") },
    val healthConnectPrefs: () -> HealthConnectPrefs =
        { error("healthConnectPrefs seed not wired") },
)
