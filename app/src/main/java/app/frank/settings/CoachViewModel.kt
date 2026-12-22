package app.frank.settings

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.frank.App
import app.frank.chatvm.ChatSettings
import app.frank.chatvm.PromptVariablesFactory
import app.frank.context.ContextBlock
import app.frank.context.ContextSettings
import app.frank.context.ContextTemplates
import app.frank.context.PromptVariables
import app.frank.health.HealthProfileRepository
import app.frank.nutrition.LocalWeeklySummary
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.maxByLoggedAt
import app.frank.settings.UiPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

data class CoachScreenDeps(
    val contextSettings: ContextSettings,
    val healthProfileRepo: HealthProfileRepository,
    val nutritionRepo: NutritionRepository,
    val localWeeklySummary: LocalWeeklySummary,
    val chatSettings: ChatSettings,
    val uiPrefs: UiPrefs,
) {
    companion object {
        fun fromGraph(): CoachScreenDeps = CoachScreenDeps(
            contextSettings = App.graph.contextSettings,
            healthProfileRepo = App.graph.healthProfileRepo,
            nutritionRepo = App.graph.nutritionRepo,
            localWeeklySummary = App.graph.localWeeklySummary,
            chatSettings = App.graph.chatSettings,
            uiPrefs = App.graph.uiPrefs,
        )
    }
}

@Immutable
data class CoachUiState(
    val systemPromptOn: Boolean = true,
    val householdTools: Boolean = true,
    val importExportTools: Boolean = true,
    val healthReads: Boolean = true,
    val widgetsEnabled: Boolean = true,
    val systemDataContext: Boolean = true,
    val profileContext: Boolean = true,
    val memoryContext: Boolean = true,
    val weeklyContext: Boolean = true,
    val systemDataTemplate: String = ContextTemplates.SYSTEM_DATA,
    val profileTemplate: String = ContextTemplates.PROFILE,
    val memoryTemplate: String = ContextTemplates.MEMORY,
    val weeklyTemplate: String = ContextTemplates.WEEKLY,
    /** Sampling temperature override; null means "provider default". */
    val temperature: Float? = null,
    /** Output token cap override; null means "model default". */
    val maxTokens: Int? = null,
    /** Soft per-turn budget in billed tokens; null means unlimited. */
    val maxTurnTokens: Long? = null,
    val editorBlock: ContextBlock? = null,
    /** Snapshot taken when the editor opened, like RecipeDetail's cook plan. */
    val editorVars: PromptVariables = PromptVariables(),
    val writeFailed: Boolean = false,
)

