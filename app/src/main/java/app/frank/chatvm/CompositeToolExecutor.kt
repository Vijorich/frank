package app.frank.chatvm

import app.frank.household.HouseholdToolExecutor
import app.frank.llm.ToolCall
import app.frank.nutrition.NutritionToolRegistry
import app.frank.tools.ConfirmationGateState
import app.frank.tools.ToolConfirmationGate

class CompositeToolExecutor(
    private val nutrition: ToolExecutorPort,
    private val nutritionRegistry: NutritionToolRegistry,
    /** Resolved per call: the kitchen toggle can flip while a chat session (and its
     *  [ToolRound]) outlives the change. A null result hides the household names
     *  entirely, so a hallucinated household call lands on the unknown-tool error. */
    private val householdProvider: () -> HouseholdToolExecutor? = { null },
    /** Names hidden by a user-toggled nutrition subgroup, also resolved per call for
     *  the same reason. Halting here (not inside the nutrition registry) keeps a
     *  hallucinated call for a hidden group on the unknown-tool error instead of
     *  executing it behind a screen the user turned off. */
    private val hiddenToolName: (String) -> Boolean = { false },
) : ToolExecutorPort {
    override suspend fun execute(call: ToolCall): ToolResultData =
        execute(call, ToolConfirmationGate)

    override suspend fun execute(call: ToolCall, gate: ConfirmationGateState): ToolResultData {
        val name = call.function.name
        val household = householdProvider()
        return when {
            nutritionRegistry.handles(name) && !hiddenToolName(name) ->
                nutrition.execute(call, gate)

            household?.registry?.handles(name) == true -> household.execute(call, gate)
            else -> ToolResultData(
                idFor = call.id,
                name = name,
                contentText = ToolResultText.unknownTool(name),
                isError = true,
            )
        }
    }
}
