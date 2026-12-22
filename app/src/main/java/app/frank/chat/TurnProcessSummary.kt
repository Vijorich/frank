package app.frank.chat

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.style.TextOverflow
import app.frank.R
import app.frank.ui.Dimens

/** The turn's wall-clock duration as the summary line writes it: whole seconds
 *  rounded (59.9 s reads "60 s"), never below 1 s so a sub-second run still says
 *  something, and past an hour only whole hours and minutes are shown — the
 *  minutes already carry the granularity a longer run deserves. */
@Composable
internal fun formatRunDuration(durationMs: Long): String {
    val totalSeconds = ((durationMs + 500) / 1000).coerceAtLeast(1).toInt()
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return when {
        minutes < 1 -> stringResource(R.string.chat_duration_seconds, seconds)
        minutes < 60 -> stringResource(R.string.chat_duration_minutes, minutes, seconds)
        else -> stringResource(R.string.chat_duration_hours, minutes / 60, minutes % 60)
    }
}

/** The one-line process summary shown after a turn completes. [expanded] flips
 *  the chevron; the process rows themselves are rendered by the transcript. */
@Composable
internal fun TurnProcessSummary(
    durationMs: Long,
    expanded: Boolean,
    hasError: Boolean,
    interrupted: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val duration = formatRunDuration(durationMs)
    val label = when {
        interrupted -> stringResource(R.string.chat_process_stopped, duration)
        hasError -> stringResource(R.string.chat_process_error, duration)
        else -> stringResource(R.string.chat_process_done, duration)
    }
    val tint =
        if (hasError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    val icon = when {
        interrupted -> R.drawable.stop
        hasError -> R.drawable.error
        else -> R.drawable.check_circle
    }
    ProcessRow(
        onClick = onToggle,
        onClickLabel = stringResource(
            if (expanded) R.string.cd_hide_process else R.string.cd_show_process
        ),
        stateDescription = stringResource(
            if (expanded) R.string.cd_expanded else R.string.cd_collapsed
        ),
        modifier = modifier,
    ) {
        Icon(
            ImageVector.vectorResource(icon),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(Dimens.iconRow),
        )
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.weight(1f))
        Icon(
            ImageVector.vectorResource(
                if (expanded) R.drawable.keyboard_arrow_up else R.drawable.keyboard_arrow_down
            ),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(Dimens.iconRow),
        )
    }
}
