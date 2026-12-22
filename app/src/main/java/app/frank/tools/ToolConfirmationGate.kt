package app.frank.tools

/** A destructive call waiting for user confirmation: the tool name plus a canonical
 *  identity of its arguments (the model-controlled `confirm` flag excluded). */
data class PendingDestructive(
    val name: String,
    val argsKey: String,
)

/** A destructive call arrived without `confirm: true`, or a `confirm: true` arrived
 *  without a matching request from the previous user turn. The message is the
 *  model-facing refusal; the tool executors catch the type and return it as a
 *  `refused` result. */
class DestructiveRefusal(message: String) : IllegalArgumentException(message)

/**
 * Turn-scoped evidence state for destructive tools.
 *
 * A model-supplied `confirm: true` is never enough on its own: a prompt-injected or
 * hallucinating model could simply include it with its first call. Instead the app
 * enforces a two-turn handshake:
 *
 * 1. Any destructive call in a user turn — confirmed or not — is refused and recorded
 *    as pending for that turn. That refusal tells the model to ask the user.
 * 2. Only at the start of the NEXT user turn does the pending set become confirmable
 *    ([onUserTurnStart]); the user's new message is the human evidence that drives
 *    the turn. A `confirm: true` then executes only when its tool name and arguments
 *    (minus `confirm`) match one pending request, one-shot.
 *
 * A refusal also poisons the rest of its own turn: after any refusal, `confirm: true`
 * is rejected for the rest of that turn regardless of older pending entries, so a
 * model cannot answer a refusal by re-issuing a call a round later in the same turn.
 * The refusal is turn-wide, not scoped per tool name, so after refusing one
 * destructive call the model cannot confirm a different one in the same turn.
 *
 * Every production turn owns an instance ([app.frank.chatvm.TurnRunner] creates one
 * per chat). [ToolConfirmationGate] remains only as the process-wide default for
 * callers that do not drive a turn (NoOp executors, tests). Enforcement itself lives
 * in the tool executors, where every call is dispatched and the turn's instance is
 * in hand.
 */
open class ConfirmationGateState {
    private var refusedThisTurn: Set<PendingDestructive> = emptySet()
    private var pendingThisTurn: Set<PendingDestructive> = emptySet()

    /** Opens a new user turn: the previous turn's refused requests become the only
     *  calls this turn may confirm. A turn that refused nothing expires old pending. */
    @Synchronized
    fun onUserTurnStart() {
        pendingThisTurn = refusedThisTurn
        refusedThisTurn = emptySet()
    }

    @Synchronized
    fun isRefused(): Boolean = refusedThisTurn.isNotEmpty()

    /** Records a refused destructive request; it becomes confirmable on the next turn. */
    @Synchronized
    fun markRefused(call: PendingDestructive) {
        refusedThisTurn = refusedThisTurn + call
    }

    /** Consumes a matching pending request from the previous turn, one-shot. */
    @Synchronized
    fun consumeConfirmation(call: PendingDestructive): Boolean {
        if (refusedThisTurn.isNotEmpty()) return false
        if (call !in pendingThisTurn) return false
        pendingThisTurn = pendingThisTurn - call
        return true
    }
}

/** Process-wide fallback gate: what a caller that does not drive a turn uses (the
 *  one-argument [ToolExecutorPort.execute], NoOp executors, tests). */
object ToolConfirmationGate : ConfirmationGateState()
