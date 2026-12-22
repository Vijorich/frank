package app.frank.chat

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.frank.chatvm.ChatRuntime
import app.frank.chatvm.ChatSettings
import app.frank.chatvm.ChatViewModel
import app.frank.connections.ConnectionRegistry
import app.frank.connections.ConnectionValidator
import app.frank.connections.ObfuscatedKeyVault
import app.frank.connections.ProviderStore
import app.frank.context.ContextSettings
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.health.HealthProfileRepository
import app.frank.household.HouseholdRepository
import app.frank.household.HouseholdToolExecutor
import app.frank.models.ModelSelection
import app.frank.nutrition.LocalWeeklySummary
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.NutritionToolExecutor
import app.frank.nutrition.WidgetsDisplayPort
import app.frank.nutrition.TestRepos
import app.frank.personas.PersonaRepository
import app.frank.settings.UiPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import java.io.File

/**
 * A real [ChatRuntime] over in-memory stores. The chat surfaces take the runtime
 * production injects, so tests build one here instead of passing a bag of nulls —
 * a missing dependency is then a compile error, not a silently empty sheet.
 */
internal fun testChatRuntime(
    ctx: Context = ApplicationProvider.getApplicationContext(),
    registry: ConnectionRegistry = testRegistry(ctx),
    personaRepo: PersonaRepository = PersonaRepository(TestStores.personas(TestDb.inMemory())),
    chatSettings: ChatSettings = ChatSettings(ctx),
    nutritionRepo: NutritionRepository =
        TestRepos.nutrition(),
    householdRepo: HouseholdRepository = HouseholdRepository(TestStores.household(TestDb.inMemory())),
    modelSelection: ModelSelection = ModelSelection(ctx),
    healthProfileRepo: HealthProfileRepository =
        HealthProfileRepository(TestStores.health(TestDb.inMemory())),
    contextSettings: ContextSettings = ContextSettings(ctx),
    uiPrefs: UiPrefs = UiPrefs(ctx),
): ChatRuntime = ChatRuntime(
    registry = registry,
    personaRepo = personaRepo,
    chatSettings = chatSettings,
    localWeeklySummary = LocalWeeklySummary(
        nutritionRepo,
        CoroutineScope(Dispatchers.Unconfined + Job()),
    ),
    nutritionTools = NutritionToolExecutor(
        repo = nutritionRepo,
        widgets = object : WidgetsDisplayPort {
            override fun isEnabled(): Boolean = false
            override fun setEnabled(on: Boolean) {}
        },
        exportDir = exportsDir(ctx),
    ),
    nutritionRepo = nutritionRepo,
    householdTools = HouseholdToolExecutor(householdRepo),
    modelSelection = modelSelection,
    healthProfileRepo = healthProfileRepo,
    contextSettings = contextSettings,
    uiPrefs = uiPrefs,
    strings = { resId, args -> ctx.getString(resId, *args) },
)

/** A registry over a fresh providers file: no connections unless a test commits one. */
internal fun testRegistry(ctx: Context): ConnectionRegistry = ConnectionRegistry(
    ProviderStore(ctx, "providers_test_${System.nanoTime()}"),
    ObfuscatedKeyVault(ctx),
    ConnectionValidator(),
    CoroutineScope(Dispatchers.Unconfined + Job()),
)

/**
 * The chat screen seam over real read models: tests wire the screen (and the VM
 * hand-built for it) without a null bag, so a dropped dependency fails to compile.
 */
internal fun testChatScreenDeps(
    store: ChatStore,
    vmFactory: (String) -> ChatViewModel,
    runtime: ChatRuntime = testChatRuntime(),
): ChatScreenDeps = ChatScreenDeps(
    runtime = runtime,
    store = store,
    vmFactory = vmFactory,
)

private fun exportsDir(ctx: Context): File =
    File(ctx.cacheDir, "chat-runtime-exports-${System.nanoTime()}").apply { mkdirs() }
