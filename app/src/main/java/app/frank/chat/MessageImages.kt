package app.frank.chat

import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntSize
import app.frank.App
import app.frank.ui.decodeDataUrlToBitmap
import app.frank.ui.imageCacheGet
import app.frank.ui.imageCacheKey
import app.frank.ui.imageCachePut
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Decodes a stored photo/data-URL for display. [targetWidthPx]/[targetHeightPx] are
 *  the display size in pixels: stored photos decode downsampled to at least that
 *  size (visually identical after ContentScale, a fraction of the memory of the
 *  camera original), and the target is part of the cache key so tile-sized and
 *  full-screen decodes of the same photo coexist. */
@Composable
fun rememberStoredImage(
    ref: String,
    targetWidthPx: Int = 0,
    targetHeightPx: Int = 0,
): ImageBitmap? =
    if (ref.startsWith("data:")) rememberDataUrlBitmap(ref, targetWidthPx, targetHeightPx)
    else rememberPhotoPathBitmap(ref, targetWidthPx, targetHeightPx)

@Composable
private fun rememberPhotoPathBitmap(
    path: String,
    targetWidthPx: Int,
    targetHeightPx: Int,
): ImageBitmap? =
    remember(path, targetWidthPx, targetHeightPx) {
        imageCacheKey("$path#${targetWidthPx}x$targetHeightPx")
    }.let { key ->
        produceState<ImageBitmap?>(imageCacheGet(key), path, targetWidthPx, targetHeightPx) {
            if (value == null) {
                val decoded =
                    withContext(Dispatchers.IO) { decodePhotoPath(path, targetWidthPx, targetHeightPx) }
                if (decoded != null) imageCachePut(key, decoded)
                value = decoded
            }
        }.value
    }

internal fun decodePhotoPath(
    path: String,
    targetWidthPx: Int = 0,
    targetHeightPx: Int = 0,
): ImageBitmap? = runCatching {
    val f =
        runCatching { App.graph.chatStore.photoFile(path) }.getOrNull() ?: return@runCatching null
    if (!f.isFile) return@runCatching null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(f.absolutePath, bounds)
    if (targetWidthPx <= 0 || targetHeightPx <= 0 ||
        bounds.outWidth <= 0 || bounds.outHeight <= 0
    ) {
        BitmapFactory.decodeFile(f.absolutePath)?.asImageBitmap()
    } else {
        // Largest power-of-two subsampling that keeps both decoded dimensions at or
        // above the target, so Crop/Fit only ever downscales with no visible loss.
        var sample = 1
        val halfW = bounds.outWidth / 2
        val halfH = bounds.outHeight / 2
        while (halfW / sample >= targetWidthPx && halfH / sample >= targetHeightPx) sample *= 2
        BitmapFactory.decodeFile(
            f.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sample }
        )?.asImageBitmap()
    }
}.getOrNull()

/** Full-screen lightbox size in pixels; zero while the container is unknown
 *  (tests/previews), which falls back to the bounded default target. */
@Composable
internal fun lightboxTargetPx(): IntSize {
    val container = LocalWindowInfo.current.containerSize
    return if (container.width > 0 && container.height > 0) container else IntSize.Zero
}

/** Decodes a base64 data URL for display. [targetWidthPx]/[targetHeightPx] are the
 *  display size in pixels: the payload decodes downsampled to at least that size
 *  (the same contract as a stored photo) and the target is part of the cache key,
 *  so tile-sized and full-screen decodes of the same photo coexist. A caller with
 *  no measured size (a composer chip) leaves them zero and gets a 1600 px longest
 *  side instead of the camera original.
 *
 *  The LRU key is a bounded sample of the data URL, so the cache never copies or
 *  digests the payload and a synchronous probe composes a hit straight onto the
 *  image. The [dataUrl] parameter itself is only compared as a `remember` key,
 *  which short-circuits on the instance callers pass. */
@Composable
fun rememberDataUrlBitmap(
    dataUrl: String,
    targetWidthPx: Int = 0,
    targetHeightPx: Int = 0,
): ImageBitmap? =
    remember(dataUrl, targetWidthPx, targetHeightPx) {
        imageCacheKey(dataUrl) + "#" + targetWidthPx + "x" + targetHeightPx
    }.let { key ->
        produceState<ImageBitmap?>(imageCacheGet(key), key) {
            if (value == null) {
                val decoded = withContext(Dispatchers.Default) {
                    decodeDataUrlToBitmap(dataUrl, targetWidthPx, targetHeightPx)
                }
                if (decoded != null) imageCachePut(key, decoded)
                value = decoded
            }
        }.value
    }
