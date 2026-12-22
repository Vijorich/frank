@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package app.frank.db

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.math.max

class WriteSchedulerTest {

    @Test
    fun `drainOrder writes parents before children regardless of schedule order`() = runTest {
        val written = mutableListOf<String>()
        val scheduler = WriteScheduler<String>(
            scope = backgroundScope,
            debounceMs = 100,
            retryBaseMs = 10,
            drainOrder = compareBy { it: String ->
                listOf(
                    "products",
                    "shopping",
                    "menu_plan"
                ).indexOf(it)
            },
            persist = { table -> written += table; true },
        )
        // Child first, parent second — inside one debounce window the drain must
        // still write the parent first or the FK fails on the child upsert.
        scheduler.scheduleWrite("shopping")
        scheduler.scheduleWrite("products")
        testScheduler.advanceTimeBy(150)
        testScheduler.runCurrent()
        assertEquals(listOf("products", "shopping"), written)
    }

    @Test
    fun `debounce batches scheduled tables into one run`() = runTest {
        val written = mutableListOf<String>()
        val scheduler = WriteScheduler<String>(
            scope = backgroundScope,
            debounceMs = 100,
            retryBaseMs = 10,
            persist = { table -> written += table; true },
        )

        scheduler.scheduleWrite("a")
        scheduler.scheduleWrite("b")
        scheduler.scheduleWrite("a")
        advanceTimeBy(99)
        runCurrent()
        assertTrue(written.isEmpty())
        advanceTimeBy(2)
        runCurrent()
        assertEquals(listOf("a", "b"), written)
        assertFalse(scheduler.lastWriteFailed.value)
    }

    @Test
    fun `a permanently failing table stops auto-retrying after the retry budget`() = runTest {
        var attempts = 0
        val scheduler = WriteScheduler<String>(
            scope = backgroundScope,
            debounceMs = 10,
            retryBaseMs = 10,
            persist = { attempts++; false },
        )

        scheduler.scheduleWrite("a")
        advanceTimeBy(100_000)
        runCurrent()
        assertEquals(WriteScheduler.MAX_WRITE_RETRIES, attempts)
        assertTrue(scheduler.lastWriteFailed.value)

        // New user input triggers exactly one more attempt — no fresh infinite cycle,
        // and the retry counter was NOT reset by the new write.
        scheduler.scheduleWrite("b")
        advanceTimeBy(100_000)
        runCurrent()
        assertEquals(WriteScheduler.MAX_WRITE_RETRIES + 2, attempts)
        assertTrue(scheduler.lastWriteFailed.value)
    }

    @Test
    fun `a successful write clears the flag and restores the retry budget`() = runTest {
        var fail = true
        var attempts = 0
        val scheduler = WriteScheduler<String>(
            scope = backgroundScope,
            debounceMs = 10,
            retryBaseMs = 10,
            persist = { attempts++; !fail },
        )

        scheduler.scheduleWrite("a")
        advanceTimeBy(100_000)
        runCurrent()
        assertEquals(WriteScheduler.MAX_WRITE_RETRIES, attempts)
        assertTrue(scheduler.lastWriteFailed.value)

        fail = false
        scheduler.flush()
        assertEquals(WriteScheduler.MAX_WRITE_RETRIES + 1, attempts)
        assertFalse(scheduler.lastWriteFailed.value)

        fail = true
        scheduler.scheduleWrite("a")
        advanceTimeBy(100_000)
        runCurrent()
        // The budget restarted: one attempt for the new write plus the full retry cycle.
        assertEquals(
            WriteScheduler.MAX_WRITE_RETRIES + 1 + WriteScheduler.MAX_WRITE_RETRIES,
            attempts
        )
    }

    @Test
    fun `cancellation is not a write failure and the table is requeued`() = runTest {
        var cancelledOnce = true
        var writes = 0
        val scheduler = WriteScheduler<String>(
            scope = backgroundScope,
            debounceMs = 10,
            retryBaseMs = 10,
            persist = {
                writes++
                if (cancelledOnce) {
                    cancelledOnce = false
                    throw CancellationException("simulated transaction cancellation")
                }
                true
            },
        )

        scheduler.scheduleWrite("a")
        advanceTimeBy(11)
        runCurrent()
        assertEquals(1, writes)
        assertFalse(scheduler.lastWriteFailed.value)

        scheduler.flush()
        assertEquals(2, writes)
        assertFalse(scheduler.lastWriteFailed.value)
    }

    @Test
    fun `concurrent writers never persist in parallel and lose nothing`() = runBlocking {
        val inPersist = AtomicInteger(0)
        val maxParallel = AtomicInteger(0)
        val written = ConcurrentHashMap.newKeySet<String>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val scheduler = WriteScheduler<String>(
            scope = scope,
            debounceMs = 1,
            retryBaseMs = 1,
            persist = { table ->
                val now = inPersist.incrementAndGet()
                maxParallel.accumulateAndGet(now, ::max)
                try {
                    delay(1)
                    written += table
                    true
                } finally {
                    inPersist.decrementAndGet()
                }
            },
        )

        val tables = (1..50).map { "t$it" }
        val threads = (0 until 8).map { i ->
            thread {
                repeat(25) { j ->
                    scheduler.scheduleWrite(tables[(i * 25 + j) % tables.size])
                    Thread.sleep(1)
                }
            }
        }
        threads.forEach { it.join() }
        scheduler.flush()

        assertEquals(1, maxParallel.get())
        assertEquals(tables.toSet(), written)
        assertFalse(scheduler.lastWriteFailed.value)
    }
}
