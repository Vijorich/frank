package app.frank.chatvm

import app.frank.R
import app.frank.StringsResolver
import app.frank.chat.StoredMessage
import app.frank.llm.ToolCall
import app.frank.tools.ConfirmationGateState
import kotlinx.coroutines.CancellationException

/**
 * One tool round's execution: run every call the model asked for in order (off Main,
 * against the turn's confirmation gate), append each result to the transcript, and
 * report the tool-use status while it runs. Sequential execution is deliberate: the
 * local DB writes share ordering and the confirmation gate is turn-wide; OpenAI-style
 * requests therefore send `parallel_tool_calls: false`.
 *
 * [appendMessage] is the session's persist-and-mirror append
 * ([TurnPersist.appendMessage]): the result row reaches the store and the in-memory
 * transcript in one step.
 */
internal class ToolCallRound(
    private val tools: ToolExecutorPort,
    private val strings: StringsResolver,
    private val toolServerName: (String) -> String?,
    private val confirmationGate: ConfirmationGateState,
    private val ioHop: IoHop,
    private val setStatus: (RunStatus) -> Unit,
    private val appendMessage: suspend (StoredMessage) -> Unit,
) {

    suspend fun execute(calls: List<ToolCall>) {
        for (call in calls) {
            setStatus(
                RunStatus.ToolUse(
                    toolServerName(call.function.name)
                        ?: strings.resolve(R.string.tool_server_default), call.function.name
                )
            )
            val res = try {
                // Tools do blocking IO (files, DB); keep them off Main.
                ioHop.invokeSuspend { tools.execute(call, confirmationGate) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ToolResultData(
                    idFor = call.id,
                    name = call.function.name,
                    // Model-facing: English in code, never a localized string.
                    contentText = ToolResultText.failed(e.message ?: "unknown error"),
                    isError = true,
                )
            }
            setStatus(RunStatus.Thinking("processing"))
            appendMessage(MessageMapper.toolResultToMessage(res))
        }
    }
}
