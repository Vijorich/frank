package app.frank.chatvm

import app.frank.chat.StoredMessage
import app.frank.context.ContextUsage
import app.frank.context.ContextUsageMessage
import app.frank.context.PromptVariables
import app.frank.context.budgetFor
import app.frank.context.computeContextUsage
import app.frank.context.counterFor
import app.frank.context.enabledBlocksOf
import app.frank.context.templatesOf
import app.frank.llm.ToolDef
import app.frank.personas.IMMUTABLE_SAFETY_POLICY
import app.frank.personas.composeCoachPrompt

/**
 * The one assembly of what a chat turn puts on the wire: the context variables, the
 * composed system prompt, the request's tool definitions and the token account the
 * context sheet shows.
 *
 * The turn ([StreamLoop] and [ToolRound]) and the sheet read this, so a context block, a
 * tool-group toggle or a persona rule cannot be applied on one side only - the sheet used
 * to rebuild the variables on its own argument list and re-derive the tool list.
 */
object TurnRequest {

    /**
     * The variables every context block and the token account resolve against.
     *
     * One argument list, and the diary zone is read tolerantly here: a sheet opening
     * before the store is ready must degrade to "no zone", not throw, and no caller can
     * forget the guard.
     */
    fun variables(runtime: ChatRuntime): PromptVariables = PromptVariablesFactory.build(
        profile = runtime.healthProfileRepo.profile.value,
        currentWeightKg = runtime.nutritionRepo.currentWeightKg()?.toFloat(),
        goals = runtime.nutritionRepo.goals.value,
        memory = runtime.nutritionRepo.memory.value,
        weeklySnapshot = runtime.localWeeklySummary.snapshot.value,
        widgetsEnabled = runtime.uiPrefs.widgetsEnabled.value,
        diaryZone = runCatching { runtime.nutritionRepo.zone() }.getOrNull(),
    )

    /**
     * The persona prompt for a chat: its own persona when it has one, otherwise the
     * global selection - the same resolution [ChatRouter.resolveSystemPrompt] makes for
     * the turn. Degrades to "no persona prompt" rather than failing composition.
     */
    fun personaPrompt(runtime: ChatRuntime, chatPersonaId: String?): String = runCatching {
        (chatPersonaId?.let { runtime.personaRepo.find(it) } ?: runtime.personaRepo.current())
            .systemPrompt
    }.getOrDefault("")

    /**
     * The composed system prompt: the immutable safety/logging policy plus, when
     * personalization is enabled, the persona and the enabled context blocks.
     * Turning the system prompt toggle off leaves only the immutable policy — the
     * model must never lose safety instructions.
     */
    fun systemPrompt(
        runtime: ChatRuntime,
        base: String,
        includePersonalization: Boolean = true,
    ): String {
        if (!includePersonalization) return IMMUTABLE_SAFETY_POLICY
        return ChatRouter.buildSystem(
            composeCoachPrompt(base),
            SystemPromptComposer.compose(
                templates = templatesOf(runtime.contextSettings),
                vars = variables(runtime),
                enabled = enabledBlocksOf(runtime.contextSettings),
            ),
        )
    }

    /** The request's tool definitions: the turn sends exactly this list. */
    fun toolDefs(
        runtime: ChatRuntime,
        /** Live overrides for the context sheet, which collects the toggles as state so a
         *  flipped group recomposes its rows; the turn takes the defaults. */
        householdEnabled: Boolean = runtime.chatSettings.householdTools.value,
        importExport: Boolean = runtime.chatSettings.importExportTools.value,
        healthReads: Boolean = runtime.chatSettings.healthReads.value,
        memoryEnabled: Boolean = runtime.contextSettings.memoryContextEnabled.value,
    ): List<ToolDef> = ToolGroups.defsFor(
        nutrition = runtime.nutritionTools.registry.defs(),
        householdDefs = { runtime.householdTools.registry.defs() },
        importExport = importExport,
        healthReads = healthReads,
        householdEnabled = householdEnabled,
        memoryEnabled = memoryEnabled,
    )

    /**
     * The token account for [messages], from the same prompt and tool list the turn
     * sends. The one account: the warning banner and the context sheet both read it, so
     * their totals cannot disagree (the sheet used to map images without their bytes and
     * the banner with them, so one photo could count 725 in the banner and 2 805 in the
     * sheet).
     *
     * A registry that fails to enumerate is skipped: the sheet must not fail composition
     * over a count.
     */
    fun usage(
        runtime: ChatRuntime,
        chatPersonaId: String?,
        messages: List<StoredMessage>,
        /** Live overrides for the sheet, which collects the toggles as state so a flipped
         *  group recomposes its rows; the banner takes the defaults. */
        householdEnabled: Boolean = runtime.chatSettings.householdTools.value,
        importExport: Boolean = runtime.chatSettings.importExportTools.value,
        healthReads: Boolean = runtime.chatSettings.healthReads.value,
        memoryEnabled: Boolean = runtime.contextSettings.memoryContextEnabled.value,
        systemPromptEnabled: Boolean = runtime.chatSettings.systemPromptEnabled.value,
    ): ContextUsage {
        val model = runtime.modelSelection.current.value
        val connections = runtime.registry.connections.value
        val toolDefs = ToolGroups.defsFor(
            nutrition = runCatching { runtime.nutritionTools.registry.defs() }
                .getOrNull().orEmpty(),
            householdDefs = {
                runCatching { runtime.householdTools.registry.defs() }.getOrNull().orEmpty()
            },
            importExport = importExport,
            healthReads = healthReads,
            householdEnabled = householdEnabled,
            memoryEnabled = memoryEnabled,
        )
        val personaTokensPrompt = if (systemPromptEnabled) {
            composeCoachPrompt(personaPrompt(runtime, chatPersonaId))
        } else {
            IMMUTABLE_SAFETY_POLICY
        }
        val usedBudget = budgetFor(model, connections)?.let { raw ->
            val kind = (model as? app.frank.models.ModelRef.Cloud)?.let { ref ->
                connections.firstOrNull { it.first.id == ref.connId }?.first?.kind
            }
            if (kind != null) {
                MessageMapper.cloudBudgetTokens(kind, raw, runtime.chatSettings.maxTokens.value)
            } else {
                val headroom = maxOf(
                    app.frank.llm.DEFAULT_OUTPUT_TOKENS,
                    runtime.chatSettings.maxTokens.value ?: 0,
                )
                (raw - headroom).coerceAtLeast(0)
            }
        }
        return computeContextUsage(
            counter = counterFor(model, connections),
            personaPrompt = personaTokensPrompt,
            templates = templatesOf(runtime.contextSettings),
            vars = variables(runtime),
            messages = messages.map { message ->
                ContextUsageMessage(
                    role = message.role,
                    text = message.text,
                    imageCount = message.images.size,
                    images = message.images,
                )
            },
            toolDefs = toolDefs,
            budget = usedBudget,
            enabledBlocks = if (systemPromptEnabled) {
                enabledBlocksOf(runtime.contextSettings)
            } else {
                emptySet()
            },
        )
    }
}
