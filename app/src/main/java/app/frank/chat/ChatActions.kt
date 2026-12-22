package app.frank.chat

import androidx.compose.runtime.Immutable
import app.frank.chatvm.UserTurnRemoval

/**
 * Everything a chat renderer can raise, in one value: adding an action changes one
 * interface instead of widening a positional signature, and a test fakes one object
 * rather than supplying twenty lambdas.
 *
 * A plain [Immutable] class, not a data class: equals/hashCode over lambdas are
 * meaningless, and function-type properties would make every composable taking it
 * non-skippable (same contract as `WidgetNav`). The callbacks keep the names and
 * signatures they carry on [ChatContent]'s callers, so a reader can follow one
 * action from the VM call to the tap that fires it.
 */
@Immutable
internal class ChatActions(
    val onBack: () -> Unit,
    /** A turn was sent; the shell uses it to name the chat after its first message. */
    val onSent: () -> Unit,
    val onOpenModels: () -> Unit,
    val onOpenPersonas: () -> Unit,
    val onOpenProfile: () -> Unit,
    val onOpenGoals: () -> Unit,
    val onOpenMemory: () -> Unit,
    val onSend: (String, List<String>) -> Unit,
    val onCancel: () -> Unit,
    /** Save an edited user turn; the flag asks for a fresh reply afterwards. */
    val onEditSave: (String, String, Boolean) -> Unit,
    /** Deletes the user turn plus its replies; the returned payload restores them. */
    val deleteUserMessage: suspend (String) -> UserTurnRemoval?,
    val restoreUserMessage: (UserTurnRemoval) -> Unit,
    /** False while a reply is still streaming: the caller then shows a wait hint. */
    val onRetryLast: () -> Boolean,
    val onRetryFailed: (String) -> Boolean,
    val onContinue: () -> Unit,
    val onRename: (String) -> Unit,
    val onSetPersona: (String?) -> Unit,
    val onOpenProviders: () -> Unit,
    /** One-tap failover from the turn-error row: explicit tap only, never automatic. */
    val onContinueOnProvider: (String, String) -> Unit = { _, _ -> },
)
