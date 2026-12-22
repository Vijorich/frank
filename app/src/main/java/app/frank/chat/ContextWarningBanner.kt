package app.frank.chat

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.frank.R
import app.frank.context.ContextUsage
import app.frank.context.shouldWarnContext
import app.frank.ui.AppTextButton
import app.frank.ui.CalloutInline

@Composable
internal fun ContextWarningBanner(
    usage: ContextUsage,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!shouldWarnContext(usage)) return
    val percent = usage.percent ?: return
    // The canonical inline-notice plate in the app's warning family (tertiary, never
    // `error`: a heads-up, not a failure) with the same 24dp-radius/20dp-inset geometry
    // as every other callout — no second banner anatomy in the composer bar.
    CalloutInline(
        message = stringResource(R.string.context_warning_banner, percent),
        container = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        modifier = modifier.testTag("context-warning-banner"),
        content = {
            AppTextButton(
                onClick = onAction,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("context-warning-action"),
            ) {
                Text(
                    stringResource(R.string.context_warning_action),
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }
        },
    )
}
