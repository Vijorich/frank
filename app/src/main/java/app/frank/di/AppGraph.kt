package app.frank.di

import android.app.Application
import android.content.Context
import app.frank.StringsResolver
import app.frank.backup.AppResetter
import app.frank.backup.BackupPrefs
import app.frank.backup.BackupRestorer
import app.frank.backup.BackupSecrets
import app.frank.backup.PersonalizationResetter
import app.frank.onboarding.OnboardingPrefs
import app.frank.backup.FullBackupSources
import app.frank.backup.localizedFullBackupReadme
import app.frank.backup.writeFullExportZip
import app.frank.chat.ChatScreenDeps
import app.frank.chat.ChatStore
import app.frank.chatvm.ChatListDeps
import app.frank.chatvm.ChatRunManager
import app.frank.chatvm.ChatRuntime
import app.frank.chatvm.ChatSettings
import app.frank.chatvm.ChatViewModel
import app.frank.connections.AutoConnector
import app.frank.connections.ConnectionRegistry
import app.frank.connections.ConnectionValidator
import app.frank.connections.KeyVault
import app.frank.connections.ProviderStore
import app.frank.context.ContextSettings
import app.frank.db.AppDatabase
import app.frank.health.HealthProfileRepository
import app.frank.health.HealthProfileStore
import app.frank.health.allowsCycleTracking
import app.frank.healthconnect.AndroidHealthConnectController
import app.frank.healthconnect.CycleTrackingPort
import app.frank.healthconnect.HealthConnectClientSink
import app.frank.healthconnect.HealthConnectClientSource
import app.frank.healthconnect.HealthConnectExport
import app.frank.healthconnect.HealthConnectPrefs
import app.frank.healthconnect.HealthConnectPrefsPort
import app.frank.healthconnect.HealthConnectSync
import app.frank.household.HouseholdRepository
import app.frank.household.HouseholdStore
import app.frank.household.HouseholdToolExecutor
import app.frank.household.PlanMealLogger
import app.frank.planning.PlanMealService
import app.frank.models.ModelSelection
import app.frank.notify.ReminderMirror
import app.frank.notify.ReminderScheduler
import app.frank.notify.ReminderSettingsStore
import app.frank.nutrition.BarcodeLookup
import app.frank.nutrition.LocalWeeklySummary
import app.frank.nutrition.CycleContext
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.NutritionStore
import app.frank.nutrition.NutritionToolExecutor
import app.frank.nutrition.ReminderRearm
import app.frank.nutrition.ReminderSettingsPort
import app.frank.nutrition.StoreReminderSettingsPort
import app.frank.nutrition.WidgetsDisplayPort
import app.frank.personas.PersonaRepository
import app.frank.personas.PersonaStore
import app.frank.progressphotos.ProgressPhotoStore
import app.frank.settings.UiPrefs
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.Qualifier
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metrox.android.MetroAppComponentProviders
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File

/** Cycle context visible to prompts and insights: hidden for a male profile
 *  (the stored period data stays in Health Connect/health prefs until a sync
 *  or toggle wipe), and a not-yet-ready profile fails open like before. */
internal fun gatedCycleContext(
    periodStarts: () -> List<String>,
    flowLog: () -> List<String>,
    allowed: () -> Boolean,
): CycleContext = object : CycleContext {
    private fun cycleAllowed(): Boolean = runCatching { allowed() }.getOrDefault(true)

    override fun periodStarts(): List<String> =
        if (cycleAllowed()) periodStarts() else emptyList()

    override fun flowLog(): List<String> =
        if (cycleAllowed()) flowLog() else emptyList()
}

/** Separates the providers-file DataStore name from any other [String] binding. */
@Qualifier
annotation class ProvidersFileName

/**
 * The application dependency graph. Owns every process-wide singleton; UI reads it
 * through `App.graph` and per-screen deps objects.
 *
 * Constructor-injected components (services, receivers) resolve through
 * [MetroAppComponentProviders] via `MetroAppComponentFactory`.
 */
@DependencyGraph(AppScope::class)
interface AppGraph : MetroAppComponentProviders {

    @DependencyGraph.Factory
    fun interface Factory {
        fun create(
            @Provides app: Application,
            @Provides scope: CoroutineScope,
            @Provides @ProvidersFileName providersFileName: String,
        ): AppGraph
    }

