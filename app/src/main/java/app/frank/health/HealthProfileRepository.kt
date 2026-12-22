package app.frank.health

import app.frank.healthconnect.CycleTrackingPort
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.StateFlow

/**
 * Read-write facade over [HealthProfileStore] for UI and coach tools, matching the
 * repository pattern of the other domains. The backup layer keeps talking to the
 * store (and the database) directly.
 */
@SingleIn(AppScope::class)
@Inject
class HealthProfileRepository(
    private val store: HealthProfileStore,
    private val cycle: CycleTrackingPort,
) {
    // Convenience for callers and tests without a wired cycle store: the
    // male-profile wipe is a no-op there. Production injects the graph's port.
    constructor(store: HealthProfileStore) : this(store, NoCycleTracking)

    val profile: StateFlow<HealthProfile> = store.profile
    val lastWriteFailed: StateFlow<Boolean> = store.lastWriteFailed

    fun update(transform: (HealthProfile) -> HealthProfile) {
        var clearCycle = false
        store.update { current ->
            val next = transform(current)
            // Only an actual transition into a non-cycle profile wipes the
            // opt-in; unrelated edits on a male profile leave it alone.
            if (current.sex.allowsCycleTracking() && !next.sex.allowsCycleTracking() &&
                cycle.enabled
            ) {
                clearCycle = true
            }
            next
        }
        // A profile switched to male is no longer a cycle-tracking user: wipe
        // the opt-in period data right away instead of merely hiding it.
        if (clearCycle) cycle.enabled = false
    }

    suspend fun flush() = store.flush()

    suspend fun retryWrite() = store.retryWrite()

    private object NoCycleTracking : CycleTrackingPort {
        override var enabled: Boolean = false
        override var periodStartsIso: List<String> = emptyList()
        override var flowLogIso: List<String> = emptyList()
    }
}
