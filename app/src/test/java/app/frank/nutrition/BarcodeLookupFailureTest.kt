package app.frank.nutrition

import app.frank.nutrition.off.OffApi
import app.frank.nutrition.off.OffRateLimiter
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.HttpClient
import io.ktor.http.headersOf
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * Failure mapping: a miss versus a malformed response, HTTP errors, the
 * rate-limit delay and the offline/timeout causes. A failure is never cached.
 */
class BarcodeLookupFailureTest {

    @Test
    fun `malformed response raises the typed failure instead of a miss`() = runTest {
        // An HTML error page from a proxy, not JSON at all.
        val html = client("<html><body>Service Unavailable</body></html>")
        assertThrows(OffApi.Failure.Malformed::class.java) {
            kotlinx.coroutines.runBlocking { html.lookup("12345678") }
        }
        // Parseable JSON that is not an object.
        val array = client("""[1,2,3]""")
        assertThrows(OffApi.Failure.Malformed::class.java) {
            kotlinx.coroutines.runBlocking { array.lookup("12345678") }
        }
        // A "success" without a product object is unexpected, not a confirmed miss.
        val productless = client("""{"status":"success"}""")
        assertThrows(OffApi.Failure.Malformed::class.java) {
            kotlinx.coroutines.runBlocking { productless.lookup("12345678") }
        }
        // The search route must fail the same way instead of reporting no results.
        val searchHtml = client("<html><body>Service Unavailable</body></html>")
        assertThrows(OffApi.Failure.Malformed::class.java) {
            kotlinx.coroutines.runBlocking { searchHtml.search("milk") }
        }
    }

    @Test
    fun `lookup returns null on HTTP 404`() = runTest {
        assertNull(
            client(
                """{"status":"failure","result":{"id":"product_not_found"}}""",
                HttpStatusCode.NotFound
            )
                .lookup("0000000000001"),
        )
    }

    @Test
    fun `lookup returns null when OFF reports a failure status`() = runTest {
        assertNull(
            client("""{"status":"failure","result":{"id":"product_not_found"},"code":"0000000000001"}""")
                .lookup("0000000000001"),
        )
    }

    @Test
    fun `a 429 carries the server's Retry-After`() = runTest {
        val engine = MockEngine {
            respond(
                content = "",
                status = HttpStatusCode.TooManyRequests,
                headers = headersOf(HttpHeaders.RetryAfter, "7"),
            )
        }
        val lookup = BarcodeLookup(
            HttpClient(engine) { expectSuccess = false },
            searchLangs = { "en" },
            rateLimiter = OffRateLimiter.Unlimited,
            language = { "en" },
        )
        val failure = assertThrows(OffApi.Failure.RateLimited::class.java) {
            kotlinx.coroutines.runBlocking { lookup.lookup("12345678") }
        }
        assertEquals(7, failure.retryAfterSeconds)
    }

    @Test
    fun `network failures throw typed causes and are not cached`() = runTest {
        val rateLimited = AtomicInteger()
        val rl = lookupOf(
            countingEngine(
                rateLimited,
                body = "",
                status = HttpStatusCode.TooManyRequests
            )
        )
        assertThrows(OffApi.Failure.RateLimited::class.java) {
            kotlinx.coroutines.runBlocking { rl.lookup("12345678") }
        }
        assertThrows(OffApi.Failure.RateLimited::class.java) {
            kotlinx.coroutines.runBlocking { rl.lookup("12345678") }
        }
        assertEquals(2, rateLimited.get())

        val serverError = AtomicInteger()
        val se = lookupOf(
            countingEngine(
                serverError,
                body = "boom",
                status = HttpStatusCode.InternalServerError
            )
        )
        val http = assertThrows(OffApi.Failure.Http::class.java) {
            kotlinx.coroutines.runBlocking { se.lookup("12345678") }
        }
        assertEquals(500, http.code)
        // One short retry by design: two attempts, not a retry loop.
        assertEquals(2, serverError.get())

        val offline = AtomicInteger()
        val off = lookupOf(
            MockEngine { offline.incrementAndGet(); throw IOException("no network") },
        )
        assertThrows(OffApi.Failure.Offline::class.java) {
            kotlinx.coroutines.runBlocking { off.lookup("12345678") }
        }
        assertThrows(OffApi.Failure.Offline::class.java) {
            kotlinx.coroutines.runBlocking { off.lookup("12345678") }
        }
        assertEquals(2, offline.get())

        val timeouts = AtomicInteger()
        val to = lookupOf(
            MockEngine { timeouts.incrementAndGet(); throw SocketTimeoutException("slow") },
        )
        assertThrows(OffApi.Failure.Timeout::class.java) {
            kotlinx.coroutines.runBlocking { to.lookup("12345678") }
        }
    }

    @Test
    fun `search maps rate limiting to the typed failure`() = runTest {
        val lookup = client("""{"hits":[]}""", HttpStatusCode.TooManyRequests)
        assertThrows(OffApi.Failure.RateLimited::class.java) {
            kotlinx.coroutines.runBlocking { lookup.search("milk") }
        }
    }

    @Test
    fun `a search response without hits is malformed, not an empty result`() = runTest {
        val lookup = client("""{"count":0}""")
        assertThrows(OffApi.Failure.Malformed::class.java) {
            kotlinx.coroutines.runBlocking { lookup.search("milk") }
        }
        // A 429 is never cached, so the next call still asks (and still fails).
        val limited = AtomicInteger()
        val rl = lookupOf(
            countingEngine(limited, body = "", status = HttpStatusCode.TooManyRequests)
        )
        assertThrows(OffApi.Failure.RateLimited::class.java) {
            kotlinx.coroutines.runBlocking { rl.search("milk") }
        }
        assertThrows(OffApi.Failure.RateLimited::class.java) {
            kotlinx.coroutines.runBlocking { rl.search("milk") }
        }
        assertEquals(2, limited.get())
    }
}