    val appStartup: AppStartup
    val registry: ConnectionRegistry
    val chatStore: ChatStore
    val chatRunManager: ChatRunManager
    /** The one [ChatRuntime] every chat surface wires against, so a deps bag can
     *  carry the runtime itself instead of a parallel list of its read models. */
    val chatRuntime: ChatRuntime
    val personaStore: PersonaStore
    val personaRepo: PersonaRepository
    val healthProfileStore: HealthProfileStore
    val healthProfileRepo: HealthProfileRepository
    val contextSettings: ContextSettings
    val nutritionStore: NutritionStore
    val nutritionRepo: NutritionRepository
    val barcodeLookup: BarcodeLookup
    val nutritionTools: NutritionToolExecutor
    val householdStore: HouseholdStore
    val householdRepo: HouseholdRepository
    val householdTools: HouseholdToolExecutor
    val localWeeklySummary: LocalWeeklySummary
    val healthConnectController: AndroidHealthConnectController
    val progressPhotoStore: ProgressPhotoStore
    val uiPrefs: UiPrefs
    val reminderSettingsStore: ReminderSettingsStore
    val reminderMirror: ReminderMirror
    val backupPrefs: BackupPrefs
    val backupSecrets: BackupSecrets
    val autoConnector: AutoConnector
    val chatSettings: ChatSettings
    val modelSelection: ModelSelection
    val strings: StringsResolver
    val chatListDeps: ChatListDeps
    val chatScreenDeps: ChatScreenDeps

    /** Fresh snapshot of everything the complete export/restore touches. */
    val fullBackupSources: FullBackupSources

    /** The danger zone's "start over" action, built on the same sources. */
    val appResetter: AppResetter

    /** Narrow personalization-only reset from the Danger Zone. */
    val personalizationResetter: PersonalizationResetter

    @Provides
    fun appContext(app: Application): Context = app

    @Provides
    @SingleIn(AppScope::class)
    fun appDatabase(startup: AppStartup): AppDatabase = startup.database

    @Provides
    fun strings(app: Application): StringsResolver = StringsResolver { resId, args ->
        app.getString(resId, *args)
    }

    @Provides
    @SingleIn(AppScope::class)
    fun uiPrefs(app: Application): UiPrefs = UiPrefs.get(app)

    @Provides
    @SingleIn(AppScope::class)
    fun providerStore(app: Application, @ProvidersFileName fileName: String): ProviderStore =
        ProviderStore(app, fileName)

    @Provides
    @SingleIn(AppScope::class)
    fun connectionValidator(): ConnectionValidator = ConnectionValidator()

    /** The Keystore key itself stays lazy inside the vault; nothing is generated until first use. */
    @Provides
    @SingleIn(AppScope::class)
    fun keyVault(app: Application): KeyVault = KeyVault(app)

    @Provides
    @SingleIn(AppScope::class)
    fun connectionRegistry(
        store: ProviderStore,
        vault: KeyVault,
        validator: ConnectionValidator,
        scope: CoroutineScope,
    ): ConnectionRegistry = ConnectionRegistry(store, vault, validator, scope)

    @Provides
    @SingleIn(AppScope::class)
    fun autoConnector(
        scope: CoroutineScope,
        store: ProviderStore,
        registry: ConnectionRegistry,
        uiPrefs: UiPrefs,
    ): AutoConnector = AutoConnector(
        scope = scope,
        keyBackedProviderIds = {
            withContext(Dispatchers.IO) {
                // AI off means no provider traffic: revalidation stays idle until
                // the user turns AI features back on.
                if (!uiPrefs.aiFeaturesEnabled.value) {
                    emptyList()
                } else {
                    val providers = store.providers.first()
                    // keyOf hops to IO for the vault read, so a plain loop (its
                    // predicate would have to be suspend for filter/map).
                    val ids = mutableListOf<String>()
                    for (connection in providers) {
                        if (registry.keyOf(connection.id) != null) ids += connection.id
                    }
                    ids
                }
            }
        },
        refreshProvider = { registry.refresh(it) },
    )

    @Provides
    @SingleIn(AppScope::class)
    fun nutritionStore(db: AppDatabase): NutritionStore = NutritionStore(db)

    @Provides
    @SingleIn(AppScope::class)
    fun householdStore(db: AppDatabase): HouseholdStore = HouseholdStore(db)

    @Provides
    @SingleIn(AppScope::class)
    fun personaStore(db: AppDatabase): PersonaStore = PersonaStore(db)

    @Provides
    @SingleIn(AppScope::class)
    fun healthProfileStore(db: AppDatabase): HealthProfileStore = HealthProfileStore(db)

