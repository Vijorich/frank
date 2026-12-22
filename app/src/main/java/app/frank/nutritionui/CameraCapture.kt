package app.frank.nutritionui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import app.frank.capture.ImageEncoder
import app.frank.capture.PhotoPicker
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One camera round-trip's product: the JPEG [bytes] a decoder or the coach chat
 *  reads, plus the cache file the camera app wrote ([uri], [tempPath]). The file
 *  pair is null on a seam shot that only needed bytes. The helper deletes the
 *  temp file once the callback returns; [keep] opts out when another surface
 *  (the chat) takes the path over. */
internal class CameraPhoto internal constructor(
    val uri: String?,
    val tempPath: String?,
    private val seamBytes: ByteArray?,
    private val tempFile: File?,
    private val encode: suspend () -> ByteArray?,
) {
    private var kept = false
    private var encoded = seamBytes
    private var attempted = seamBytes != null

    /** The image's JPEG bytes: the seam's own bytes, or the captured file
     *  encoded at most once. Null when the file cannot be read. */
    suspend fun bytes(): ByteArray? {
        if (!attempted) {
            encoded = encode()
            attempted = true
        }
        return encoded
    }

    /** The receiver owns the temp file from here (the chat encodes and deletes it). */
    fun keep() {
        kept = true
    }

    internal fun dispose() {
        if (!kept) tempFile?.delete()
    }
}

/** The handle of one camera flow; each [launch] opens the camera once.
 *  [needsFile] asks a seam capture for a real temp file, for a receiver that
 *  consumes the path (the chat hand-off); the camera always writes one. */
internal class CameraPhotoLauncher internal constructor(
    private val start: (needsFile: Boolean) -> Unit,
) {
    fun launch(needsFile: Boolean = false) = start(needsFile)
}

/**
 * The one camera capture pipeline: creates the cache file, launches the system
 * camera, reads the result back, deletes the temp file after [onPhoto] unless
 * the receiver keeps it, and reports a launch failure so the caller can say the
 * camera is missing.
 *
 * [seamBytes] is the test seam: when set, a shot uses those bytes instead of the
 * camera, so the decode chain and the chat hand-off are drivable without an
 * activity result. A seam shot materializes a real temp file only when the
 * caller launches with [CameraPhotoLauncher.launch]'s `needsFile`; the bytes-only
 * path touches no provider and writes nothing. A seam (or capture) with no image
 * arrives as a null photo.
 */
@Composable
internal fun rememberCameraPhoto(
    onPhoto: suspend (CameraPhoto?) -> Unit,
    seamBytes: (suspend () -> ByteArray?)? = null,
    onUnavailable: () -> Unit = {},
    onCancelled: () -> Unit = {},
): CameraPhotoLauncher {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // The temp file of the shot in flight: saveable, so a result that lands
    // after a recreation still names the file the camera wrote.
    var pendingUri by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingPath by rememberSaveable { mutableStateOf<String?>(null) }

    suspend fun deliver(photo: CameraPhoto?) {
        try {
            onPhoto(photo)
        } finally {
            photo?.dispose()
        }
    }

    val takePicture = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture(),
    ) { ok ->
        val target = pendingUri
        val path = pendingPath
        pendingUri = null
        pendingPath = null
        val file = path?.let(::File)
        if (target == null || file == null) {
            file?.delete()
            onCancelled()
            return@rememberLauncherForActivityResult
        }
        if (!ok) {
            file.delete()
            onCancelled()
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            deliver(
                CameraPhoto(
                    uri = target,
                    tempPath = path,
                    seamBytes = null,
                    tempFile = file,
                    encode = {
                        withContext(Dispatchers.IO) {
                            runCatching {
                                ImageEncoder.encodeWithBytes(context, target.toUri())
                                    .getOrNull()?.jpegBytes
                            }.getOrNull()
                        }
                    },
                ),
            )
        }
    }

    return CameraPhotoLauncher { needsFile ->
        val seam = seamBytes
        if (seam != null) {
            scope.launch {
                val bytes = runCatching { seam() }.getOrNull()
                if (bytes == null) {
                    deliver(null)
                    return@launch
                }
                if (!needsFile) {
                    // Bytes-only seam: a decoder reads the bytes, so skip the
                    // provider uri and the cache write entirely.
                    deliver(
                        CameraPhoto(
                            uri = null,
                            tempPath = null,
                            seamBytes = bytes,
                            tempFile = null,
                            encode = { bytes },
                        ),
                    )
                    return@launch
                }
                val (uri, file) = PhotoPicker.cameraUriProvider(context)
                val written = withContext(Dispatchers.IO) {
                    runCatching { file.writeBytes(bytes) }.isSuccess
                }
                if (!written) {
                    file.delete()
                    deliver(null)
                    return@launch
                }
                deliver(
                    CameraPhoto(
                        uri = uri.toString(),
                        tempPath = file.absolutePath,
                        seamBytes = bytes,
                        tempFile = file,
                        encode = { bytes },
                    ),
                )
            }
        } else {
            val (uri, file) = PhotoPicker.cameraUriProvider(context)
            pendingUri = uri.toString()
            pendingPath = file.absolutePath
            if (runCatching { takePicture.launch(uri) }.isFailure) {
                pendingUri = null
                pendingPath = null
                file.delete()
                onUnavailable()
            }
        }
    }
}
