package app.frank.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.frank.capture.PhotoAttachment
import app.frank.capture.awaitingEncode
import app.frank.ui.contentColumn
import app.frank.ui.VerticalDisclosure
import app.frank.ui.uiLocale
import kotlinx.collections.immutable.toImmutableList

@Composable
internal fun ChatInputArea(
    photos: SnapshotStateList<PhotoAttachment>,
    autoConnect: Boolean,
    hintDismissed: Boolean,
    onHintDismiss: () -> Unit,
    onSendMessage: (payload: String, dataUrls: List<String>) -> Unit,
    onSent: () -> Unit,
    onAttachGallery: () -> Unit,
    onAttachCamera: () -> Unit,
    onRemovePhoto: (Int) -> Unit,
    isRunning: Boolean,
    onCancel: () -> Unit,
    quoteToInsert: String?,
    onQuoteInserted: () -> Unit,
    suggestionToInsert: String? = null,
    onSuggestionInserted: () -> Unit = {},
    onVoiceError: (app.frank.capture.VoiceInputError) -> Unit = {},
) {
    val context = LocalContext.current
    val voiceLanguageTag = uiLocale().toLanguageTag()
    val voiceAvailable = remember(context, voiceLanguageTag) {
        app.frank.capture.VoiceRecognition(context, voiceLanguageTag).isAvailable
    }
    Column(
        Modifier
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(
                    WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal
                )
            )
            .fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            Modifier
                .contentColumn(list = true)
                .fillMaxWidth(),
        ) {
            // The auto-connect hint is a disclosure (DESIGN.md §3.5): it unfolds
            // while providers validate and shrinks away on success or dismiss, so
            // the composer does not jump.
            VerticalDisclosure(visible = autoConnect && !hintDismissed) {
                AutoConnectHint(onDismiss = onHintDismiss)
            }
            ChatComposer(
                photos = photos.toImmutableList(),
                // No autofocus on an empty chat: the suggestion buttons are the
                // onboarding, and the keyboard would cover them on a compact phone.
                onSend = { text ->
                    // Attachments still encoding have no dataUrl yet: sending now would
                    // silently drop them (mapNotNull skips, clear wipes the row).
                    if (photos.awaitingEncode) {
                        return@ChatComposer false
                    }
                    val dataUrls = photos.mapNotNull { it.dataUrl }
                    val payload = outgoingText(text, photos.mapNotNull { it.barcode })
                    onSendMessage(payload, dataUrls)
                    photos.clear()
                    onSent()
                    true
                },
                onAttachGallery = onAttachGallery,
                onAttachCamera = onAttachCamera,
                onRemovePhoto = onRemovePhoto,
                isRunning = isRunning,
                onCancel = onCancel,
                quoteToInsert = quoteToInsert,
                onQuoteInserted = onQuoteInserted,
                suggestionToInsert = suggestionToInsert,
                onSuggestionInserted = onSuggestionInserted,
                voiceInputEnabled = voiceAvailable,
                onVoiceError = onVoiceError,
            )
        }
    }
}
