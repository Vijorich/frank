package app.frank.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import app.frank.R
import app.frank.ui.Dimens
import app.frank.ui.LabelValueRow
import app.frank.ui.animateDeterminateProgress

@Composable
internal fun ContextUsageHeader(budget: Int?, percent: Int?, total: Int) {
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Dimens.space8),
    ) {
        Text(
            if (budget != null) {
                pluralStringResource(R.plurals.context_info_budget, budget, budget)
            } else {
                stringResource(R.string.context_info_budget_unknown)
            },
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier
                .padding(horizontal = Dimens.space24)
                .testTag("contextInfoBudget"),
        )
        if (percent != null) {
            val progressDescription = stringResource(R.string.context_info_progress_cd, percent)
            val animatedProgress = animateDeterminateProgress(percent / 100f, wavy = true)
            LinearWavyProgressIndicator(
                progress = { animatedProgress.value },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Dimens.space24)
                    .testTag("contextInfoProgress")
                    .semantics { contentDescription = progressDescription },
                // Near-limit usage is a heads-up (the banner says what happens at
                // 100%), not an error — accent in tertiary, red stays for failures.
                color = if (percent > 90) MaterialTheme.colorScheme.tertiary
                else MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            )
        }
        Text(
            if (percent != null) {
                pluralStringResource(R.plurals.context_info_usage, total, total, percent)
            } else {
                pluralStringResource(R.plurals.context_info_usage_total, total, total)
            },
            style = MaterialTheme.typography.labelSmall,
            color = if (percent != null && percent > 90) MaterialTheme.colorScheme.tertiary
            else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(horizontal = Dimens.space24)
                .testTag("contextInfoUsage"),
        )
    }
}

@Composable
internal fun InfoRow(
    label: String,
    tokens: Int,
    detail: String? = null,
    disabled: Boolean = false,
    approximate: Boolean = false,
    tag: String? = null,
) {
    val tokensText = if (approximate) {
        pluralStringResource(R.plurals.context_info_approx_tokens, tokens, tokens)
    } else {
        pluralStringResource(R.plurals.suffix_tokens, tokens, tokens)
    }
    LabelValueRow(
        label = if (disabled) stringResource(R.string.chat_context_row_disabled, label) else label,
        value = if (detail != null) stringResource(
            R.string.chat_tokens_with_detail,
            tokensText,
            detail
        ) else tokensText,
        labelColor = if (disabled) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        valueColor = MaterialTheme.colorScheme.onSurfaceVariant,
        valueTag = tag?.let { "${it}Tokens" },
        modifier = if (tag != null) Modifier.testTag(tag) else Modifier,
    )
}

@Composable
internal fun SettingsRow(
    label: String,
    enabled: Boolean,
    tag: String? = null,
    horizontalPadding: Dp = Dimens.space24,
) {
    LabelValueRow(
        label = label,
        value = stringResource(if (enabled) R.string.context_info_on else R.string.context_info_off),
        labelColor = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        valueColor = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = if (tag != null) Modifier.testTag(tag) else Modifier,
        horizontalPadding = horizontalPadding,
    )
}
