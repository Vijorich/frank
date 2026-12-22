package app.frank.backup

import app.frank.atomicMove
import app.frank.chat.ChatStore
import app.frank.chatvm.ChatSettings
import app.frank.context.ContextSettings
import app.frank.db.AppDatabase
import app.frank.db.DebouncedDomainStore
import app.frank.db.DomainStore
import app.frank.health.HealthProfileStore
import app.frank.healthconnect.HealthConnectPrefsPort
import app.frank.household.HouseholdStore
import app.frank.models.ModelSelection
import app.frank.notify.ReminderSettingsStore
import app.frank.nutrition.NutritionBackup
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.NutritionStore
import app.frank.personas.PersonaRepository
import app.frank.personas.PersonaStore
import app.frank.progressphotos.ProgressPhotoStore
import app.frank.ui.AppLanguage
import app.frank.settings.UiPrefs
import app.frank.uniqueTmpSuffix
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant

/**
 * Every repository/store the complete export and restore touch. Domains are read from
 * repository state; the two photo corpora are enumerated through their stores, so the
 * storage internals can be swapped without changing the backup format.
 */
class FullBackupSources(
    val nutritionRepo: NutritionRepository,
    val nutritionStore: NutritionStore,
    val householdStore: HouseholdStore,
    val healthProfileStore: HealthProfileStore,
    val personaStore: PersonaStore,
    /** Selected persona id for new chats: exported and restored alongside personas. */
    val personaRepo: PersonaRepository,
    val chatStore: ChatStore,
    val progressPhotoStore: ProgressPhotoStore,
    val reminderStore: ReminderSettingsStore,
    val uiPrefs: UiPrefs,
    val contextSettings: ContextSettings,
    val chatSettings: ChatSettings,
    // Non-null on purpose: the graph always provides them, and a nullable-with-default
    // here would silently drop model selection / HC auto-sync from every export if a
    // future wiring forgot to pass them (exactly one silent degradation, never again).
    val modelSelection: ModelSelection,
    val healthConnectPrefs: HealthConnectPrefsPort,
    /** Wizard-completion seam: [onboardingDone] feeds the export's settings block,
     *  [setOnboardingDone] runs in the restore tail. Defaults read the process
     *  singleton's mirror / do nothing; every production and test construction
     *  site passes a Context-backed pair (the singleton's async write needs one). */
    val onboardingDone: () -> Boolean = { app.frank.onboarding.OnboardingPrefs.isDone.value },
    val setOnboardingDone: () -> Unit = {},
    /** "Start over" seam: un-completes the wizard. Only the app-reset op calls
     *  this — a backup restore is one-way and must never un-complete onboarding
     *  (a restored weight history would then be endangered by the wizard's own
     *  first weigh-in, the exact collapse [AppSettingsBackup.onboardingDone]'s
     *  KDoc guards against). */
    val resetOnboardingDone: () -> Unit = {},
    /** Test construction seam: a concrete database. Production passes
     *  [databaseProvider] instead, because [AppStartup.database][app.frank.di.AppStartup]
     *  is a `lateinit` assigned by the IO loader — resolving it eagerly here made
     *  merely *touching* the graph's sources before dataReady throw. */
    database: AppDatabase? = null,
    /** Production seam: resolves the database at the moment an operation (restore,
     *  export, close) actually needs it, never at graph construction/first access.
     *  Takes precedence over [database] when both are supplied. */
    private val databaseProvider: (() -> AppDatabase?)? = null,
    /** Test-only construction seam (the graph's sources and the test-local bootstrap
     *  are the only writers of true): close() flushes the debounced stores, cancels
     *  the owned scope and closes the database. Production sources are process-long
     *  and never closed; a close() call on them is a no-op by this flag. */
    private val closable: Boolean = false,
    /** Scope shared by every store this source created; cancelled by [close]. */
    private val ownedScope: CoroutineScope? = null,
) {
    private val fixedDatabase: AppDatabase? = database

    /** Late-bound: the provider is only invoked when an operation reads the database. */
    val database: AppDatabase?
        get() = databaseProvider?.invoke() ?: fixedDatabase

    /** The stores a restore or export must quiesce, each named once: a store added
     *  later is awaited, suspended and resumed by the loops below instead of escaping
     *  one of them. A debounced store must implement [DebouncedDomainStore] to also be
     *  flushed by [close]; the compiler enforces the shared members, not that choice. */
    private val stores: List<DomainStore> = listOf(
        nutritionStore,
        householdStore,
        healthProfileStore,
        personaStore,
        chatStore,
    )

    /** Waits for the initial load of every store this source aggregates. A restore
     *  must await before adoption, or the loader would clobber the restored read-model. */
    suspend fun awaitReady() {
        stores.forEach { it.awaitReady() }
    }

    /** Suspends writes on the whole fan-out; pair with [resumeWrites] in a `finally`. */
    fun suspendWrites() {
        stores.forEach { it.suspendWrites() }
    }

    fun resumeWrites() {
        stores.forEach { it.resumeWrites() }
    }

    fun close() {
        if (!closable) return
        // Debounced writes must land before the DB goes away, and the stores' shared
        // scope must be cancelled so no late write fires against the closed database.
        bestEffort {
            runBlocking {
                stores.filterIsInstance<DebouncedDomainStore>().forEach { it.flush() }
            }
        }
        ownedScope?.cancel()
        bestEffort { database?.close() }
    }

    /** Empty on purpose: the test-source extension `FullBackupSources.local` (see
     *  TestFullBackupSources.kt) hangs off it, keeping the blocking bootstrap out of
     *  production code. */
    companion object
}

