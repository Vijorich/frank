package app.frank.ui

import android.graphics.BitmapFactory
import android.util.Base64
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

/**
 * The single decoded-bitmap LRU for the whole app (chat bubbles, composer previews,
 * recipe photos). Previously two independent 24 MB caches decoded the same images
 * twice.
 */
private val imageCache = object : LruCache<String, ImageBitmap>(24 * 1024 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap): Int =
        (value.width * value.height * 4).coerceAtLeast(1)
}

internal fun imageCacheGet(key: String): ImageBitmap? = imageCache.get(key)

internal fun imageCachePut(key: String, bmp: ImageBitmap) {
    imageCache.put(key, bmp)
}

/** Memory-pressure hook: LruCache never self-trims on system events, so the app
 *  forwards onTrimMemory levels here (see App.onTrimMemory). */
internal fun imageCacheEvictAll() {
    imageCache.evictAll()
}

/** Length of each sampled window in [imageCacheKey]. */
private const val KEY_SAMPLE = 128
private const val FNV_OFFSET = -0x340d631b7bdddcdbL // 0xcbf29ce484222325
private const val FNV_PRIME = 0x100000001b3L

/** Longest decoded side used when the caller has no layout size to ask for: the
 *  full-screen lightbox path. Mirrors `decodePhotoPath`'s full target. */
private const val DEFAULT_TARGET_LONGEST_PX = 1600

/**
 * Stable short key for arbitrarily long data URLs / paths.
 *
 * A data URL is several megabytes of base64, and this key is computed in
 * composition (a cache hit must compose straight onto the image, so the probe
 * cannot wait a frame). It therefore never copies, digests or scans the whole
 * payload: a 64-bit FNV-1a over the length plus three bounded windows (head,
 * middle, tail) identifies a photo, and the whole string is only hashed when it is
 * already short.
 */
internal fun imageCacheKey(ref: String): String {
    val n = ref.length
    var h = FNV_OFFSET xor n.toLong()
    if (n <= KEY_SAMPLE * 3) {
        h = sampleHash(h, ref, 0, n)
    } else {
        h = sampleHash(h, ref, 0, KEY_SAMPLE)
        h = sampleHash(h, ref, n / 2 - KEY_SAMPLE / 2, n / 2 + KEY_SAMPLE / 2)
        h = sampleHash(h, ref, n - KEY_SAMPLE, n)
    }
    return n.toString(16) + ":" + java.lang.Long.toHexString(h)
}

private fun sampleHash(h: Long, ref: String, from: Int, to: Int): Long {
    var acc = h
    for (i in from until to) acc = (acc xor ref[i].code.toLong()) * FNV_PRIME
    return acc
}

/**
 * Decodes a base64 data URL downsampled to at least [targetWidthPx] x
 * [targetHeightPx] (see the caller's display size). A data URL carries the camera
 * original, so a 64 dp chip would otherwise hold a ~20 MB bitmap in the LRU. With
 * no target the longest side is capped at [DEFAULT_TARGET_LONGEST_PX].
 */
internal fun decodeDataUrlToBitmap(
    dataUrl: String,
    targetWidthPx: Int = 0,
    targetHeightPx: Int = 0,
): ImageBitmap? {
    val i = dataUrl.indexOf(";base64,")
    if (i < 0) return null
    return runCatching {
        val bytes = Base64.decode(dataUrl.substring(i + 8), Base64.DEFAULT)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val outW = bounds.outWidth
        val outH = bounds.outHeight
        val targetW: Int
        val targetH: Int
        if (targetWidthPx > 0 && targetHeightPx > 0) {
            targetW = targetWidthPx
            targetH = targetHeightPx
        } else if (outW > 0 && outH > 0) {
            // Fit the default longest side to the photo's own aspect ratio, so a
            // portrait original is not left at full height by a square target.
            val longest = maxOf(outW, outH)
            if (outW >= outH) {
                targetW = DEFAULT_TARGET_LONGEST_PX
                targetH = DEFAULT_TARGET_LONGEST_PX * outH / longest
            } else {
                targetW = DEFAULT_TARGET_LONGEST_PX * outW / longest
                targetH = DEFAULT_TARGET_LONGEST_PX
            }
        } else {
            targetW = 0
            targetH = 0
        }
        // Largest power-of-two subsampling that keeps both decoded dimensions at or
        // above the target (decodePhotoPath's contract: Crop/Fit only ever
        // downscales, so nothing is visibly lost).
        var sample = 1
        if (targetW > 0 && targetH > 0) {
            val halfW = outW / 2
            val halfH = outH / 2
            while (halfW / sample >= targetW && halfH / sample >= targetH) sample *= 2
        }
        BitmapFactory.decodeByteArray(
            bytes,
            0,
            bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample },
        )?.asImageBitmap()
    }.getOrNull()
}
