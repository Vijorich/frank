package app.frank.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import app.frank.ui.AppLoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import app.frank.R
import app.frank.ui.AppFilledIconButton
import app.frank.ui.AppIconButton
import app.frank.ui.Dimens
internal fun outgoingText(text: String, barcodes: List<String>): String {
    if (barcodes.isEmpty()) return text
    val notes = barcodes.joinToString("\n") { "[barcode: $it]" }
    return if (text.isBlank()) notes else "$text\n\n$notes"
}

/**
 * The composer's one trailing action (DESIGN.md §3.5 "Icon action slots"):
 * the slot holds exactly one of these at a time and the swap crossfades glyph
 * to glyph. The mic keeps its own listening state so the mic glyph and its
 * stop glyph are two states of the same slot, not two slots.
 */
internal enum class ComposerTrailingAction {
    MIC,
    MIC_LISTENING,
    SEND,
    ENCODING,
    STOP,
}

@Composable
internal fun ComposerSendButton(
    enabled: Boolean,
    onSend: () -> Unit,
) {
    // The only filled control in the composer: sending is this screen's
    // primary action and must outrank attach and mic, not match them.
    AppFilledIconButton(
        onClick = onSend,
        enabled = enabled,
        modifier = Modifier
            .testTag("sendButton"),
    ) {
        Icon(
            ImageVector.vectorResource(R.drawable.arrow_upward),
            contentDescription = stringResource(R.string.cd_send)
        )
    }
}

@Composable
internal fun ComposerEncodingButton() {
    // Photos encode off-main with limited concurrency: sending before the
    // dataUrl exists would drop the attachment (onSend refuses). Show why.
    val encodingLabel = stringResource(R.string.chat_photos_encoding)
    AppIconButton(
        onClick = {},
        enabled = false,
        modifier = Modifier
            .testTag("sendButtonEncoding")
            .semantics {
                contentDescription = encodingLabel
                // The slot changes in place while the user may be typing; announce
                // that send is temporarily unavailable instead of leaving the
                // disabled glyph to be discovered by touch.
                liveRegion = LiveRegionMode.Polite
            },
    ) {
        AppLoadingIndicator(Modifier.size(Dimens.iconLarge))
    }
}

@Composable
internal fun ComposerStopButton(onCancel: () -> Unit) {
    val stopLabel = stringResource(R.string.cd_stop)
    // Filled square on a tonal plate: a firm stop reads as a shape change
    // from send, without borrowing the error colour. The Surface owns the
    // click so its ripple paints above the plate instead of behind it.
    Surface(
        onClick = onCancel,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = Modifier
            .testTag("stopButton")
            .semantics {
                contentDescription = stopLabel
                role = Role.Button
            },
    ) {
        Box(
            Modifier.size(Dimens.touchTarget),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                ImageVector.vectorResource(R.drawable.stop),
                contentDescription = null,
                modifier = Modifier.size(Dimens.iconMedium),
            )
        }
    }
}
