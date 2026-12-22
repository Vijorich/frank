package app.frank.db

import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.StateFlow

/**
 * A [StateFlow] facade over a store read-model that refuses to hand out [value]
 * until the owning store finished its initial load.
 *
 * The stores seed their `MutableStateFlow` read-models empty and fill them from the
 * DAO on a background dispatcher, so a reader that touches [value] before the load
 * completes silently sees "empty" instead of the persisted data. Wrapping the public
 * property makes that a loud [IllegalStateException]; writes already fail fast on the
 * same readiness signal.
 *
 * Collection is never gated: a collector always receives the current value and every
 * later update, so Compose/`combine` consumers that are allowed to render the loading
 * state keep working. [replayCache] delegates unchanged. Once [isReady] returns true,
 * [value] behaves exactly like the wrapped flow, live updates included.
 *
 * @param label human-readable model name used in the failure message.
 * @param isReady the owning store's readiness signal (`CompletableDeferred.isCompleted`).
 */
@OptIn(ExperimentalForInheritanceCoroutinesApi::class) // implementing StateFlow requires opt-in
class ReadinessGatedStateFlow<T>(
    private val delegate: StateFlow<T>,
    private val label: String,
    private val isReady: () -> Boolean,
) : StateFlow<T> {

    override val value: T
        get() {
            check(isReady()) { "$label not loaded yet; await awaitReady() before reading" }
            return delegate.value
        }

    override val replayCache: List<T> get() = delegate.replayCache

    override suspend fun collect(collector: FlowCollector<T>): Nothing =
        delegate.collect(collector)
}