/** Serializes the two wholesale operations — a restore rewrites every domain, an
 *  export collects every domain — so they can never interleave (the UI refuses
 *  concurrent flows, but the export_all_data coach tool has no such guard). */
private val fullBackupOpMutex = Mutex()

/**
 * Serializes any operation that mutates or reads the wholesale backup stores with
 * exports and restores. The Danger Zone's narrow personalization reset uses this too,
 * so it can never clear a restored memory read-model or interleave with the restore's
 * settings tail while writes are suspended.
 */
internal suspend fun <T> withFullBackupOperation(block: suspend () -> T): T =
    fullBackupOpMutex.withLock { block() }

suspend fun collectFullBackup(
    sources: FullBackupSources,
    now: Instant = Instant.now()
): FullBackup {
    val nutrition = sources.nutritionRepo
    val household = sources.householdStore
    sources.awaitReady()
    return FullBackup(
        version = FullBackup.CURRENT_VERSION,
        exportedAtIso = now.toString(),
        nutrition = NutritionBackup(
            meals = nutrition.meals.value,
            mealItems = nutrition.mealItems.value,
            water = nutrition.water.value,
            measurements = nutrition.measurements.value,
            goals = nutrition.goals.value,
            settings = nutrition.settings.value,
            memory = nutrition.memory.value,
        ),
        healthProfile = sources.healthProfileStore.profile.value,
        personas = sources.personaStore.personas.value,
        household = HouseholdBackup(
            products = household.products.value,
            shoppingItems = household.shoppingItems.value,
            recipes = household.recipes.value,
            menuPlan = household.menuPlan.value,
        ),
        chats = sources.chatStore.exportChats(),
        settings = AppSettingsBackup(
            reminders = sources.reminderStore.settings.value,
            ui = sources.uiPrefs.snapshot(),
            context = sources.contextSettings.snapshot(),
            chat = sources.chatSettings.snapshot(),
            systemPromptEnabled = sources.chatSettings.systemPromptEnabled.value,
            personaSelection = sources.personaRepo.selected.value,
            modelSelection = sources.modelSelection.current.value,
            healthConnectAutoSync = sources.healthConnectPrefs.autoSync,
            healthConnectExport = sources.healthConnectPrefs.exportEnabled,
            appLanguage = AppLanguage.current(),
            onboardingDone = sources.onboardingDone(),
        ),
    )
}

/** Shortest export password the UI and the export tool accept. */
const val MIN_BACKUP_PASSWORD_CHARS = 8

/**
 * Streaming one-shot: collects every domain + chat and progress photos and writes the
 * encrypted export directly into [target] — no full-archive ByteArray in memory, file
 * IO on [Dispatchers.IO]. The write goes to a sibling temp file and is renamed into
 * place, so a failure or process death mid-write never leaves a truncated file at
 * [target] (the export_all_data tool reports this exact path to the user). The
 * password is only used to derive the AES key; it is never written to the archive.
 *
 * The state snapshot is taken under a write suspension of every store (and under the
 * restore/export mutex), so domains, chats and the photo file list come from ONE
 * consistent window. Photo BYTES stream afterwards, outside that window: files are
 * immutable once written and only the size-cap eviction can race a read — a racing
 * delete skips that photo, it never corrupts the archive.
 */
