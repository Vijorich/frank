package app.frank.db

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

/**
 * Pins the TableTracker baseline contract: [TableTracker.sync] writes the diff but does
 * NOT advance the baseline — the store adopts it only after the write transaction
 * committed. Advancing inside the transaction made a commit-time failure (disk full,
 * IO error) unrecoverable: the retry diffed against a baseline claiming the rows had
 * landed, wrote nothing, reported success and dropped the pending table.
 */
class TableTrackerBaselineTest {

    @Test
    fun `a failed commit keeps the diff for the retry`() = runTest {
        val upserts = mutableListOf<List<Int>>()
        val tracker = TableTracker(
            initial = listOf(1),
            keyOf = { it },
            upsert = { upserts += it },
            delete = { },
        )

        // Emulates a store transaction: the body runs, then the commit may fail.
        suspend fun attempt(current: List<Int>, commitSucceeds: Boolean) {
            runCatching {
                tracker.syncCommitted(current) { body ->
                    body()
                    if (!commitSucceeds) throw IOException("commit failed")
                }
            }
        }

        attempt(listOf(1, 2), commitSucceeds = false)
        assertEquals(listOf(listOf(2)), upserts)

        // The baseline never moved, so the retry re-sends the same row instead of
        // reporting success with nothing on disk.
        attempt(listOf(1, 2), commitSucceeds = true)
        assertEquals(listOf(listOf(2), listOf(2)), upserts)

        // Only a committed write advances the baseline.
        attempt(listOf(1, 2), commitSucceeds = true)
        assertEquals(2, upserts.size)
    }
}
