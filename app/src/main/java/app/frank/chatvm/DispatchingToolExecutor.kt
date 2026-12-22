package app.frank.chatvm

import app.frank.llm.ToolCall
import app.frank.tools.ConfirmationGateState
import app.frank.tools.LocalToolRegistry
import app.frank.tools.Tool
import app.frank.tools.ToolCallOutcome
import app.frank.tools.ToolConfirmationGate
import app.frank.tools.dispatchToolCall
import kotlinx.serialization.json.Json

/** The one executor body shared by every tool domain. */
abstract class DispatchingToolExecutor(
    private val awaitReady: suspend () -> Unit,
) : ToolExecutorPort {

    abstract val registry: LocalToolRegistry<Tool>

    private val json = Json { ignoreUnknownKeys = true }

    final override suspend fun execute(call: ToolCall): ToolResultData =
        execute(call, ToolConfirmationGate)

    final override suspend fun execute(
        call: ToolCall,
        gate: ConfirmationGateState,
    ): ToolResultData {
        val outcome = dispatchToolCall(
            call = call,
            gate = gate,
            json = json,
            awaitReady = awaitReady,
            toolFor = registry::toolFor,
            executeTool = { tool, args ->
                val r = tool.execute(args)
                ToolCallOutcome(
                    r.text,
                    isError = false,
                    widgetUri = r.widgetUri,
                    structuredContent = r.structuredContent,
                )
            },
        )
        return ToolResultData(
            idFor = call.id,
            name = call.function.name,
            contentText = outcome.text,
            isError = outcome.isError,
            widgetUri = outcome.widgetUri,
            structuredContent = outcome.structuredContent,
        )
    }
}