suspend fun writeFullExportZip(
    sources: FullBackupSources,
    target: File,
    password: CharArray,
    now: Instant = Instant.now(),
    readme: FullBackupReadme = ::fullBackupReadme,
): FullExportStats {
    require(password.isNotEmpty()) { "backup password must not be empty" }
    return fullBackupOpMutex.withLock {
        val (backup, photos, progressPhotos) = withQuiescedStores(sources) {
            Triple(
                collectFullBackup(sources, now),
                sources.chatStore.exportPhotoFiles(),
                sources.progressPhotoStore.list(),
            )
        }
        withContext(Dispatchers.IO) {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, target.name + uniqueTmpSuffix())
            try {
                val stats = tmp.outputStream().buffered().use { fileOut ->
                    val encrypted = BackupCrypto.encryptingStream(fileOut, password)
                    writeFullBackupZip(
                        backup,
                        photos.asSequence(),
                        progressPhotos.asSequence().map { it.id to it.file },
                        encrypted,
                        readme,
                    )
                }
                atomicMove(tmp, target)
                stats
            } catch (e: Exception) {
                tmp.delete()
                throw e
            }
        }
    }
}

/** Runs [block] with every store's writes suspended: mutations fail fast instead of
 *  landing inside (or right after) a wholesale restore/export the caller is staging. */
private suspend fun <T> withQuiescedStores(sources: FullBackupSources, block: suspend () -> T): T {
    sources.suspendWrites()
    try {
        return block()
    } finally {
        sources.resumeWrites()
    }
}

/**
 * Applies a parsed export to every domain. Database-backed domains are restored in ONE
 * Room transaction; the chat photo root is swapped in after the commit (marker-anchored,
 * so process death mid-swap is finished at the next launch) and preferences land last.
 * The returned [RestoreOutcome] reports any photo corpus left in a degraded state.
 * Mutually exclusive with [writeFullExportZip].
 */
internal suspend fun restoreFullBackup(
    parsed: ParsedFullBackup,
    sources: FullBackupSources,
): RestoreOutcome = fullBackupOpMutex.withLock {
    BackupRestorer.restore(parsed, sources)
}

/** Runs [block], discarding any failure deliberately — the attempt is the point.
 *  An explicit helper (not a bare `runCatching`) so the discarded result is the
 *  point rather than a compile warning. */
private inline fun bestEffort(block: () -> Unit) {
    try {
        block()
    } catch (_: Throwable) {
        // Intentionally ignored: see the KDoc.
    }
}

/** Deletes backup staging left by a process that died mid-operation: photo-import
 *  dirs (Files.createTempDirectory resolves into the app cache dir on Android) and
 *  half-written or un-published export files. Name-scoped: only generic `*.tmp`
 *  leftovers and the auto-backup's own staged `frank-backup-*.fbk` archives are
 *  removed, never a foreign file someone else put in the cache dir. Idempotent —
 *  call at startup.
 *
 *  Known race, deliberate: WorkManager can dispatch a live auto-backup worker while
 *  this sweep runs (e.g. a backoff that expired across process death), and the sweep
 *  may then delete that worker's staged archive mid-publish. The export fails with
 *  WRITE_FAILED and WorkManager retries it — self-healing, and never a corrupt or
 *  fake backup. Do not "fix" this by sparing young files: the process-death
 *  leftovers this sweep exists for are exactly the ones with no live owner. */
fun sweepStaleBackupTemp(cacheDir: File) {
    cacheDir.listFiles { f -> f.isDirectory && f.name.startsWith("frank-import-photos") }
        ?.forEach { it.deleteRecursively() }
    File(cacheDir, "exports").listFiles { f ->
        f.isFile && (f.name.endsWith(".tmp") || isStagedBackupArchiveName(f.name))
    }?.forEach { it.delete() }
}

/** True for a completed auto-backup archive staged in the export cache but never
 *  published into the user's SAF tree (process death between the archive write and
 *  the SAF copy). Matches [BackupAutoSettings.ARCHIVE_PREFIX]/`ARCHIVE_SUFFIX` only. */
internal fun isStagedBackupArchiveName(name: String): Boolean =
    name.startsWith(BackupAutoSettings.ARCHIVE_PREFIX) &&
        name.endsWith(BackupAutoSettings.ARCHIVE_SUFFIX)
