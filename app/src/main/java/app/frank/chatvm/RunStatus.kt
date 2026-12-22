package app.frank.chatvm

sealed interface RunStatus {
    data object Idle : RunStatus
    data class Thinking(val phase: String) : RunStatus

    /** The model is streaming a tool call's arguments; the call is not final yet.
     *  [toolName] is the wire name when the provider announced it, null otherwise. */
    data class ToolPending(val toolName: String?) : RunStatus
    data class ToolUse(val serverName: String, val toolName: String) : RunStatus
    data class Error(val message: String) : RunStatus

    val running: Boolean
        get() = when (this) {
            is Idle -> false
            is Thinking -> true
            is ToolPending -> true
            is ToolUse -> true
            is Error -> false
        }
}
