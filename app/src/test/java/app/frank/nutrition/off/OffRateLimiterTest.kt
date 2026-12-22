package app.frank.nutrition.off

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class OffRateLimiterTest {

    @Test
    fun `a short wait is observed, a long wait is reported`() = runTest {
        var now = 1_000L
        val waits = mutableListOf<Long>()
        val limiter = OffRateLimiter(
            productPerMinute = 2,
            searchPerMinute = 1,
            clock = { now },
            pause = { ms ->
                waits += ms
                now += ms
            },
        )

        limiter.acquire(OffRateLimiter.Kind.PRODUCT)
        limiter.acquire(OffRateLimiter.Kind.PRODUCT)

        // Two slots used; the next one is 60 s away, too long to block a scan.
        val tooLong = assertThrows(OffRateLimiter.TooLong::class.java) {
            kotlinx.coroutines.runBlocking { limiter.acquire(OffRateLimiter.Kind.PRODUCT) }
        }
        assertEquals(60_000L, tooLong.retryAfterMs)

        // One second before the window frees, the limiter waits rather than fails.
        now += 59_000L
        limiter.acquire(OffRateLimiter.Kind.PRODUCT)
        assertEquals(listOf(1_000L), waits)
    }

    @Test
    fun `search and product budgets are independent`() = runTest {
        val limiter = OffRateLimiter(
            productPerMinute = 1,
            searchPerMinute = 1,
            clock = { 0L },
            pause = { },
        )
        limiter.acquire(OffRateLimiter.Kind.PRODUCT)
        limiter.acquire(OffRateLimiter.Kind.SEARCH)
        assertThrows(OffRateLimiter.TooLong::class.java) {
            kotlinx.coroutines.runBlocking { limiter.acquire(OffRateLimiter.Kind.SEARCH) }
        }
    }

    @Test
    fun `a server penalty blocks every kind until it expires`() = runTest {
        var now = 0L
        val limiter = OffRateLimiter(
            productPerMinute = 15,
            searchPerMinute = 10,
            clock = { now },
            pause = { },
        )
        limiter.penalize(30)

        val blocked = assertThrows(OffRateLimiter.TooLong::class.java) {
            kotlinx.coroutines.runBlocking { limiter.acquire(OffRateLimiter.Kind.PRODUCT) }
        }
        assertEquals(30_000L, blocked.retryAfterMs)
        assertThrows(OffRateLimiter.TooLong::class.java) {
            kotlinx.coroutines.runBlocking { limiter.acquire(OffRateLimiter.Kind.SEARCH) }
        }

        now += 30_000L
        limiter.acquire(OffRateLimiter.Kind.PRODUCT)
    }

    @Test
    fun `unlimited never waits`() = runTest {
        repeat(100) { OffRateLimiter.Unlimited.acquire(OffRateLimiter.Kind.PRODUCT) }
        repeat(100) { OffRateLimiter.Unlimited.acquire(OffRateLimiter.Kind.SEARCH) }
    }
}
