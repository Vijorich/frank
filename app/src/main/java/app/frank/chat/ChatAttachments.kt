package app.frank.chat

import android.net.Uri
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import app.frank.R
import app.frank.capture.BarcodeScanner
import app.frank.capture.ImageEncoder
import app.frank.capture.PhotoAttachment
import app.frank.ui.ScreenSnackbar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Saved-state codec for the composer's attachments: only URIs are persisted — the
 *  encoded data URLs would bloat the saved-state bundle — and a restored attachment
 *  comes back as a pending URI that the re-encode effect re-encodes. */
internal val PendingPhotosSaver = listSaver<SnapshotStateList<PhotoAttachment>, String>(
    save = { photos -> photos.map(PhotoAttachment::uri) },
    restore = { uris ->
        mutableStateListOf<PhotoAttachment>().apply {
            uris.forEach { add(PhotoAttachment(uri = it, pending = true)) }
        }
    },
)

/** The chat's pending photo attachments: the saveable rows, the 2-permit encode
 *  pipeline, and the gallery/camera launchers. Extracted from the ChatScreen shell
 *  so the shell wires screens, not encoders. */
internal class ChatAttachments(
    val photos: SnapshotStateList<PhotoAttachment>,
    val pickGallery: ManagedActivityResultLauncher<PickVisualMediaRequest, List<Uri>>,
    val takePicture: ManagedActivityResultLauncher<Uri, Boolean>,
    /** The capture target and its temp file, saveable (activity recreation while
     *  the camera app is open): the result callback must still find both. */
    val cameraTargetUri: MutableState<String?>,
    val cameraTempPath: MutableState<String?>,
    /** Re-ingests an existing URI (the diary's "estimate by photo" hand-off). */
    val ingestUri: (Uri, (() -> Unit)?) -> Unit,
)

internal const val MAX_PHOTOS = 10

@Composable
internal fun rememberChatAttachments(
    attachmentScope: CoroutineScope,
    snackbar: ScreenSnackbar,
): ChatAttachments {
    val ctx = LocalContext.current
    val photos = rememberSaveable(saver = PendingPhotosSaver) { mutableStateListOf<PhotoAttachment>() }
    val cameraTargetUri = rememberSaveable { mutableStateOf<String?>(null) }
    val cameraTempPath = rememberSaveable { mutableStateOf<String?>(null) }
    val encodeGate = remember { Semaphore(2) }
    val photoEncodeFailedMsg = stringResource(R.string.photo_encode_failed)
    val attachmentLimitMsg = stringResource(R.string.chat_attachments_limit, MAX_PHOTOS)

    fun encodeAttachment(uri: Uri, cleanup: (() -> Unit)? = null) {
        val uriKey = uri.toString()
        attachmentScope.launch {
            var encodeFailed = false
            try {
                val att = encodeGate.withPermit {
                    withContext(Dispatchers.Default) {
                        ImageEncoder.encodeWithBytes(ctx, uri).getOrNull()?.let { enc ->
                            enc.attachment.copy(barcode = BarcodeScanner.detect(enc.jpegBytes))
                        }
                    }
                }
                val i = photos.indexOfFirst { it.uri == uriKey }
                if (i >= 0) {
                    if (att == null) {
                        photos.removeAt(i)
                        encodeFailed = true
                    } else {
                        photos[i] = att
                    }
                }
            } finally {
                // Cleanup (a temp capture file, the diary hand-off's file) never waits
                // for the snackbar: its duration is seconds and the coroutine lives on
                // the app scope.
                cleanup?.invoke()
            }
            if (encodeFailed) {
                // `show` launches in the host's composition scope: if this chat has
                // already left composition the prompt is simply never shown, instead of
                // suspending an app-scope coroutine on a detached SnackbarHostState.
                snackbar.show(photoEncodeFailedMsg)
            }
        }
    }

    fun ingestUri(uri: Uri, cleanup: (() -> Unit)? = null) {
        val uriKey = uri.toString()
        // The photo picker hands out stable per-item URIs: picking the same image twice
        // would append two attachments with one key and crash the keyed photo row.
        if (photos.size >= MAX_PHOTOS || photos.any { it.uri == uriKey }) {
            cleanup?.invoke()
            snackbar.show(attachmentLimitMsg)
            return
        }
        photos += PhotoAttachment(uri = uriKey, pending = true)
        encodeAttachment(uri, cleanup)
    }

    // A recreated composition restores the rows as URI-only pendings: re-encode them,
    // or the composer would refuse every send ("encoding") with no visible reason.
    LaunchedEffect(Unit) {
        photos.toList()
            .filter { it.uri.isNotBlank() && it.dataUrl == null }
            .forEach { encodeAttachment(it.uri.toUri()) }
    }

    val pickGallery =
        rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_PHOTOS)) { uris ->
            val slots = MAX_PHOTOS - photos.size
            if (uris.size > slots) {
                snackbar.show(attachmentLimitMsg)
            }
            uris.take(slots).forEach { ingestUri(it) }
        }
    val takePicture =
        rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
            val file = cameraTempPath.value?.let { java.io.File(it) }
            cameraTempPath.value = null
            val target = cameraTargetUri.value
            if (target != null) {
                if (ok) {
                    ingestUri(target.toUri()) { file?.delete() }
                } else {
                    // Cancelled shot: the minted temp JPEG must not leak in cacheDir.
                    file?.delete()
                }
            }
            cameraTargetUri.value = null
        }

    return ChatAttachments(
        photos,
        pickGallery,
        takePicture,
        cameraTargetUri,
        cameraTempPath,
        ::ingestUri,
    )
}
