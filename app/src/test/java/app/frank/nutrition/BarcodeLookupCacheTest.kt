package app.frank.nutrition

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.headersOf
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The cache: positive and negative TTLs, the LRU bound, the on-disk row, the
 * search cache, the stale-row revalidation window and schema migration.
 */
class BarcodeLookupCacheTest {

    @Test
    fun `a product without nutrition is cached as a miss, not re-requested`() = runTest {
        val requests = AtomicInteger()
        val lookup = lookupOf(
            countingEngine(
                requests,
                body = """{"code":"0748927024236","status":"success",
                 "product":{"product_name":"Unknown","nutriments":{}}}""",
            ),
        )

        assertNull(lookup.lookup("0748927024236"))
        assertNull(lookup.lookup("0748927024236"))
        assertEquals(1, requests.get())
    }

    @Test
    fun `found result is cached - a repeat lookup does not hit the network`() = runTest {
        val requests = AtomicInteger()
        val lookup = lookupOf(countingEngine(requests))

        val first = lookup.lookup("12345678")
        val second = lookup.lookup("12345678")

        assertNotNull(first)
        assertEquals(first, second)
        assertEquals(1, requests.get())
    }

    @Test
    fun `not-found is cached negatively within its TTL`() = runTest {
        val requests = AtomicInteger()
        val lookup = lookupOf(countingEngine(requests, body = notFoundBody()))

        assertNull(lookup.lookup("0000000000001"))
        assertNull(lookup.lookup("0000000000001"))
        assertEquals(1, requests.get())
    }

    @Test
    fun `found entries expire after the found TTL`() = runTest {
        var clock = 1_000_000L
        val requests = AtomicInteger()
        val lookup = lookupOf(countingEngine(requests), now = { clock })

        lookup.lookup("12345678")
        clock += 29L * 24 * 60 * 60 * 1000
        lookup.lookup("12345678")
        assertEquals(1, requests.get())

        clock += 2L * 24 * 60 * 60 * 1000
        lookup.lookup("12345678")
        assertEquals(2, requests.get())
    }

    @Test
    fun `not-found entries expire sooner than found ones`() = runTest {
        var clock = 1_000_000L
        val requests = AtomicInteger()
        val lookup = lookupOf(countingEngine(requests, body = notFoundBody()), now = { clock })

        assertNull(lookup.lookup("0000000000001"))
        clock += 5L * 60 * 60 * 1000
        assertNull(lookup.lookup("0000000000001"))
        assertEquals(1, requests.get())

        clock += 2L * 60 * 60 * 1000
        assertNull(lookup.lookup("0000000000001"))
        assertEquals(2, requests.get())
    }

    @Test
    fun `an old cache schema is discarded instead of serving stale fields`() = runTest {
        val file = tempCacheFile()
        try {
            file.parentFile?.mkdirs()
            file.writeText(
                """[{"barcode":"12345678","food":null,"cachedAt":${System.currentTimeMillis()}}]""",
            )
            val requests = AtomicInteger()
            val lookup = lookupOf(countingEngine(requests), cacheFile = file)

            assertNotNull(lookup.lookup("12345678"))
            assertEquals(1, requests.get())
        } finally {
            file.parentFile?.deleteRecursively()
        }
    }

    @Test
    fun `disk cache survives a new instance, including negative entries`() = runTest {
        val file = tempCacheFile()
        try {
            val firstRequests = AtomicInteger()
            val first = lookupOf(
                MockEngine { request ->
                    firstRequests.incrementAndGet()
                    val barcode = request.url.rawSegments.last()
                    val body = if (barcode == "22222222") notFoundBody() else productBody("Cached")
                    respond(
                        body,
                        HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                    )
                },
                cacheFile = file,
            )
            assertEquals("Cached", first.lookup("11111111")?.name)
            assertNull(first.lookup("22222222"))
            assertEquals(2, firstRequests.get())

            val secondRequests = AtomicInteger()
            val second = lookupOf(countingEngine(secondRequests), cacheFile = file)
            assertEquals("Cached", second.lookup("11111111")?.name)
            assertNull(second.lookup("22222222"))
            assertEquals(0, secondRequests.get())
        } finally {
            file.parentFile?.deleteRecursively()
        }
    }

    @Test
    fun `memory cache keeps LRU semantics at 64 entries`() = runTest {
        val requests = AtomicInteger()
        val lookup = lookupOf(countingEngine(requests))

        val barcodes = (0 until 65).map { "${10000000 + it}" }
        barcodes.forEach { assertNotNull(lookup.lookup(it)) }
        assertEquals(65, requests.get())

        lookup.lookup(barcodes.last())
        assertEquals(65, requests.get())

        lookup.lookup(barcodes.first())
        assertEquals(66, requests.get())
    }

