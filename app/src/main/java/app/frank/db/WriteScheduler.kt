package app.frank.db

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.min
import kotlin.time.Duration.Companion.milliseconds

/**
 * Debounced, retrying persistence for store tables. All mutable state (`writeJob`,
 * pending tables, retry counters) lives behind one [lock]; the [writeMutex] serializes
 * `writePending` runs so a flush and a debounced/retry write can never persist in
 * parallel. Retry counters are reset only by a successful write of that table — new
 * user input deliberately does not restart the backoff cycle, so a permanently broken
 * table stops auto-retrying after [MAX_WRITE_RETRIES] attempts and is written once more
 * per subsequent user write/flush instead of looping forever.
 */
class WriteScheduler<TTable>(
    private val scope: CoroutineScope,
    private val debounceMs: Long,
    private val retryBaseMs: Long,
    private val persist: suspend (TTable) -> Boolean,
    /** Optional drain order, applied when the pending set is written. HouseholdStore
     *  uses it to drain FK parents (PRODUCTS) before children (SHOPPING): a
     *  shopping-only write pending while a product-creating one lands in the same
     *  debounce window would otherwise upsert a child whose parent row does not
     *  exist yet and fail on the foreign key. Null keeps insertion order. */
    private val drainOrder: Comparator<TTable>? = null,
) {
    private val _lastWriteFailed = MutableStateFlow(false)
    val lastWriteFailed: StateFlow<Boolean> = _lastWriteFailed

    private val lock = Any()
    private val writeMutex = Mutex()
    private var writeJob: Job? = null
    private var drainJob: Job? = null
    private var pendingWrites = mutableSetOf<TTable>()
    private val retryAttempts = mutableMapOf<TTable, Int>()

    /** Reference count, not a flag: overlapping owners (a restore window around a
     *  wholesale replaceAll) nest and writes resume on the LAST release. */
    private var suspendDepth = 0
    private val deferredWrites = mutableSetOf<TTable>()

    /**
     * Defers every new [scheduleWrite] into [deferredWrites] until the matching
     * [resumeWrites]. Used around a full-backup restore so a write landing mid-restore
     * cannot clobber freshly restored rows with the pre-restore read-model — [flush]
     * alone only drains writes scheduled before it. Reference-counted: each
     * [suspendWrites] needs its own [resumeWrites], so nested owners cannot clear each
     * other's suspension early.
     */
    fun suspendWrites() {
        synchronized(lock) { suspendDepth++ }
    }

    /** Releases one [suspendWrites]; on the last release, tables mutated while
     *  suspended are written now, so they persist the post-restore read-model they were
     *  mutated against. Extra releases are ignored. */
    fun resumeWrites() {
        val deferred: List<TTable> = synchronized(lock) {
            if (suspendDepth == 0) return
            suspendDepth--
            if (suspendDepth > 0) return
            deferredWrites.toList().also { deferredWrites.clear() }
        }
        deferred.forEach { scheduleWrite(it) }
    }

    fun scheduleWrite(table: TTable) {
        synchronized(lock) {
            if (suspendDepth > 0) {
                deferredWrites += table
                return
            }
            pendingWrites += table
            writeJob?.cancel()
            writeJob = scope.launch {
                delay(debounceMs.milliseconds)
                writePending()
            }
        }
    }

    suspend fun flush() {
        // A scheduleWrite landing mid-drain cancels the drain job and requeues its
        // tables; join() then returns NORMALLY, so a single join can report success
        // while writes are still pending — exactly what flush must never do. Two
        // guards keep the re-drive safe: a concurrent flusher JOINS the in-flight
        // drain instead of cancelling it (mutual cancel-and-relaunch between two
        // flushers would never let a drain finish), and a cancelled job on a dead
        // scope will never drain (deferral/suspension is the terminal state there).
        // A drain that *failed* is not re-driven: its tables were requeued into the
        // retry path and flush must not bypass the backoff.
        while (true) {
            val job = synchronized(lock) {
                drainJob?.takeIf { it.isActive } ?: run {
                    writeJob?.cancel()
                    scope.launch { writePending() }.also {
                        drainJob = it
                        writeJob = it
                    }
                }
            }
            job.join()
            if (!job.isCancelled || !scope.isActive) return
        }
    }

    private suspend fun writePending() {
        writeMutex.withLock {
            val toWrite = synchronized(lock) {
                when {
                    // A retry or stale debounce job firing inside the restore window
                    // must not persist the pre-restore read-model; defer like a fresh
                    // scheduleWrite so resumeWrites() persists the post-restore model.
                    suspendDepth > 0 -> {
                        deferredWrites += pendingWrites
                        pendingWrites.clear()
                        emptyList()
                    }

                    else -> pendingWrites.toList().also { pendingWrites.clear() }
                }
            }
            if (toWrite.isEmpty()) return@withLock
            val ordered = drainOrder?.let { toWrite.sortedWith(it) } ?: toWrite
            val failed = mutableListOf<TTable>()
            try {
                for (table in ordered) {
                    if (!persist(table)) failed += table
                }
            } catch (e: CancellationException) {
                // Cancellation is not a write failure: requeue everything so the next
                // job (or flush) writes it, and let structured concurrency unwind.
                synchronized(lock) { pendingWrites += toWrite }
                throw e
            }
            if (failed.isEmpty()) {
                synchronized(lock) { toWrite.forEach { retryAttempts.remove(it) } }
                _lastWriteFailed.value = false
                return@withLock
            }
            val attempt = synchronized(lock) {
                pendingWrites += failed
                var max = 0
                for (t in failed) {
                    val n = (retryAttempts[t] ?: 0) + 1
                    retryAttempts[t] = n
                    if (n > max) max = n
                }
                max
            }
            _lastWriteFailed.value = true
            if (attempt < MAX_WRITE_RETRIES) scheduleRetry(attempt)
        }
    }

    /** Re-drives every pending table immediately, replacing the backoff wait. */
    fun retryNow() {
        val pending = synchronized(lock) { pendingWrites.toList() }
        pending.forEach { scheduleWrite(it) }
    }

    /** Never cancels [writeJob] here: by the time a failed run schedules its retry, the
     *  tracked job may already be a newer debounce/flush job that must survive. Redundant
     *  runs are safe — [writeMutex] serializes them and an empty pending set is a no-op. */
    private fun scheduleRetry(attempt: Int) {
        val backoffMs =
            min(retryBaseMs * (1L shl (attempt - 1).coerceAtMost(20)), MAX_RETRY_DELAY_MS)
        synchronized(lock) {
            writeJob = scope.launch {
                delay(backoffMs.milliseconds)
                writePending()
            }
        }
    }

    companion object {
        const val MAX_WRITE_RETRIES = 6
        const val MAX_RETRY_DELAY_MS = 60_000L
    }
}
