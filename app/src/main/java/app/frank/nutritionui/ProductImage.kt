package app.frank.nutritionui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.io.ByteArrayOutputStream
import java.io.InputStream
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import app.frank.R
import app.frank.ui.AppLoadingIndicator
import app.frank.ui.Dimens
import app.frank.ui.EffectsCrossfade
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * The Open Food Facts front-photo thumbnail, decoded off the main thread and kept
 * in a small in-memory cache. The 200 px `image_front_small_url` is what OFF
 * serves for exactly this use, so no image-loading dependency is pulled in for
 * one optional thumbnail.
 *
 * The plate is the slot, not the photo: it renders at its full size with or
 * without a URL, so a list row keeps one text edge and a late (or failed) decode
 * never reflows the row. The search result list is the surface that relies on
 * this: most products carry a photo, and the ones that do not must still line up
 * with them. The plate says which state it is in: a crossed-out photo glyph when
 * there is no photo (no URL, or the loader gave up), and the loading indicator
 * while a fetch is actually in flight.
 *
 * [cornerRadius] is the caller's: a list row crops a packshot to a small corner
 * ([Dimens.radiusListItemImage]), the portion dialog's 120dp plate keeps the media
 * corner. Neither is a circle — that is the person/entity avatar shape
 * (`ExpressiveLeadingPlate`). A decoded photo crossfades over its fixed-size
 * plate on the effects token (DESIGN.md §3.5 "Image-arrival fade"): a cache hit
 * composes straight onto the image and a failed decode keeps the plate, so
 * neither ever animates.
 *
 * Photos are a separate licence from the database (CC BY-SA, not ODbL); the
 * surface's compact source/licence footer names both.
 */
