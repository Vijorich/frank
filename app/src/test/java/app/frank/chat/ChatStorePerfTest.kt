package app.frank.chat

import androidx.test.core.app.ApplicationProvider
import app.frank.db.TestDb
import app.frank.db.TestStores
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class ChatStorePerfTest {

    private fun tmpRoot(): File {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        return File(context.cacheDir, "perf-" + System.nanoTime()).apply { mkdirs() }
    }

    @Test
    fun `append the 1001st message to a 1000-message chat under 10 ms median`() {
        org.junit.Assume.assumeTrue(
            "set RUN_PERF_TESTS=1 to run the wall-clock budget",
            System.getenv("RUN_PERF_TESTS") != null,
        )
        val root = tmpRoot()
        val store = TestStores.chat(TestDb.file(root), File(root, "chats"))
        val chat = store.create()

        repeat(1000) { i ->
            store.appendMessage(
                chat.id,
                StoredMessage(
                    role = if (i % 2 == 0) "user" else "assistant",
                    text = "message body $i ".repeat(8),
                ),
            )
        }
        repeat(5) {
            store.appendMessage(
                chat.id,
                StoredMessage(role = "user", text = "warmup $it")
            )
        }

        val samples = LongArray(21) { i ->
            val msg = StoredMessage(role = "user", text = "timed append $i")
            val t0 = System.nanoTime()
            store.appendMessage(chat.id, msg)
            System.nanoTime() - t0
        }
        samples.sort()
        val medianMs = samples[samples.size / 2] / 1_000_000.0
        val p95Ms =
            samples[(samples.size * 0.95).toInt().coerceAtMost(samples.size - 1)] / 1_000_000.0
        println("r39 perf(room): append median=${medianMs}ms p95=${p95Ms}ms over ${samples.size} samples on a 1005-message chat")
        assertTrue("median append ${medianMs}ms exceeds the 10ms budget", medianMs < 10.0)
    }

    @Test
    fun `append cost is flat from message 1 to 1000`() {
        org.junit.Assume.assumeTrue(
            "set RUN_PERF_TESTS=1 to run the wall-clock budget",
            System.getenv("RUN_PERF_TESTS") != null,
        )
        val root = tmpRoot()
        val store = TestStores.chat(TestDb.file(root), File(root, "chats"))
        val chat = store.create()

        val first = LongArray(100)
        val last = LongArray(100)
        repeat(1000) { i ->
            val t0 = System.nanoTime()
            store.appendMessage(chat.id, StoredMessage(role = "user", text = "m$i"))
            val dt = System.nanoTime() - t0
            if (i < 100) first[i] = dt
            if (i >= 900) last[i - 900] = dt
        }
        // Medians, not means: a GC pause or another class's fork landing in one window
        // moved the mean by 5x and failed a suite that is otherwise flat (the machine
        // is shared with the rest of the forked run). The median still catches real
        // growth — that is what this test is for.
        val firstMedianMs = medianMs(first)
        val lastMedianMs = medianMs(last)
        println("r39 perf(room): first-100 median=${firstMedianMs}ms, last-100 median=${lastMedianMs}ms")
        assertTrue(
            "append cost grows with chat size (first100=${firstMedianMs}ms vs last100=${lastMedianMs}ms)",
            lastMedianMs < maxOf(firstMedianMs * 5.0, 2.0),
        )
    }

    private fun medianMs(samplesNanos: LongArray): Double {
        val sorted = samplesNanos.sortedArray()
        return sorted[sorted.size / 2] / 1_000_000.0
    }
}
