package app.frank.chatvm

import app.frank.llm.ToolCall
import app.frank.tools.ConfirmationGateState
import app.frank.tools.ToolSchemas
import kotlinx.serialization.json.JsonObject

interface ToolExecutorPort {
    suspend fun execute(call: ToolCall): ToolResultData

    /** Turn-scoped variant: [gate] carries the calling turn's destructive-confirm state
     *  so concurrent chats cannot clear or poison each other's refusal. The default
     *  ignores it — correct for executors that run no confirm-gated tools (NoOp, test
     *  doubles); the real executors override this. */
    suspend fun execute(call: ToolCall, gate: ConfirmationGateState): ToolResultData = execute(call)

    class NoOp : ToolExecutorPort {
        override suspend fun execute(call: ToolCall) = ToolResultData(
            idFor = call.id,
            name = call.function.name,
            contentText = ToolResultText.TOOLS_NOT_CONNECTED,
            isError = true,
        )
    }
}

/** Model-facing English result text. Never localized: the reader is the model, not the
 *  user, and every failure carries
 *  [ToolSchemas.ERROR_PREFIX] so failure is recognizable structurally rather than from
 *  prose tone. */
internal object ToolResultText {
    fun unknownTool(name: String): String =
        ToolSchemas.ERROR_PREFIX + "Unknown tool: $name — not part of this app's tool set."

    val TOOLS_NOT_CONNECTED: String =
        ToolSchemas.ERROR_PREFIX + "Tools are not connected in this chat, so no tool call can run."

    fun failed(detail: String): String = ToolSchemas.ERROR_PREFIX + "Tool failed: $detail"
}

data class ToolResultData(
    val idFor: String,
    val name: String,
    val contentText: String,
    val isError: Boolean,
    val widgetUri: String? = null,
    val structuredContent: JsonObject? = null,
)