@Composable
internal fun ProductImage(
    url: String?,
    contentDescription: String?,
    cornerRadius: Dp,
    modifier: Modifier = Modifier,
    size: Dp = Dimens.leadingImage,
    loader: ProductImageLoader = ProductImages,
) {
    val source = url?.takeIf { it.isNotBlank() }
    // A cache hit composes straight onto the plate: returning to a row must not
    // flash an empty square while the loader answers from memory.
    val cached = remember(source) { source?.let { loader.peek(it) } }
    // Keyed state, not produceState's remembered holder: a composition reused for a
    // different (or removed) URL must not keep painting the previous product's photo
    // while the new fetch is in flight.
    var plate by remember(source) {
        mutableStateOf(
            when {
                cached != null -> ProductPlate.Photo(cached)
                source == null -> ProductPlate.Unavailable
                else -> ProductPlate.Loading
            }
        )
    }
    LaunchedEffect(source) {
        val target = source ?: return@LaunchedEffect
        // Only a call that is actually in flight counts as loading. The loader
        // returns null at once for a URL inside its failure window, so the row shows
        // the "no photo" glyph instead of a spinner that claims a request is running.
        // A failed URL is retried while the row stays composed (see the loader's
        // KDoc); between attempts the glyph stays, so a retry never blanks the plate.
        var attempts = 0
        while (true) {
            val loaded = loader.load(target)
            if (loaded != null) {
                plate = ProductPlate.Photo(loaded)
                return@LaunchedEffect
            }
            plate = ProductPlate.Unavailable
            attempts += 1
            if (attempts >= PhotoRetryAttempts) return@LaunchedEffect
            delay(loader.retryAfterMs + PHOTO_RETRY_SLACK_MS)
        }
    }
    // A fast load (a warm queue, a small photo) must not flash the indicator during
    // its first frames: nothing under 200 ms (DESIGN.md §3.4).
    val loading = plate is ProductPlate.Loading
    var indicatorVisible by remember(source) { mutableStateOf(false) }
    LaunchedEffect(source, loading) {
        if (loading) {
            delay(LOADING_INDICATOR_DELAY_MS)
            indicatorVisible = true
        } else {
            indicatorVisible = false
        }
    }
    // One glyph size for both non-photo states: 24 dp on a list row, still modest
    // on the portion dialog's 120 dp plate; a plate smaller than the floor keeps the
    // glyph inside itself.
    val glyphSize = (size * GLYPH_SIZE_FRACTION)
        .coerceIn(minOf(Dimens.iconRow, size), minOf(Dimens.iconLarge, size))
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .testTag("productImage"),
        contentAlignment = Alignment.Center,
    ) {
        val photo = (plate as? ProductPlate.Photo)?.image
        // Target the bitmap itself: null -> bitmap is the arrival crossfade,
        // while Loading/Unavailable both keep the null side (a failed decode
        // never plays a swap). A cache hit starts on the bitmap side and so
        // composes straight onto the photo.
        EffectsCrossfade(
            targetState = photo,
            modifier = Modifier.fillMaxSize(),
            label = "productImage",
        ) { loaded ->
            if (loaded != null) {
                Image(
                    bitmap = loaded,
                    contentDescription = contentDescription,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    when (val current = plate) {
                        ProductPlate.Unavailable -> Icon(
                            painter = painterResource(R.drawable.hide_image),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .size(glyphSize)
                                .testTag("productImageUnavailable"),
                        )

                        ProductPlate.Loading -> if (indicatorVisible) {
                            AppLoadingIndicator(
                                modifier = Modifier
                                    .size(glyphSize)
                                    // Decorative: the row already announces its own wait, and a
                                    // merged progress bar on a thumbnail would be a second, wrong
                                    // "loading" to TalkBack.
                                    .clearAndSetSemantics {}
                                    .testTag("productImageLoading"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        is ProductPlate.Photo -> Unit
                    }
                }
            }
        }
    }
}

/** What a [ProductImage] plate currently holds. [Unavailable] covers both "the
 *  record has no photo URL" and "the loader gave up on it": from the row's side
 *  both are "no photo right now", and a later retry can still replace the glyph
 *  with the photo. */
private sealed interface ProductPlate {
    data class Photo(val image: ImageBitmap) : ProductPlate
    data object Loading : ProductPlate
    data object Unavailable : ProductPlate
}

/** Only OFF's own HTTPS image hosts are accepted; the URL comes from a
 *  third-party payload and must not point the app at an arbitrary host. */
internal fun isAllowedProductImageUrl(url: String): Boolean = runCatching {
    val parsed = URL(url)
    parsed.protocol == "https" && parsed.host.endsWith(".openfoodfacts.org")
}.getOrDefault(false)

/** The app-wide loader: rows and the portion dialog share one cache, one queue and
 *  one request per URL, and the dialog joins a row's download instead of starting
 *  its own. (OFF can re-revision an image between the search index and the product
 *  page; those are two different URLs, and two different URLs are two requests.) */
internal val ProductImages = ProductImageLoader()

/**
 * One shared photo loader for the product thumbnails.
 *
 * Three things matter here, and each was a visible bug before:
 *
 * - **One request per URL.** A search page composes every row of the page at
 *   once; without coalescing, the list and the portion dialog (which shows the
 *   same `image_front_small_url`) each started their own download of the same
 *   photo. Requests are shared through [inFlight] and run on this loader's own
 *   scope, so a row that scrolls away or a dialog that opens mid-fetch joins the
 *   request already running instead of cancelling or duplicating it.
 * - **A bounded queue.** Unbounded parallel requests to one host behind a CDN
 *   queue up in the socket pool and time out together; [patience] admits a few at
 *   a time and the rows fill in as the queue drains.
 * - **Failures expire.** A timeout used to blacklist the URL for the rest of the
 *   process, which left a product's photo permanently blank in the list while the
 *   dialog (a different revision of the same image) still worked. A failed URL is
 *   parked for [retryAfterMs] and then allowed another attempt.
 *
 * [fetch] is the blocking download, injectable so the queueing rules can be tested
 * without a network.
 */
internal class ProductImageLoader(
    private val fetch: (String) -> Bitmap? = ::downloadProductImage,
    /** How long a failed URL stays parked; tests shorten it. */
    val retryAfterMs: Long = DEFAULT_RETRY_AFTER_MS,
) {

    /** 16 MB of thumbnails: comfortably more than a screenful of products. */
    private val cache = object : LruCache<String, ImageBitmap>(CACHE_BYTES) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            value.width * value.height * 4
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val patience = Semaphore(MAX_PARALLEL_REQUESTS)

    /** Shared by list and dialog: one entry per URL, removed when it completes. */
    private val inFlight = mutableMapOf<String, Deferred<ImageBitmap?>>()
    private val inFlightLock = Any()

    /** url -> the moment its last attempt failed. Capped like the other maps: a long
     *  scrolling session must not grow one entry per product ever seen. */
    private val failedAt = object : LinkedHashMap<String, Long>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>): Boolean =
            size > MAX_TRACKED_URLS
    }
    private val failedLock = Any()

    /** A decoded bitmap already in memory, for a synchronous first composition. */
    fun peek(url: String): ImageBitmap? = cache.get(url)

    /** The photo for [url], or null when it cannot be had (yet). Never throws:
     *  a photo is decoration and must not take a row down with it. */
    suspend fun load(url: String): ImageBitmap? {
        cache.get(url)?.let { return it }
        if (recentlyFailed(url)) return null
        val request = synchronized(inFlightLock) {
            inFlight[url] ?: run {
                // Re-read the cache under the lock: a request that finished between the
                // check above and this point is already gone from [inFlight], and
                // starting a second download would duplicate the fetch, the decode and
                // the cached bitmap (OFF can serve one barcode twice, so two rows can
                // ask for one URL in the same frame).
                cache.get(url)?.let { return it }
                start(url).also { started ->
                    inFlight[url] = started
                    started.invokeOnCompletion {
                        synchronized(inFlightLock) {
                            if (inFlight[url] === started) inFlight.remove(url)
                        }
                    }
                }
            }
        }
        return request.await()
    }

    /** Queues the download; the shared scope keeps it alive when the row that asked
     *  for it leaves composition, so the cache still gets the photo. */
    private fun start(url: String): Deferred<ImageBitmap?> = scope.async {
        val decoded = try {
            withContext(Dispatchers.IO) { patience.withPermit { fetch(url) } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (decoded == null) {
            noteFailure(url)
            null
        } else {
            decoded.asImageBitmap().also { cache.put(url, it) }
        }
    }

    private fun recentlyFailed(url: String): Boolean = synchronized(failedLock) {
        val failed = failedAt[url] ?: return false
        val fresh = System.currentTimeMillis() - failed < retryAfterMs
        if (!fresh) failedAt.remove(url)
        fresh
    }

    private fun noteFailure(url: String) {
        // A failure that raced a successful request must not park a URL that is now
        // cached: the cache is consulted before the park on every load.
        if (cache.get(url) != null) return
        synchronized(failedLock) { failedAt[url] = System.currentTimeMillis() }
    }

    /** Stops this loader's queue. The app-wide [ProductImages] lives for the process,
     *  so only tests (which build throwaway loaders) call this. */
    fun close() {
        scope.cancel()
    }

    internal companion object {
        private const val CACHE_BYTES = 16 * 1024 * 1024
        /** OFF serves photos from a CDN, but a 50-row page asking all at once still
         *  outruns it: four keep the queue moving without starving a single photo. */
        private const val MAX_PARALLEL_REQUESTS = 4
        private const val MAX_TRACKED_URLS = 256

        /** Long enough not to hammer a host that is down, short enough that a photo
         *  missed on a train comes back on the same session. A composed thumbnail
         *  waits this window out before asking again. */
        const val DEFAULT_RETRY_AFTER_MS = 30_000L
    }
}

/** The blocking download behind [ProductImageLoader]: OFF's own HTTPS hosts only,
 *  bounded body size, bounded decode side. */
private fun downloadProductImage(url: String): Bitmap? = runCatching {
    if (!isAllowedProductImageUrl(url)) return@runCatching null
    val connection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 3_000
        readTimeout = 5_000
        // The allowlist applies to the URL we requested; a redirect must not
        // turn it into an arbitrary host.
        instanceFollowRedirects = false
        setRequestProperty("User-Agent", USER_AGENT)
        setRequestProperty("Accept", "image/*")
    }
    try {
        if (connection.responseCode !in 200..299) return@runCatching null
        val bytes = connection.inputStream.use { readCapped(it) }
            ?: return@runCatching null
        decodeBounded(bytes)
    } finally {
        connection.disconnect()
    }
}.getOrNull()

/** OFF serves images from its own hosts; identify the app like the API calls do. */
private const val USER_AGENT = "Frank (https://github.com/Vijorich/frank)"
private const val MAX_IMAGE_BYTES = 2 * 1024 * 1024
private const val MAX_DECODE_SIDE = 400

/** How many times one composed thumbnail asks for its photo before giving up: the
 *  first ask, then one per park window, so a transient failure recovers on screen
 *  while a permanently broken URL stops asking after a minute. */
private const val PhotoRetryAttempts = 3

/** Margin over the patch's park window, so the retry lands after the park expired
 *  rather than on it. */
private const val PHOTO_RETRY_SLACK_MS = 50L

/** The indicator waits this long before appearing: a warm photo must not flash it
 *  (DESIGN.md §3.4 "No indicator under 200 ms"). */
private const val LOADING_INDICATOR_DELAY_MS = 200L

/** Glyph edge as a fraction of the plate: 24.08 dp on the 56 dp list row (the icon
 *  row's own size), still a modest mark on the 120 dp portion-dialog plate. */
private const val GLYPH_SIZE_FRACTION = 24f / 56f

private fun readCapped(input: InputStream): ByteArray? {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8 * 1024)
    var total = 0
    while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        total += read
        if (total > MAX_IMAGE_BYTES) return null
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}

private fun decodeBounded(bytes: ByteArray): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_DECODE_SIDE) {
        sample *= 2
    }
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
}