    // Provided, not @Inject: the nullable-Context primary also carries the no-DataStore
    // test constructor, and Metro must never guess into defaulted/alternate paths.
    @Provides
    @SingleIn(AppScope::class)
    fun personaRepository(store: PersonaStore, app: Application): PersonaRepository =
        PersonaRepository(store, app)

    @Provides
    @SingleIn(AppScope::class)
    fun householdRepository(
        store: HouseholdStore,
        nutritionRepo: NutritionRepository
    ): HouseholdRepository =
    // Menu-plan "today" must match the diary: the coach tools promise the diary's
        // time zone, which lives in the nutrition settings.
        HouseholdRepository(store, zone = nutritionRepo::zone)

    @Provides
    @SingleIn(AppScope::class)
    fun chatStore(db: AppDatabase, app: Application, strings: StringsResolver): ChatStore =
        ChatStore(
            db,
            BackupRestorer.chatPhotosRoot(app.filesDir),
            sessionSyncIntervalMs = 500L,
            strings = strings,
        )

    @Provides
    @SingleIn(AppScope::class)
    fun widgetsPort(uiPrefs: UiPrefs): WidgetsDisplayPort = UiPrefsWidgetsPort(uiPrefs)

    @Provides
    @SingleIn(AppScope::class)
    fun barcodeLookup(app: Application): BarcodeLookup =
        BarcodeLookup(cacheFile = File(app.cacheDir, "barcode-lookup.json"))

    @Provides
    @SingleIn(AppScope::class)
    fun nutritionTools(
        repo: NutritionRepository,
        widgets: WidgetsDisplayPort,
        app: Application,
        barcodeLookup: BarcodeLookup,
        profileRepo: HealthProfileRepository,
        backupSources: () -> FullBackupSources,
        strings: StringsResolver,
        reminders: ReminderSettingsPort,
    ): NutritionToolExecutor {
        return NutritionToolExecutor(
            repo = repo,
            widgets = widgets,
            exportDir = File(app.cacheDir, "exports"),
            barcodeLookup = barcodeLookup,
            profileProvider = { profileRepo.profile.value },
            writeFullExportZip = { target, password ->
                writeFullExportZip(
                    backupSources(),
                    target,
                    password,
                    readme = localizedFullBackupReadme(strings),
                )
            },
            profileUpdater = { transform -> profileRepo.update(transform) },
            reminders = reminders,
        )
    }

    @Provides
    @SingleIn(AppScope::class)
    fun householdTools(
        repo: HouseholdRepository,
        widgets: WidgetsDisplayPort,
        nutritionRepo: NutritionRepository,
    ): HouseholdToolExecutor =
        HouseholdToolExecutor(
            repo = repo,
            widgets = widgets,
            // The one household -> diary write path: shared with both plan UI surfaces.
            planMeals = PlanMealService(repo, nutritionRepo).let { service ->
                PlanMealLogger { request -> service.logSlot(request) }
            },
        )

    @Provides
    @SingleIn(AppScope::class)
    fun localWeeklySummary(
        nutritionRepo: NutritionRepository,
        scope: CoroutineScope,
        cycle: CycleContext,
    ): LocalWeeklySummary = LocalWeeklySummary(nutritionRepo, scope, cycle)

    @Provides
    @SingleIn(AppScope::class)
    fun chatRuntime(
        registry: ConnectionRegistry,
        personaRepo: PersonaRepository,
        chatSettings: ChatSettings,
        localWeeklySummary: LocalWeeklySummary,
        nutritionTools: NutritionToolExecutor,
        nutritionRepo: NutritionRepository,
        householdTools: HouseholdToolExecutor,
        modelSelection: ModelSelection,
        healthProfileRepo: HealthProfileRepository,
        contextSettings: ContextSettings,
        uiPrefs: UiPrefs,
        strings: StringsResolver,
    ): ChatRuntime = ChatRuntime(
        registry = registry,
        personaRepo = personaRepo,
        chatSettings = chatSettings,
        localWeeklySummary = localWeeklySummary,
        nutritionTools = nutritionTools,
        nutritionRepo = nutritionRepo,
        householdTools = householdTools,
        modelSelection = modelSelection,
        healthProfileRepo = healthProfileRepo,
        contextSettings = contextSettings,
        uiPrefs = uiPrefs,
        strings = strings,
    )

    @Provides
    @SingleIn(AppScope::class)
    fun chatRunManager(
        store: ChatStore,
        runtime: Lazy<ChatRuntime>,
        scope: CoroutineScope,
    ): ChatRunManager = ChatRunManager(store, runtime, scope)

