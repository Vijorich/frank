package app.frank.nutrition.off

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Client-side sliding-window limiter for Open Food Facts, which limits reads per
 * IP to 15 product requests and 10 searches per minute.
 *
 * The limiter waits for a free slot when the wait is short, and refuses with the
 * remaining time when it is not: silently blocking a scan for half a minute is
 * worse than telling the user "try again in N s". The server's 429 cooldown
 * still wins when it sends Retry-After.
 *
 * One instance is shared by every caller in the process (scan, search, LLM
 * tools) so the budget is not spent three times independently.
 */
class OffRateLimiter(
    private val productPerMinute: Int = 15,
    private val searchPerMinute: Int = 10,
    private val clock: () -> Long = System::currentTimeMillis,
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {

    enum class Kind { PRODUCT, SEARCH }

    /** No slot before [retryAfterMs]; surfaced as a typed rate-limit failure. */
    class TooLong(val retryAfterMs: Long) : Exception()

    private val mutex = Mutex()
    private val product = ArrayDeque<Long>()
    private val search = ArrayDeque<Long>()

    /** Set by a server 429; all caller kinds share the penalty. */
    private var blockedUntilMs = 0L

    suspend fun acquire(kind: Kind) {
        while (true) {
            val wait = mutex.withLock {
                val penalty = blockedUntilMs - clock()
                if (penalty > 0L) penalty else reserve(kind)
            }
            if (wait <= 0L) return
            if (wait > MAX_BLOCK_MS) throw TooLong(wait)
            pause(wait)
        }
    }

    /** Honour a server Retry-After; the next caller gets the remaining time. */
    suspend fun penalize(seconds: Int) {
        if (seconds <= 0) return
        // Unlimited is a shared test singleton: a 429 in one test must not
        // poison every later test that reuses it.
        if (productPerMinute == Int.MAX_VALUE && searchPerMinute == Int.MAX_VALUE) return
        mutex.withLock {
            blockedUntilMs = maxOf(blockedUntilMs, clock() + seconds * 1000L)
        }
    }

    /** Adds a timestamp and returns 0, or returns the milliseconds until a slot. */
    private fun reserve(kind: Kind): Long {
        val limit = if (kind == Kind.PRODUCT) productPerMinute else searchPerMinute
        if (limit <= 0) return 0L
        val queue = if (kind == Kind.PRODUCT) product else search
        val now = clock()
        while (queue.isNotEmpty() && queue.first() <= now - WINDOW_MS) queue.removeFirst()
        if (queue.size < limit) {
            queue.addLast(now)
            return 0L
        }
        return (queue.first() + WINDOW_MS - now).coerceAtLeast(1L)
    }

    companion object {
        private const val WINDOW_MS = 60_000L

        /** A wait longer than this is reported instead of hanging the surface. */
        private const val MAX_BLOCK_MS = 2_000L

        /** Test seam: never limits and never reads the wall clock. */
        val Unlimited: OffRateLimiter = OffRateLimiter(Int.MAX_VALUE, Int.MAX_VALUE)
    }
}
