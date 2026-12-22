package app.frank.nutritionui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import app.frank.R
import app.frank.capture.BarcodeScanner
import app.frank.nutrition.BarcodeLookup
import app.frank.nutrition.FoodResult
import app.frank.nutrition.off.OffApi
import app.frank.ui.ScreenSnackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The copy the photo flows report, resolved at composition so the holder never
 *  renders text itself: a restore after a language change must not bring back the
 *  old one. */
internal class BarcodeScanMessages(
    val failed: String,
    val notFound: String,
    val offline: String,
    val rateLimited: String,
    val malformed: String,
    val server: String,
    val rejected: String,
    val cameraUnavailable: String,
)

/** The "Estimate by photo" hand-off: the composer draft text the chat opens with and
 *  the receiver that turns the photo into a chat draft (the receiver also closes the
 *  editor, because the estimation flow supersedes the dialog). */
internal class EstimateHandoff(
    val draftText: String,
    val onPhoto: (draftText: String, photoUri: String, photoTempPath: String) -> Unit,
)

/**
 * The meal editor's photo acquisition: one pipeline from camera bytes to a filled row.
 * [scan] decodes a barcode and looks the product up, [estimate] hands the photo to the
 * coach chat; both share one busy flag, so a second tap cannot start a parallel
 * round-trip.
 *
 * The saveable slice is the open product ([food]) and the 429 cooldown end time.
 * [busy] deliberately stays in memory: its coroutine dies with the old composition,
 * and a restored spinner would spin forever.
 */
internal class MealBarcodeScan(
    private val snackbar: ScreenSnackbar,
    private val lookup: BarcodeLookup,
    private val messages: BarcodeScanMessages,
) {
    /** The chat hand-off; null hides "Estimate by photo" (an edit dialog, or a host
     *  that wires none). */
    var estimateHandoff: EstimateHandoff? = null

    /** The camera handles behind [scan] / [estimate]. They are composable-scoped, so
     *  [rememberBarcodeScan] refreshes them every composition: a restore builds this
     *  holder before any launcher exists. */
    var scanLauncher: CameraPhotoLauncher? = null
    var estimateLauncher: CameraPhotoLauncher? = null

    var busy by mutableStateOf(false)
        private set
    var food by mutableStateOf<FoodResult?>(null)
        private set
    // A 429 buys a one-minute silence: a second scan in the window would be refused
    // too. The limiter is shared, but the user still needs the reason. An absolute
    // end time survives a recreation inside the minute; a boolean would come back
    // unlocked with no idea when to reopen.
    var cooldownUntilMs by mutableLongStateOf(0L)
        private set

    fun clearFood() {
        food = null
    }

    /** One barcode round-trip: decode, look the code up, and route each outcome to its
     *  own copy. The camera result and the test seam land here, so the mapping cannot
     *  drift between them. */
    suspend fun onBarcodePhoto(photo: CameraPhoto?) {
        busy = true
        if (System.currentTimeMillis() < cooldownUntilMs) {
            busy = false
            snackbar.show(messages.rateLimited, replace = true)
            return
        }
        val bytes = photo?.bytes()
        val code = withContext(Dispatchers.IO) {
            bytes?.let { runCatching { BarcodeScanner.detect(it) }.getOrNull() }
        }
        if (code == null) {
            busy = false
            snackbar.show(messages.failed, replace = true)
            return
        }
        val result = withContext(Dispatchers.IO) { runCatching { lookup.lookup(code) } }
        busy = false
        // "Not found" is only a genuine null result; every thrown cause keeps its own
        // meaning (rate limit, no connection, server error).
        if (result.isSuccess) {
            val found = result.getOrNull()
            if (found == null) {
                snackbar.show(messages.notFound, replace = true)
            } else {
                food = found
            }
            return
        }
        val failure = result.exceptionOrNull()
        val message = when (failure?.let(::lookupFailureOf) ?: LookupFailure.Offline) {
            LookupFailure.Offline -> messages.offline
            LookupFailure.RateLimited -> {
                // The exception's own window wins; 60 s is the endpoint's fallback.
                val seconds = (failure as? OffApi.Failure.RateLimited)
                    ?.retryAfterSeconds ?: 60
                cooldownUntilMs = System.currentTimeMillis() + seconds * 1000L
                messages.rateLimited
            }
            LookupFailure.Malformed -> messages.malformed
            LookupFailure.Server -> messages.server
            LookupFailure.Rejected -> messages.rejected
        }
        snackbar.show(message, replace = true)
    }

    /** Hand the captured photo to the chat. The temp file is kept: the chat pane
     *  encodes the photo and deletes it, so it must outlive this composition. */
    suspend fun onEstimatePhoto(photo: CameraPhoto?) {
        busy = false
        val handoff = estimateHandoff ?: return
        val uri = photo?.uri
        val path = photo?.tempPath
        if (photo != null && uri != null && path != null) {
            photo.keep()
            handoff.onPhoto(handoff.draftText, uri, path)
        }
    }

    fun scan() {
        if (busy) return
        scanLauncher?.launch()
    }

    fun estimate() {
        if (busy) return
        val launcher = estimateLauncher ?: return
        busy = true
        // The chat consumes the temp path, so the seam must materialize the file.
        launcher.launch(needsFile = true)
    }

    /** The camera app is missing: the barcode path never set [busy], so it must not
     *  clear it either. */
    fun reportCameraUnavailable() {
        snackbar.show(messages.cameraUnavailable, replace = true)
    }

    /** The estimate launch failed ([unavailable]) or was cancelled. */
    fun cancelEstimate(unavailable: Boolean) {
        busy = false
        if (unavailable) reportCameraUnavailable()
    }

    companion object {
        /** The saveable slice: the open product and the cooldown end time. */
        fun saver(
            snackbar: ScreenSnackbar,
            lookup: BarcodeLookup,
            messages: BarcodeScanMessages,
        ): Saver<MealBarcodeScan, String> = Saver(
            save = { state ->
                barcodeJson.encodeToString(
                    BarcodeSnapshot.serializer(),
                    BarcodeSnapshot(state.food, state.cooldownUntilMs),
                )
            },
            restore = { encoded ->
                decodeBarcode(encoded)?.let { saved ->
                    MealBarcodeScan(snackbar, lookup, messages).apply {
                        food = saved.food
                        cooldownUntilMs = saved.cooldownUntilMs
                    }
                }
            },
        )
    }
}