    @Provides
    fun chatListDeps(store: ChatStore, runManager: ChatRunManager): ChatListDeps =
        ChatListDeps(store, runManager)

    @Provides
    fun chatScreenDeps(
        store: ChatStore,
        runManager: ChatRunManager,
        runtime: ChatRuntime,
    ): ChatScreenDeps = ChatScreenDeps(
        // Same runtime the run manager resolves turns with: the screen's read models
        // and the turn can never disagree.
        runtime = runtime,
        store = store,
        // Runs when a chat route composes (post-dataReady), not while the graph builds.
        vmFactory = { chatId -> ChatViewModel(chatId, store, runManager, runtime) },
    )

    @Provides
    @SingleIn(AppScope::class)
    fun progressPhotoStore(app: Application): ProgressPhotoStore =
        ProgressPhotoStore(File(app.filesDir, ProgressPhotoStore.DIRECTORY_NAME))

    @Provides
    @SingleIn(AppScope::class)
    fun healthConnectPrefsImpl(app: Application): HealthConnectPrefs = HealthConnectPrefs(app)

    @Provides
    @SingleIn(AppScope::class)
    fun healthConnectPrefs(prefs: HealthConnectPrefs): HealthConnectPrefsPort = prefs

    @Provides
    @SingleIn(AppScope::class)
    fun cycleTracking(prefs: HealthConnectPrefs): CycleTrackingPort = prefs

    @Provides
    @SingleIn(AppScope::class)
    fun cycleContext(
        prefs: HealthConnectPrefs,
        healthProfileRepo: HealthProfileRepository,
    ): CycleContext = gatedCycleContext(
        periodStarts = { prefs.periodStarts() },
        flowLog = { prefs.flowLog() },
        allowed = { healthProfileRepo.profile.value.sex.allowsCycleTracking() },
    )

    @Provides
    @SingleIn(AppScope::class)
    fun healthConnectSync(
        app: Application,
        nutritionRepo: NutritionRepository,
        healthProfileRepo: HealthProfileRepository,
        prefs: HealthConnectPrefsPort,
        cycle: CycleTrackingPort,
    ): HealthConnectSync =
        HealthConnectSync(HealthConnectClientSource(app), nutritionRepo, healthProfileRepo, prefs, cycle)

    @Provides
    @SingleIn(AppScope::class)
    fun healthConnectExport(
        app: Application,
        nutritionRepo: NutritionRepository,
        prefs: HealthConnectPrefsPort,
    ): HealthConnectExport = HealthConnectExport(
        // The sink stamps records with the diary zone's offset at each
        // instant — never a hard-coded UTC.
        HealthConnectClientSink(app) { nutritionRepo.zone() },
        nutritionRepo,
        prefs,
    )

    @Provides
    @SingleIn(AppScope::class)
    fun healthConnectController(
        app: Application,
        sync: HealthConnectSync,
        export: HealthConnectExport,
        prefs: HealthConnectPrefsPort,
        cycle: CycleTrackingPort,
    ): AndroidHealthConnectController = AndroidHealthConnectController(app, sync, export, prefs, cycle)

    @Provides
    @SingleIn(AppScope::class)
    fun reminderSettingsStore(
        app: Application,
        nutritionRepo: NutritionRepository,
    ): ReminderSettingsStore = ReminderSettingsStore(
        app,
        zoneProvider = { nutritionRepo.zone() },
        diaryTimeZoneProvider = { nutritionRepo.settings.value.timezone },
        waterTrackingProvider = { nutritionRepo.settings.value.waterTrackingEnabled },
        observeExternalWrites = true,
    )

    /** The one owner of the cold-receiver snapshots: [ReminderMirror] watches the diary
     *  settings and drives [ReminderSettingsStore.rememberWaterTracking] /
     *  [ReminderSettingsStore.rememberDiaryZone] from that single observation point, so
     *  a new writer of either field cannot disarm alarms by forgetting a collector. */
    @Provides
    @SingleIn(AppScope::class)
    fun reminderMirror(
        store: ReminderSettingsStore,
        nutritionRepo: NutritionRepository,
    ): ReminderMirror = ReminderMirror(store, nutritionRepo.settings)

    /** Arms the alarms the coach's reminder edits ask for, through App.kt's own call:
     *  `ReminderScheduler.schedule(settings, settings.zone())`. */
    @Provides
    @SingleIn(AppScope::class)
    fun reminderRearm(app: Application): ReminderRearm =
        ReminderRearm { settings, zone -> ReminderScheduler(app).schedule(settings, zone) }

