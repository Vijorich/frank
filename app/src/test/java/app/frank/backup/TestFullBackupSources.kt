package app.frank.backup

import android.content.Context
import app.frank.chat.ChatStore
import app.frank.chatvm.ChatSettings
import app.frank.context.ContextSettings
import app.frank.db.AppDatabase
import app.frank.db.DatabaseFactory
import app.frank.health.HealthProfileStore
import app.frank.healthconnect.HealthConnectPrefs
import app.frank.household.HouseholdStore
import app.frank.models.ModelSelection
import app.frank.notify.ReminderSettingsStore
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.NutritionStore
import app.frank.onboarding.OnboardingPrefs
import app.frank.personas.PersonaRepository
import app.frank.personas.PersonaStore
import app.frank.progressphotos.ProgressPhotoStore
import app.frank.settings.UiPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import java.io.File

/** Test-only bootstrap for [FullBackupSources] (moved out of production, where nothing
 *  ever constructed it): all-on-disk stores rooted at [dir] with context-backed prefs,
 *  blocking until every store finished its initial load. Call [FullBackupSources.close]
 *  when done — it flushes the debounced stores, cancels the owned scope and closes the
 *  database. The onboarding seam defaults to the real [OnboardingPrefs]; tests that
 *  need a deterministic flag pass their own lambdas. */
fun FullBackupSources.Companion.local(
    context: Context,
    dir: File,
    onboardingDone: () -> Boolean = { OnboardingPrefs.isDone.value },
    setOnboardingDone: () -> Unit = { OnboardingPrefs.setDone(context) },
    resetOnboardingDone: () -> Unit = { OnboardingPrefs.reset(context) },
): FullBackupSources {
    val database: AppDatabase =
        runBlocking { DatabaseFactory.open(context, File(dir, DatabaseFactory.DB_NAME)) }
    // One scope owned by this source: close() flushes and cancels it, so the stores'
    // debounced writers can never outlive the database.
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val store = NutritionStore(database, scope)
    val household = HouseholdStore(database, scope)
    val health = HealthProfileStore(database, scope)
    val personas = PersonaStore(database, scope)
    val chats = ChatStore(database, BackupRestorer.chatPhotosRoot(dir), scope = scope)
    val progressPhotos = ProgressPhotoStore(File(dir, ProgressPhotoStore.DIRECTORY_NAME))
    val sources = FullBackupSources(
        nutritionRepo = NutritionRepository(store),
        nutritionStore = store,
        householdStore = household,
        healthProfileStore = health,
        personaStore = personas,
        personaRepo = PersonaRepository(personas),
        chatStore = chats,
        progressPhotoStore = progressPhotos,
        reminderStore = ReminderSettingsStore(context),
        uiPrefs = UiPrefs.get(context),
        contextSettings = ContextSettings(context),
        chatSettings = ChatSettings(context),
        // Context-backed like the real graph, so the round-trip tests exercise the
        // model-selection and HC-autosync export/restore paths instead of the old
        // always-null branch.
        modelSelection = ModelSelection(context),
        healthConnectPrefs = HealthConnectPrefs(context),
        onboardingDone = onboardingDone,
        setOnboardingDone = setOnboardingDone,
        resetOnboardingDone = resetOnboardingDone,
        database = database,
        closable = true,
        ownedScope = scope,
    )
    runBlocking { sources.awaitReady() }
    return sources
}
