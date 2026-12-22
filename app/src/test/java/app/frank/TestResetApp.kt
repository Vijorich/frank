package app.frank

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import timber.log.Timber

/**
 * The Robolectric application for the whole suite (robolectric.properties `application=`).
 *
 * Robolectric builds one instance per test method, and the constructor runs before the
 * component factory materializes the graph — the only per-test hook with that guarantee.
 * A fork shares one JVM across up to `forkEvery` classes; on a single process-wide scope
 * every test's graph leaves long-lived consumers on it (store writers, schedulers,
 * reminder loops), and they accumulate onto the sandbox main looper for every later
 * class in the fork. That surfaced as 20s-await flakes in the real-activity screen
 * tests while everything passed in isolation. Cancelling the previous scope here
 * bounds the leak to one test. Production keeps one scope for the process lifetime
 * and never reassigns `App.appScope`.
 */
class TestResetApp : App() {

    init {
        appScope.cancel()
        appScope = CoroutineScope(
            SupervisorJob() + Dispatchers.Main.immediate + testUncaughtHandler,
        )
    }

    private companion object {
        val testUncaughtHandler = CoroutineExceptionHandler { _, e ->
            if (e !is CancellationException) Timber.e(e, "uncaught exception in test appScope")
        }
    }
}
