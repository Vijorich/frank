package app.frank.chatvm

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.frank.chat.ChatStore
import app.frank.connections.ConnectionRegistry
import app.frank.connections.ConnectionStatus
import app.frank.connections.ConnectionValidator
import app.frank.connections.ObfuscatedKeyVault
import app.frank.connections.ProviderKind
import app.frank.connections.ProviderStore
import app.frank.context.ContextSettings
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.health.HealthProfileRepository
import app.frank.household.HouseholdRepository
import app.frank.household.HouseholdToolExecutor
import app.frank.llm.LlmClient
import app.frank.llm.LlmModel
import app.frank.llm.ToolDef
import app.frank.models.ModelRef
import app.frank.models.ModelSelection
import app.frank.nutrition.LocalWeeklySummary
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.NutritionToolExecutor
import app.frank.nutrition.WidgetsDisplayPort
import app.frank.personas.PersonaRepository
import app.frank.settings.UiPrefs
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import java.io.File

class ChatVmDepsHarness(
    engine: MockEngine,
) {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val db = TestDb.inMemory()

    val registry: ConnectionRegistry
    val modelSelection = ModelSelection(ctx)

    init {
        val registryScope = CoroutineScope(Dispatchers.Unconfined + Job())
        val validator = ConnectionValidator(
            HttpClient(engine) {
                install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
            },
        )
        registry = ConnectionRegistry(
            ProviderStore(ctx, "providers_cvm_${System.nanoTime()}"),
            ObfuscatedKeyVault(ctx),
            validator,
            registryScope,
        )
    }

    fun selectCloud(connId: String, modelId: String) {
        modelSelection.set(ModelRef.Cloud(connId, modelId))
    }

    suspend fun seedConnectedProvider(
        displayName: String,
        modelId: String?,
        kind: ProviderKind = ProviderKind.OPENAI_COMPAT,
        apiKey: String = "k",
    ): String {
        val id = registry.commitConnection(
            status = ConnectionStatus.Connected(if (modelId != null) listOf(LlmModel(modelId)) else emptyList()),
            kind = kind,
            name = displayName,
            baseUrlOverride = null,
            apiKey = apiKey,
            modelId = modelId,
        )
        awaitProvider(id)
        return id
    }

    suspend fun awaitProvider(id: String) {
        registry.connections.first { list -> list.any { it.first.id == id } }
    }

    fun runtime(
        nutritionRepoOverride: NutritionRepository? = null,
        chatSettingsOverride: ChatSettings? = null,
        contextSettingsOverride: ContextSettings? = null,
    ): ChatRuntime {
        val dir = File(ctx.filesDir, "cvm-rt-${System.nanoTime()}").apply { mkdirs() }
        val repo = nutritionRepoOverride ?: NutritionRepository(TestStores.nutrition(db))
        return ChatRuntime(
            registry = registry,
            personaRepo = PersonaRepository(TestStores.personas(db)),
            chatSettings = chatSettingsOverride ?: ChatSettings(ctx),
            localWeeklySummary = LocalWeeklySummary(
                repo,
                CoroutineScope(Dispatchers.Unconfined + Job())
            ),
            nutritionTools = NutritionToolExecutor(
                repo = repo,
                widgets = object : WidgetsDisplayPort {
                    override fun isEnabled(): Boolean = false
                    override fun setEnabled(on: Boolean) {}
                },
                exportDir = File(dir, "exports"),
            ),
            nutritionRepo = repo,
            householdTools = HouseholdToolExecutor(HouseholdRepository(TestStores.household(db))),
            modelSelection = modelSelection,
            healthProfileRepo = HealthProfileRepository(TestStores.health(db)),
            contextSettings = contextSettingsOverride ?: ContextSettings(ctx),
            uiPrefs = UiPrefs(ctx),
            strings = { resId, args -> ctx.getString(resId, *args) },
        )
    }

    fun manager(
        store: ChatStore,
        scope: CoroutineScope,
        llm: LlmClient? = null,
        tools: ToolExecutorPort? = null,
        toolDefs: (() -> List<ToolDef>)? = null,
        ioHop: IoHop = IoHop.Direct,
        parseDispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
        runtimeOverride: ChatRuntime? = null,
    ): ChatRunManager = ChatRunManager(
        store = store,
        runtime = lazyOf(runtimeOverride ?: runtime()),
        scope = scope,
        ioHop = ioHop,
        parseDispatcher = parseDispatcher,
        llmOverride = llm,
        toolsOverride = tools,
        toolDefsOverride = toolDefs,
    )

    fun vm(
        store: ChatStore,
        chatId: String,
        scope: CoroutineScope,
        llm: LlmClient? = null,
        tools: ToolExecutorPort? = null,
        ioHop: IoHop = IoHop.Direct,
        parseDispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
        runtimeOverride: ChatRuntime? = null,
    ): ChatViewModel {
        // The VM and its run manager share one runtime, the same pairing the graph
        // wires in production.
        val rt = runtimeOverride ?: runtime()
        return ChatViewModel(
            chatId = chatId,
            store = store,
            runManager = manager(
                store, scope, llm, tools,
                ioHop = ioHop, parseDispatcher = parseDispatcher,
                runtimeOverride = rt,
            ),
            runtime = rt,
        )
    }
}

/** A VM over an already-built manager: its read models are that manager's own
 *  runtime, the pairing the graph wires. */
internal fun chatVmOver(manager: ChatRunManager, chatId: String): ChatViewModel =
    ChatViewModel(chatId, manager.store, manager, manager.runtime.value)

internal fun chatVmOkEngine(
    modelId: String = "gpt",
    requests: MutableList<String> = mutableListOf(),
): MockEngine = MockEngine { request ->
    requests += request.url.toString()
    respond(
        """{"data":[{"id":"$modelId"}]}""",
        HttpStatusCode.OK,
        headersOf(HttpHeaders.ContentType, "application/json"),
    )
}
