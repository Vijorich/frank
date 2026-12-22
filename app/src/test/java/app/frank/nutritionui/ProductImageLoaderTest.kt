package app.frank.nutritionui

import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

/**
 * The queueing rules behind [ProductImage]: one request per URL however many
 * composables ask (the row and the portion dialog show the same photo), a bounded
 * number of requests in flight, a cache that answers synchronously on the second
 * composition, and failures that expire instead of blacklisting a product for the
 * session.
 */
@RunWith(RobolectricTestRunner::class)
class ProductImageLoaderTest {

    private val url = "https://images.openfoodfacts.org/images/products/1/front_en.1.200.jpg"

    /** Every loader built here owns a thread pool; none may outlive its test. */
    private val loaders = mutableListOf<ProductImageLoader>()

    @After
    fun closeLoaders() {
        loaders.forEach { it.close() }
        loaders.clear()
    }

    private fun loader(
        retryAfterMs: Long = ProductImageLoader.DEFAULT_RETRY_AFTER_MS,
        fetch: (String) -> Bitmap?,
    ): ProductImageLoader = ProductImageLoader(fetch = fetch, retryAfterMs = retryAfterMs)
        .also { loaders += it }

    private fun bitmap(): Bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)

    @Test
    fun `concurrent callers share one request`() = runBlocking {
        val calls = AtomicInteger()
        val release = CountDownLatch(1)
        val subject = loader {
            calls.incrementAndGet()
            release.await()
            bitmap()
        }

        val first = async(Dispatchers.IO) { subject.load(url) }
        awaitFetch(calls)
        val second = async(Dispatchers.IO) { subject.load(url) }
        // Let the second caller enqueue before the reply lands.
        Thread.sleep(50)
        release.countDown()

        val a = first.await()
        val b = second.await()
        assertNotNull(a)
        assertSame("both callers get the one decoded bitmap", a, b)
        assertEquals("one request per URL", 1, calls.get())
    }

    @Test
    fun `at most four requests run at a time`() = runBlocking {
        val running = AtomicInteger()
        val peak = AtomicInteger()
        val release = CountDownLatch(1)
        val subject = loader {
            val now = running.incrementAndGet()
            peak.updateAndGet { maxOf(it, now) }
            release.await()
            running.decrementAndGet()
            bitmap()
        }

        val jobs = (1..7).map { index ->
            async(Dispatchers.IO) {
                subject.load("https://images.openfoodfacts.org/images/products/$index/front.jpg")
            }
        }
        // The queue has to saturate before the reply is allowed through.
        awaitCondition("four requests in flight") { running.get() >= 4 }
        assertEquals("the queue admits four, never more", 4, peak.get())
        release.countDown()
        jobs.awaitAll()
        assertEquals("the whole batch still completes", 4, peak.get())
    }

    @Test
    fun `a cached photo answers without a request and is ready on first composition`() = runBlocking {
        val calls = AtomicInteger()
        val subject = loader { calls.incrementAndGet(); bitmap() }

        assertNull("nothing decoded yet", subject.peek(url))
        assertNotNull(subject.load(url))
        assertNotNull("a cache hit composes straight onto the plate", subject.peek(url))
        assertNotNull(subject.load(url))
        assertEquals(1, calls.get())
    }

    @Test
    fun `a failed photo is retried after the park window instead of staying blank`() {
        val calls = AtomicInteger()
        val subject = loader(retryAfterMs = 40) {
            if (calls.incrementAndGet() == 1) null else bitmap()
        }

        assertNull(runBlocking { subject.load(url) })
        assertEquals(1, calls.get())
        // Parked: a second ask must not hammer the host.
        assertNull(runBlocking { subject.load(url) })
        assertEquals(1, calls.get())

        Thread.sleep(80)
        assertNotNull("the window expired, so the photo is attempted again", runBlocking { subject.load(url) })
        assertEquals(2, calls.get())
    }

    @Test
    fun `only OFF's own HTTPS hosts are allowed`() {
        assertTrue(isAllowedProductImageUrl(url))
        assertTrue(!isAllowedProductImageUrl("http://images.openfoodfacts.org/x.jpg"))
        assertTrue(!isAllowedProductImageUrl("https://example.com/x.jpg"))
        assertTrue(!isAllowedProductImageUrl("https://openfoodfacts.org.evil.test/x.jpg"))
    }

    /** Waits until the loader's queue has actually started its request. */
    private fun awaitFetch(calls: AtomicInteger) {
        awaitCondition("the request starts") { calls.get() > 0 }
    }

    private fun awaitCondition(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "$what never happened" }
            Thread.sleep(5)
        }
    }
}