@kotlin.OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class CoachViewModel(
    private val deps: CoachScreenDeps,
    private val savedState: SavedStateHandle,
) : ViewModel() {

    // The editor itself is a full-screen draft dialog. Its `rememberSaveable`
    // fields are positional, so an abandoned template draft must not be consumed
    // by a different block after process death. Persist which block was open (the
    // dialog is keyed by the block at the call site) and rebuild its variable
    // snapshot on restore so the same draft reopens intentionally.
    private val dialogs = MutableStateFlow(
        savedState.get<String>(KEY_EDITOR_BLOCK)
            ?.let { name -> ContextBlock.entries.firstOrNull { it.name == name } }
            ?.let { block -> CoachDialogs(editorBlock = block) }
            ?: CoachDialogs(),
    )
    private val promptAndGroups = combine(
        deps.chatSettings.systemPromptEnabled,
        deps.chatSettings.householdTools,
        deps.chatSettings.importExportTools,
        deps.chatSettings.healthReads,
        deps.uiPrefs.widgetsEnabled,
    ) { promptOn, householdTools, importExportTools, healthReads, widgetsEnabled ->
        CoachPromptSettings(
            promptOn,
            householdTools,
            importExportTools,
            healthReads,
            widgetsEnabled,
        )
    }

    private val generation = combine(
        deps.chatSettings.temperature,
        deps.chatSettings.maxTokens,
        deps.chatSettings.maxTurnTokens,
    ) { temperature, maxTokens, maxTurnTokens ->
        CoachGeneration(temperature, maxTokens, maxTurnTokens)
    }

    private val contextFlags = combine(
        deps.contextSettings.systemDataContextEnabled,
        deps.contextSettings.profileContextEnabled,
        deps.contextSettings.memoryContextEnabled,
        deps.contextSettings.weeklyContextEnabled,
    ) { systemData, profile, memory, weekly ->
        CoachContextFlags(systemData, profile, memory, weekly)
    }

    private val templates = combine(
        deps.contextSettings.systemDataTemplate,
        deps.contextSettings.profileTemplate,
        deps.contextSettings.memoryTemplate,
        deps.contextSettings.weeklyTemplate,
    ) { systemData, profile, memory, weekly ->
        CoachTemplates(systemData, profile, memory, weekly)
    }

    // The editor preview resolves against live store state (profile, weight, goals,
    // memory, weekly summary, widget toggle), not a snapshot taken when it opened.
    private val liveVars: Flow<PromptVariables> = combine(
        combine(
            deps.healthProfileRepo.profile,
            deps.nutritionRepo.weight,
            deps.nutritionRepo.goals,
            deps.nutritionRepo.memory,
            deps.localWeeklySummary.snapshot,
        ) { profile, weight, goals, memory, weekly ->
            LiveVarsCore(profile, weight, goals, memory, weekly)
        },
        deps.uiPrefs.widgetsEnabled,
    ) { core, widgets ->
        PromptVariablesFactory.build(
            profile = core.profile,
            currentWeightKg = core.weight.maxByLoggedAt { it.loggedAtIso }
                ?.let { (it.weightG / 1000.0).toFloat() },
            goals = core.goals,
            memory = core.memory,
            weeklySnapshot = core.weekly,
            widgetsEnabled = widgets,
            diaryZone = runCatching { deps.nutritionRepo.zone() }.getOrNull(),
        )
    }

    // Only subscribe to live store state while a context-block editor is open, so
    // profile/weight/memory updates do not re-emit the whole Coach screen otherwise.
    private val editorVars: Flow<PromptVariables> = dialogs
        .map { it.editorBlock }
        .distinctUntilChanged()
        .flatMapLatest { block ->
            if (block == null) flowOf(PromptVariables()) else liveVars
        }

    private val baseState: StateFlow<CoachUiState> = combine(
        contextFlags,
        templates,
        promptAndGroups,
        generation,
        dialogs,
    ) { flags, t, prompt, gen, d ->
        uiState(flags, t, prompt, gen, d)
    }.combine(
        combine(
            deps.chatSettings.lastWriteFailed,
            deps.contextSettings.lastWriteFailed,
            deps.uiPrefs.lastWriteFailed,
        ) { chat, context, ui -> chat || context || ui }
    ) { state, failed ->
        state.copy(writeFailed = failed)
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        // Every source is a synchronously seeded StateFlow (settings stores do a
        // one-time blocking read), so the first composed frame sees the stored
        // generation values — the screen's text fields seed from them directly.
        currentUiState(),
    )

    val state: StateFlow<CoachUiState> = baseState
        .combine(editorVars) { s, vars -> s.copy(editorVars = vars) }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            currentUiState().copy(editorVars = buildVars()),
        )

    private fun currentUiState(): CoachUiState = uiState(
        flags = contextFlagsNow(),
        t = templatesNow(),
        prompt = CoachPromptSettings(
            systemPromptOn = deps.chatSettings.systemPromptEnabled.value,
            householdTools = deps.chatSettings.householdTools.value,
            importExportTools = deps.chatSettings.importExportTools.value,
            healthReads = deps.chatSettings.healthReads.value,
            widgetsEnabled = deps.uiPrefs.widgetsEnabled.value,
        ),
        gen = generationNow(),
        d = dialogs.value,
    )

    // One snapshot builder per source group: currentUiState() seeds the first
    // frame from these instead of re-enumerating every source a second time —
    // a new setting touches its group combine and its group builder, never a
    // third list here (whose omission only broke the first composed frame).
    private fun contextFlagsNow(): CoachContextFlags = CoachContextFlags(
        systemData = deps.contextSettings.systemDataContextEnabled.value,
        profile = deps.contextSettings.profileContextEnabled.value,
        memory = deps.contextSettings.memoryContextEnabled.value,
        weekly = deps.contextSettings.weeklyContextEnabled.value,
    )

    private fun templatesNow(): CoachTemplates = CoachTemplates(
        systemData = deps.contextSettings.systemDataTemplate.value,
        profile = deps.contextSettings.profileTemplate.value,
        memory = deps.contextSettings.memoryTemplate.value,
        weekly = deps.contextSettings.weeklyTemplate.value,
    )

    private fun generationNow(): CoachGeneration = CoachGeneration(
        temperature = deps.chatSettings.temperature.value,
        maxTokens = deps.chatSettings.maxTokens.value,
        maxTurnTokens = deps.chatSettings.maxTurnTokens.value,
    )

    private fun uiState(
        flags: CoachContextFlags,
        t: CoachTemplates,
        prompt: CoachPromptSettings,
        gen: CoachGeneration,
        d: CoachDialogs,
    ) = CoachUiState(
        systemPromptOn = prompt.systemPromptOn,
        householdTools = prompt.householdTools,
        importExportTools = prompt.importExportTools,
        healthReads = prompt.healthReads,
        widgetsEnabled = prompt.widgetsEnabled,
        systemDataContext = flags.systemData,
        profileContext = flags.profile,
        memoryContext = flags.memory,
        weeklyContext = flags.weekly,
        systemDataTemplate = t.systemData,
        profileTemplate = t.profile,
        memoryTemplate = t.memory,
        weeklyTemplate = t.weekly,
        temperature = gen.temperature,
        maxTokens = gen.maxTokens,
        maxTurnTokens = gen.maxTurnTokens,
        editorBlock = d.editorBlock,
        editorVars = PromptVariables(),
    )

    fun retryPersist() {
        deps.chatSettings.retryPersist()
        deps.contextSettings.retryPersist()
        deps.uiPrefs.retryPersist()
    }

    fun setSystemPrompt(on: Boolean) {
        deps.chatSettings.setSystemPromptEnabled(on)
    }

    fun setHouseholdTools(on: Boolean) {
        deps.chatSettings.setHouseholdTools(on)
    }

    fun setImportExportTools(on: Boolean) {
        deps.chatSettings.setImportExportTools(on)
    }

    fun setHealthReads(on: Boolean) {
        deps.chatSettings.setHealthReads(on)
    }

    fun setWidgetsEnabled(on: Boolean) {
        deps.uiPrefs.setWidgetsEnabled(on)
    }

    fun setTemperature(value: Float?) {
        deps.chatSettings.setTemperature(value)
    }

    fun setMaxTokens(value: Int?) {
        deps.chatSettings.setMaxTokens(value)
    }

    fun setMaxTurnTokens(value: Long?) {
        deps.chatSettings.setMaxTurnTokens(value)
    }

    fun setBlockEnabled(block: ContextBlock, on: Boolean) {
        deps.contextSettings.setBlockEnabled(block, on)
    }

    fun setBlockTemplate(block: ContextBlock, text: String) {
        deps.contextSettings.setBlockTemplate(block, text)
    }

    fun openEditor(block: ContextBlock) {
        savedState[KEY_EDITOR_BLOCK] = block.name
        dialogs.update { it.copy(editorBlock = block) }
    }

    fun dismissEditor() {
        savedState.remove<String>(KEY_EDITOR_BLOCK)
        dialogs.update { it.copy(editorBlock = null) }
    }

    private fun buildVars(): PromptVariables = PromptVariablesFactory.build(
        profile = deps.healthProfileRepo.profile.value,
        currentWeightKg = deps.nutritionRepo.currentWeightKg()?.toFloat(),
        goals = deps.nutritionRepo.goals.value,
        memory = deps.nutritionRepo.memory.value,
        weeklySnapshot = deps.localWeeklySummary.snapshot.value,
        widgetsEnabled = deps.uiPrefs.widgetsEnabled.value,
        diaryZone = deps.nutritionRepo.zone(),
    )

    private data class CoachDialogs(
        val editorBlock: ContextBlock? = null,
    )

    private data class LiveVarsCore(
        val profile: app.frank.health.HealthProfile,
        val weight: List<app.frank.nutrition.WeightEntry>,
        val goals: app.frank.nutrition.NutritionGoals,
        val memory: List<app.frank.nutrition.MemoryEntry>,
        val weekly: String?,
    )

    private data class CoachPromptSettings(
        val systemPromptOn: Boolean,
        val householdTools: Boolean,
        val importExportTools: Boolean,
        val healthReads: Boolean,
        val widgetsEnabled: Boolean,
    )

    private data class CoachGeneration(
        val temperature: Float?,
        val maxTokens: Int?,
        val maxTurnTokens: Long?,
    )

    private data class CoachContextFlags(
        val systemData: Boolean,
        val profile: Boolean,
        val memory: Boolean,
        val weekly: Boolean,
    )

    private data class CoachTemplates(
        val systemData: String,
        val profile: String,
        val memory: String,
        val weekly: String,
    )

    companion object {
        private const val KEY_EDITOR_BLOCK = "coach.editorBlock"
    }
}

private fun ContextSettings.setBlockEnabled(block: ContextBlock, on: Boolean) {
    when (block) {
        ContextBlock.SYSTEM_DATA -> setSystemDataContextEnabled(on)
        ContextBlock.PROFILE -> setProfileContextEnabled(on)
        ContextBlock.MEMORY -> setMemoryContextEnabled(on)
        ContextBlock.WEEKLY -> setWeeklyContextEnabled(on)
    }
}

private fun ContextSettings.setBlockTemplate(block: ContextBlock, text: String) {
    when (block) {
        ContextBlock.SYSTEM_DATA -> setSystemDataTemplate(text)
        ContextBlock.PROFILE -> setProfileTemplate(text)
        ContextBlock.MEMORY -> setMemoryTemplate(text)
        ContextBlock.WEEKLY -> setWeeklyTemplate(text)
    }
}
