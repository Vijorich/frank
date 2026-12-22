package app.frank.db

import kotlinx.coroutines.flow.StateFlow

/**
 * The contract every Room-backed domain store satisfies, so a wholesale operation (a
 * full-backup export or restore) can await, quiesce and resume any of them without
 * naming each one. A store added later that implements this cannot escape a pass.
 */
interface DomainStore {

    /** Suspends until this store's initial load has populated its read-model. */
    suspend fun awaitReady()

    /**
     * Defers (or, for an eager store, rejects) writes for the duration of a wholesale
     * operation. Reference counted: overlapping owners nest, and writes resume on the
     * last release.
     */
    fun suspendWrites()

    fun resumeWrites()
}

/**
 * A [DomainStore] whose writes are debounced: the extra surface a restore's flush and a
 * screen's failed-write banner need. `ChatStore` and `PersonaStore` persist eagerly under
 * a lock, so they are plain [DomainStore]s and have nothing to drain.
 */
interface DebouncedDomainStore : DomainStore {

    /** Lands every deferred/debounced write now. */
    suspend fun flush()

    /** Re-drives pending writes instead of waiting out the backoff, then drains. The one
     *  contract every failed-write banner calls. */
    suspend fun retryWrite()

    val lastWriteFailed: StateFlow<Boolean>
}
