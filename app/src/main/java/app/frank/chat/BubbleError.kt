package app.frank.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontFamily
import app.frank.R
import app.frank.ui.AppButton
import app.frank.ui.AppTextButton
import app.frank.ui.Dimens

@Composable
internal fun ErrorCardContent(
    msgId: String,
    errorText: String?,
    onRetry: (() -> Unit)?,
    onCopyError: (() -> Unit)?,
    modifier: Modifier = Modifier,
    errorDetail: String? = null,
    /** One-tap failover ("Continue on <provider>"): an explicit user action on the
     *  turn's error card, never automatic. Null when no other provider is ready. */
    continueOn: LabeledAction? = null,
) {
    Column(
        modifier
            .fillMaxWidth()
            .testTag("msgErrorCard_${msgId}")
    ) {
        if (errorText != null) {
            Text(
                errorText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.testTag("msgErrorText_${msgId}"),
            )
        }
        if (errorDetail != null) {
            ErrorDetails(msgId, errorDetail)
        }
        if (onRetry != null || onCopyError != null || continueOn != null) {
            ErrorActionsRow(
                msgId = msgId,
                onRetry = onRetry,
                onCopyError = onCopyError,
                continueOn = continueOn,
                modifier = Modifier.padding(top = Dimens.space4),
            )
        }
    }
}

/** The raw provider/exception text behind the localized headline, on demand: it is
 *  diagnostics for Copy and bug reports, not reading material for every failure. */
@Composable
private fun ErrorDetails(msgId: String, detail: String) {
    var open by rememberSaveable(msgId) { mutableStateOf(false) }
    AppTextButton(
        onClick = { open = !open },
        modifier = Modifier.testTag("msgErrorDetailsToggle_${msgId}"),
    ) {
        Text(
            stringResource(
                if (open) R.string.error_details_hide else R.string.error_details_show
            )
        )
    }
    if (open) {
        Text(
            detail,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.testTag("msgErrorDetails_${msgId}"),
        )
    }
}

@Composable
internal fun ErrorActionsRow(
    msgId: String,
    onRetry: (() -> Unit)?,
    onCopyError: (() -> Unit)?,
    modifier: Modifier = Modifier,
    continueOn: LabeledAction? = null,
) {
    // Stacked full-width actions: the card already carries the error message, so a
    // wrapped button row read as loose chips beside it. Low-emphasis actions first,
    // the filled recovery action last — the vertical twin of the end-aligned dialog
    // row's "confirm on the right" (§5.3).
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Dimens.space4),
    ) {
        if (onCopyError != null) {
            AppTextButton(
                onClick = onCopyError,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("msgErrorCopy_${msgId}"),
            ) {
                Icon(
                    ImageVector.vectorResource(R.drawable.content_copy),
                    // The label next to it names the action; a description here would
                    // merge into "Copy, Copy" (§7).
                    contentDescription = null,
                    modifier = Modifier.size(Dimens.iconSmall),
                )
                Spacer(Modifier.width(Dimens.space4))
                Text(stringResource(R.string.action_copy))
            }
        }
        if (continueOn != null) {
            AppTextButton(
                onClick = continueOn.action,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("msgErrorContinueOn_${msgId}"),
            ) { Text(continueOn.label) }
        }
        if (onRetry != null) {
            // The sole recovery path for the failed turn, and the twin of the
            // filled Continue row below the transcript: filled, because the tonal
            // container fails the 3:1 container contrast on errorContainer in
            // both schemes, while the filled container passes (§7).
            AppButton(
                onClick = onRetry,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("msgErrorRetry_${msgId}"),
            ) { Text(stringResource(R.string.action_retry)) }
        }
    }
}
