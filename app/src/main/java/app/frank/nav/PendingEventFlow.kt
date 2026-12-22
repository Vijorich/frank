package app.frank.nav

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import java.util.concurrent.atomic.AtomicReference

/**
 * One-shot event bus: a [SharedFlow] plus a pending slot.
 *
 * A cold-start trigger (notification tap, deep link) can emit before its collector
 * composes (requests has no replay, so the emission is silently dropped). The pending
 * slot covers that: submit always parks the value and the collector clears it on
 * in-band delivery — tryEmit returning true proves nothing (with zero collectors it
 * also returns true and drops the value), so the slot is cleared by delivery, never by
 * the emit itself. Under a multi-submit burst the slot holds the newest value (last
 * write wins): a superseded value is not separately delivered, by design. The flow
 * buffer matches that burst rule with DROP_OLDEST: tryEmit cannot fail and a slow
 * collector loses the older buffered value, never the newest.
 */
class PendingEventFlow<T : Any> {
    private val flow = MutableSharedFlow<T>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    val requests: SharedFlow<T> = flow

    private val pending = AtomicReference<T?>(null)

    fun submit(value: T) {
        pending.set(value)
        flow.tryEmit(value)
    }

    fun consumePending(): T? = pending.getAndSet(null)
}