/**
 * The meal editor's two camera paths, created once per composition: the barcode scan
 * decodes the shot's bytes, the estimate hand-off keeps the temp file for the chat.
 * Both share [MealBarcodeScan] and one `rememberCameraPhoto` pipeline, so neither flow
 * carries its own launcher, temp-file lifecycle or "camera unavailable" copy.
 *
 * [seamBytes] is the test seam handed to both paths.
 */
@Composable
internal fun rememberBarcodeScan(
    lookup: BarcodeLookup,
    snackbar: ScreenSnackbar,
    seamBytes: (suspend () -> ByteArray?)?,
    estimateHandoff: EstimateHandoff?,
): MealBarcodeScan {
    val messages = BarcodeScanMessages(
        failed = stringResource(R.string.meal_barcode_failed),
        notFound = stringResource(R.string.meal_barcode_not_found),
        // A lookup that never happened is not a "not found": the shared lookup copy
        // covers the network, rate-limit, malformed and HTTP causes.
        offline = stringResource(LookupFailure.Offline.messageRes),
        rateLimited = stringResource(LookupFailure.RateLimited.messageRes),
        malformed = stringResource(LookupFailure.Malformed.messageRes),
        server = stringResource(LookupFailure.Server.messageRes),
        rejected = stringResource(LookupFailure.Rejected.messageRes),
        cameraUnavailable = stringResource(R.string.chat_camera_unavailable),
    )
    val state = rememberSaveable(
        saver = MealBarcodeScan.saver(snackbar, lookup, messages),
    ) {
        MealBarcodeScan(snackbar, lookup, messages)
    }
    val scanCapture = rememberCameraPhoto(
        seamBytes = seamBytes,
        onPhoto = { photo -> state.onBarcodePhoto(photo) },
        onUnavailable = { state.reportCameraUnavailable() },
    )
    val estimateCapture = rememberCameraPhoto(
        seamBytes = seamBytes,
        onPhoto = { photo -> state.onEstimatePhoto(photo) },
        onUnavailable = { state.cancelEstimate(unavailable = true) },
        onCancelled = { state.cancelEstimate(unavailable = false) },
    )
    // Plain fields, not snapshot state: this is a wiring refresh for the next user
    // action, not something the UI renders.
    SideEffect {
        state.estimateHandoff = estimateHandoff
        state.scanLauncher = scanCapture
        state.estimateLauncher = estimateCapture
    }
    return state
}

@Serializable
private data class BarcodeSnapshot(
    val food: FoodResult? = null,
    val cooldownUntilMs: Long = 0L,
)

private val barcodeJson = Json { ignoreUnknownKeys = true }

private fun decodeBarcode(encoded: String): BarcodeSnapshot? = runCatching {
    barcodeJson.decodeFromString(BarcodeSnapshot.serializer(), encoded)
}.getOrNull()
