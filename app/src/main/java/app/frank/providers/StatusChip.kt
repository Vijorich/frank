package app.frank.providers

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.animation.AnimatedContent
import androidx.compose.material3.ColorScheme
import app.frank.ui.AppLoadingIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import app.frank.R
import app.frank.connections.ConnectionStatus
import app.frank.connections.chipLabel
import app.frank.ui.Dimens
import app.frank.ui.StatusDot
import app.frank.ui.effectsContentTransform

/** Accent for the status dot / progress indicator. [ConnectionStatus.Disconnected]
 *  uses [ColorScheme.outline]: surfaceVariant on a surfaceContainerLow row is
 *  near-invisible, and a status signal must not rely on the adjacent label alone.
 *  Connected uses [ColorScheme.primary]: tertiary is the app's warning/drift tone
 *  (DESIGN.md §3.1), so a healthy connection must not borrow it. */
fun statusContainerColor(status: ConnectionStatus, scheme: ColorScheme): Color = when (status) {
    is ConnectionStatus.Connected -> scheme.primary
    is ConnectionStatus.Validating -> scheme.secondary
    is ConnectionStatus.HttpError, is ConnectionStatus.NetworkError -> scheme.error
    is ConnectionStatus.Disconnected -> scheme.outline
}

@Composable
fun StatusChip(status: ConnectionStatus, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val chipTransform = effectsContentTransform()
    AnimatedContent(
        targetState = status,
        modifier = modifier,
        transitionSpec = { chipTransform },
        label = "statusChip",
    ) { chipStatus ->
        when (chipStatus) {
            is ConnectionStatus.Connected ->
                StatusLabel(
                    dotColor = statusContainerColor(chipStatus, scheme),
                    label = stringResource(R.string.status_connected),
                )

            is ConnectionStatus.Disconnected ->
                StatusLabel(
                    dotColor = statusContainerColor(chipStatus, scheme),
                    label = stringResource(R.string.status_disconnected),
                )

            is ConnectionStatus.Validating ->
                // Validation is a 200ms-5s network wait: the loading indicator's band,
                // like every sibling wait in this package. The label still names the
                // state; the morphing indicator says the wait is live.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppLoadingIndicator(
                        modifier = Modifier.size(Dimens.iconMedium),
                        color = statusContainerColor(chipStatus, scheme),
                    )
                    Spacer(Modifier.width(Dimens.space4))
                    Text(
                        text = stringResource(R.string.status_validating),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

            is ConnectionStatus.HttpError, is ConnectionStatus.NetworkError ->
                Text(
                    text = chipStatus.chipLabel(LocalContext.current),
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier
                        .clip(MaterialTheme.shapes.small)
                        .background(MaterialTheme.colorScheme.errorContainer)
                        .padding(horizontal = Dimens.space8, vertical = Dimens.space4),
                )
        }
    }
}

@Composable
private fun StatusLabel(dotColor: Color, label: String, modifier: Modifier = Modifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        StatusDot(color = dotColor, contentDescription = null)
        Spacer(Modifier.width(Dimens.space4))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * The row-level status signal for a provider list row. Connected and disconnected
 * rows carry no glyph: connected stays in the row's normal emphasis and
 * disconnected mutes the row's text, so the list shows no repeated status words.
 * A live wait shows the morphing indicator and a failed check shows an error glyph
 * (shape, not color alone). The row's `stateDescription` carries the spoken label.
 */
@Composable
fun ConnectionStatusIndicator(status: ConnectionStatus, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    when (status) {
        is ConnectionStatus.Validating ->
            AppLoadingIndicator(
                modifier = modifier.size(Dimens.iconRow),
                color = statusContainerColor(status, scheme),
            )

        is ConnectionStatus.HttpError, is ConnectionStatus.NetworkError ->
            Icon(
                imageVector = ImageVector.vectorResource(R.drawable.error),
                contentDescription = null,
                tint = scheme.error,
                modifier = modifier.size(Dimens.iconRow),
            )

        is ConnectionStatus.Connected, is ConnectionStatus.Disconnected -> Unit
    }
}