    @Test
    fun `parallel lookups from several chats stay consistent`() = runTest {
        val requests = AtomicInteger()
        val file = tempCacheFile()
        try {
            val lookup = lookupOf(
                MockEngine { request ->
                    requests.incrementAndGet()
                    delay(5)
                    val barcode = request.url.rawSegments.last()
                    respond(
                        productBody("P$barcode"),
                        HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                },
                cacheFile = file,
            )

            val results = coroutineScope {
                (0 until 16).map { i ->
                    async(Dispatchers.Default) { lookup.lookup("${10000000 + (i % 4)}") }
                }.awaitAll()
            }

            results.forEachIndexed { i, food ->
                assertNotNull(food)
                assertEquals("P${10000000 + (i % 4)}", food!!.name)
            }
            assertTrue(requests.get() <= 16)
        } finally {
            file.parentFile?.deleteRecursively()
        }
    }

    @Test
    fun `search results are cached for five minutes and a repeat skips the network`() = runTest {
        var clock = 1_000_000L
        val requests = AtomicInteger()
        val lookup = lookupOf(
            MockEngine {
                requests.incrementAndGet()
                respond(
                    searchHits,
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
            },
            now = { clock },
        )

        assertEquals(1, lookup.search("oats").size)
        // Same query modulo case and surrounding spaces: one cache entry, no request.
        assertEquals(1, lookup.search("  OATS ").size)
        assertEquals(1, requests.get())

        clock += 4L * 60 * 1000
        assertEquals(1, lookup.search("oats").size)
        assertEquals(1, requests.get())

        // Past the TTL the list is stale and must be re-fetched.
        clock += 2L * 60 * 1000
        assertEquals(1, lookup.search("oats").size)
        assertEquals(2, requests.get())
    }

    @Test
    fun `a different language list is a different cache entry`() = runTest {
        var langs = "en"
        val requests = AtomicInteger()
        val lookup = lookupOf(
            MockEngine {
                requests.incrementAndGet()
                respond(
                    searchHits,
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
            },
            langs = { langs },
        )

        lookup.search("молоко")
        lookup.search("молоко")
        assertEquals(1, requests.get())

        langs = "ru,en"
        lookup.search("молоко")
        assertEquals(2, requests.get())
    }

    @Test
    fun `search caches only non-empty result sets`() = runTest {
        val requests = AtomicInteger()
        val lookup = lookupOf(
            MockEngine {
                requests.incrementAndGet()
                respond(
                    """{"hits":[]}""",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
            },
        )

        assertTrue(lookup.search("oatzzz").isEmpty())
        assertTrue(lookup.search("oatzzz").isEmpty())
        // A miss is cheap to re-ask: it is not pinned for five minutes.
        assertEquals(2, requests.get())
    }

    @Test
    fun `a failed revalidation serves the stale row and defers the next check`() = runTest {
        var clock = 1_000_000L
        val requests = AtomicInteger()
        val engine = MockEngine {
            if (requests.incrementAndGet() == 1) {
                respond(
                    """{"status":"success","product":{"product_name":"Stale",
                     "completeness":0.2,"last_modified_t":123,
                     "nutriments":{"energy-kcal_100g":100}}}""",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
            } else {
                throw IOException("no network")
            }
        }
        val lookup = lookupOf(engine, now = { clock })

        assertEquals("Stale", lookup.lookup("12345678")?.name)
        clock += 8L * 24 * 60 * 60 * 1000
        // Thin record: still inside the 30-day TTL, past the 7-day revalidation
        // window. The offline check keeps the stale row instead of failing a scan.
        assertEquals("Stale", lookup.lookup("12345678")?.name)
        assertEquals(2, requests.get())

        clock += 1L * 24 * 60 * 60 * 1000
        assertEquals("Stale", lookup.lookup("12345678")?.name)
        // The failed check deferred the next attempt; one tap did not become a
        // request per tap.
        assertEquals(2, requests.get())
    }

    @Test
    fun `a cache row keeps the raw product and re-maps it on the next process`() = runTest {
        val file = tempCacheFile()
        try {
            val first = lookupOf(countingEngine(AtomicInteger()), cacheFile = file)
            assertEquals("Product", first.lookup("12345678")?.name)
            val payload = file.readText()
            assertTrue(payload, payload.contains("\"raw\""))
            assertFalse(payload, payload.contains("\"food\""))

            // A different network answer must not be used while the row is fresh:
            // the mapped FoodResult is rebuilt from the stored raw product.
            val secondRequests = AtomicInteger()
            val second = lookupOf(
                countingEngine(secondRequests, body = productBody("Fresh")),
                cacheFile = file,
            )
            assertEquals("Product", second.lookup("12345678")?.name)
            assertEquals(0, secondRequests.get())
        } finally {
            file.parentFile?.deleteRecursively()
        }
    }

    @Test
    fun `a dated product is revalidated after the revalidation window`() = runTest {
        var clock = 1_000_000L
        val requests = AtomicInteger()
        val engine = MockEngine {
            val version = requests.incrementAndGet()
            respond(
                """{"status":"success","product":{"product_name":"Version $version",
                 "completeness":0.9,"last_modified_t":${1000 + version},
                 "nutriments":{"energy-kcal_100g":100}}}""",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val lookup = lookupOf(engine, now = { clock })

        assertEquals("Version 1", lookup.lookup("12345678")?.name)
        clock += 31L * 24 * 60 * 60 * 1000
        // The 180-day TTL still holds, but the server's date says to check again.
        assertEquals("Version 2", lookup.lookup("12345678")?.name)
        assertEquals(2, requests.get())
    }
}
