package app.frank.di

import kotlinx.coroutines.CancellationException

/**
 * [runCatching] that lets cancellation propagate: a cancelled load is not a failure
 * and must neither be logged as one nor swallowed by a coroutine that then keeps
 * running. Use this for every `runCatching` in a suspend/coroutine context
 * (`App`, `MainActivity`, `AutoConnector`, `ChatTurnService`, startup).
 *
 * Non-coroutine call sites (a broadcast receiver's synchronous path) have no
 * cancellation to preserve and may keep plain `runCatching`.
 */
internal inline fun <T> runCatchingNotCancelling(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Throwable) {
    Result.failure(e)
}