    @Provides
    @SingleIn(AppScope::class)
    fun reminderSettingsPort(
        store: ReminderSettingsStore,
        rearm: ReminderRearm,
    ): ReminderSettingsPort = StoreReminderSettingsPort(store, rearm)

    @Provides
    @SingleIn(AppScope::class)
    fun backupPrefs(app: Application): BackupPrefs =
        BackupPrefs(app)

    @Provides
    @SingleIn(AppScope::class)
    fun backupSecrets(app: Application): BackupSecrets =
        BackupSecrets(app)

    /** Same sources the export/restore use, so a reset and a restore can never
     *  disagree about what a wholesale domain write means. */
    @Provides
    @SingleIn(AppScope::class)
    fun appResetter(
        sources: FullBackupSources,
        store: ProviderStore,
        vault: KeyVault,
        secrets: BackupSecrets,
    ): AppResetter = AppResetter(
        sources = sources,
        providerStore = store,
        vault = vault,
        backupSecrets = secrets,
    )

    @Provides
    @SingleIn(AppScope::class)
    fun personalizationResetter(sources: FullBackupSources): PersonalizationResetter =
        PersonalizationResetter(sources)

    /**
     * The DataStore-backed settings singletons (plus the backup vault) [AppStartup]
     * seeds on its IO loader. Function types keep graph construction IO-free: the
     * providers only resolve when the loader invokes them.
     */
    @Provides
    @SingleIn(AppScope::class)
    fun startupSettingsSeeds(
        uiPrefs: () -> UiPrefs,
        backupPrefs: () -> BackupPrefs,
        backupSecrets: () -> BackupSecrets,
        chatSettings: () -> ChatSettings,
        contextSettings: () -> ContextSettings,
        reminderSettingsStore: () -> ReminderSettingsStore,
        healthConnectPrefs: () -> HealthConnectPrefs,
    ): StartupSettingsSeeds = StartupSettingsSeeds(
        uiPrefs = uiPrefs,
        backupPrefs = backupPrefs,
        backupSecrets = backupSecrets,
        chatSettings = chatSettings,
        contextSettings = contextSettings,
        reminderSettingsStore = reminderSettingsStore,
        healthConnectPrefs = healthConnectPrefs,
    )

    @Provides
    fun fullBackupSources(
        app: Application,
        nutritionRepo: NutritionRepository,
        nutritionStore: NutritionStore,
        householdStore: HouseholdStore,
        healthProfileStore: HealthProfileStore,
        personaStore: PersonaStore,
        personaRepo: PersonaRepository,
        chatStore: ChatStore,
        progressPhotoStore: ProgressPhotoStore,
        reminderStore: ReminderSettingsStore,
        uiPrefs: UiPrefs,
        contextSettings: ContextSettings,
        chatSettings: ChatSettings,
        modelSelection: ModelSelection,
        healthConnectPrefs: HealthConnectPrefsPort,
        startup: AppStartup,
    ): FullBackupSources = FullBackupSources(
        nutritionRepo = nutritionRepo,
        nutritionStore = nutritionStore,
        householdStore = householdStore,
        healthProfileStore = healthProfileStore,
        personaStore = personaStore,
        personaRepo = personaRepo,
        chatStore = chatStore,
        progressPhotoStore = progressPhotoStore,
        reminderStore = reminderStore,
        uiPrefs = uiPrefs,
        contextSettings = contextSettings,
        chatSettings = chatSettings,
        modelSelection = modelSelection,
        healthConnectPrefs = healthConnectPrefs,
        onboardingDone = { OnboardingPrefs.isDone.value },
        setOnboardingDone = { OnboardingPrefs.setDone(app.applicationContext) },
        resetOnboardingDone = { OnboardingPrefs.reset(app.applicationContext) },
        // Deferred: AppStartup.database is assigned by the IO loader, so the graph's
        // sources must be constructible (and readable) before dataReady.
        databaseProvider = { startup.database },
    )
}

/** Bridges widget enablement between the coach tools and [UiPrefs]. */
private class UiPrefsWidgetsPort(private val uiPrefs: UiPrefs) : WidgetsDisplayPort {
    override fun isEnabled(): Boolean = uiPrefs.widgetsEnabled.value
    override fun setEnabled(on: Boolean) = uiPrefs.setWidgetsEnabled(on)
}
