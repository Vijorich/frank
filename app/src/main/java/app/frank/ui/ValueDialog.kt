package app.frank.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.frank.R

/**
 * The single host for one-value pickers (ruler dials, dates): the compact M3
 * dialog at every window size. Value entry never becomes a full-screen editor —
 * only the multi-field form editors (meal, recipe) adapt, through
 * [AppAdaptiveEditorDialog]. One host, so a new value dialog cannot drift back
 * into a second presentation.
 *
 * Action contract per DESIGN.md §5.3: the confirming action is
 * a filled [AppButton], dismiss stays a text button.
 */
@Composable
internal fun AppValueDialog(
    onDismissRequest: () -> Unit,
    title: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
    confirmEnabled: Boolean = true,
    confirmTag: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), content = content)
        },
        confirmButton = {
            AppButton(
                onClick = onConfirm,
                enabled = confirmEnabled,
                modifier = if (confirmTag != null) Modifier.testTag(confirmTag) else Modifier,
            ) { Text(confirmLabel) }
        },
        dismissButton = {
            AppTextButton(onClick = onDismissRequest) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}
