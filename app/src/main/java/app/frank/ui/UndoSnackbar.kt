package app.frank.ui

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult

/** Undo for a reversible write: timed so ordinary feedback does not pin the queue. */
internal suspend fun showUndoSnackbarPrompt(
    host: SnackbarHostState,
    message: String,
    actionLabel: String,
    onUndo: () -> Unit,
) {
    val result = host.showSnackbar(
        message = message,
        actionLabel = actionLabel,
        duration = SnackbarDuration.Long,
    )
    if (result == SnackbarResult.ActionPerformed) onUndo()
}

/**
 * Undo for a destructive deletion: stays until the user chooses Undo or dismisses
 * it, so a delete never becomes permanent just because ten seconds passed.
 */
internal suspend fun showDestructiveUndoSnackbarPrompt(
    host: SnackbarHostState,
    message: String,
    actionLabel: String,
    onUndo: () -> Unit,
) {
    val result = host.showSnackbar(
        message = message,
        actionLabel = actionLabel,
        withDismissAction = true,
        duration = SnackbarDuration.Indefinite,
    )
    if (result == SnackbarResult.ActionPerformed) onUndo()
}
