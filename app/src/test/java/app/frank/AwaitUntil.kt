package app.frank

import app.cash.turbine.TurbineTestContext

/**
 * Shared bounded-poll helper for tests that wait on real-time background work
 * (debounced store writes, fire-and-forget edit chains): every site previously grew
 * its own `repeat(N) { ...; Thread.sleep(...) }` loop, some without an elapsed-time
 * assert, so a wedged condition burned the full sleep budget before failing with an
 * unhelpful downstream error.
 *
 * Polls [cond] every [intervalMs] until it is true or [timeoutMs] elapses, then fails
 * with the condition's [label] and the elapsed time. The waits are small and bounded;
 * tests using real store debounces are the intended users, not a substitute for
 * virtual-time coroutine tests.
 */
fun awaitUntil(
    label: String,
    // Generous because parallel Robolectric forks on GitHub's 7 GB runners can
    // stretch a DataStore/keystore round-trip past a few seconds; a broken
    // condition still fails in bounded time.
    timeoutMs: Long = 15_000,
    intervalMs: Long = 10,
    cond: () -> Boolean,
) {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (!cond()) {
        if (System.currentTimeMillis() >= deadline) {
            throw AssertionError("awaitUntil('$label') timed out after ${timeoutMs}ms")
        }
        Thread.sleep(intervalMs)
    }
}

/**
 * Turbine twin of [awaitUntil]: consumes emitted items until [pred] matches, failing
 * after [maxItems] emissions instead of hanging a `first { }` on a flow that never
 * re-emits. Previously duplicated (identical) in nine ViewModel test files.
 */
suspend fun <T> TurbineTestContext<T>.awaitUntil(pred: (T) -> Boolean): T {
    var current = awaitItem()
    repeat(100) {
        if (pred(current)) return current
        current = awaitItem()
    }
    error("awaitUntil: predicate not met after 100 emissions")
}
