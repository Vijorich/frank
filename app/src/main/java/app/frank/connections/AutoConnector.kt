package app.frank.connections

import app.frank.di.runCatchingNotCancelling
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean

class AutoConnector(
    private val scope: CoroutineScope,
    private val keyBackedProviderIds: suspend () -> List<String>,
    private val refreshProvider: suspend (String) -> Unit,
) {
    private val started = AtomicBoolean(false)

    private val _providerLoadFailed = MutableStateFlow(false)

    /**
     * True when the one-time provider-ID load failed. That failure is not treated as
     * "no key-backed providers": nothing is refreshed either way, but the caller can
     * tell a genuinely empty list from a repeated provider/DataStore failure instead
     * of the two collapsing into silence.
     */
    val providerLoadFailed: StateFlow<Boolean> = _providerLoadFailed

    fun runOnce() {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            supervisorScope {
                val providers = runCatchingNotCancelling { keyBackedProviderIds() }
                    .onFailure { e ->
                        Timber.w(e, "auto-connect: provider list unavailable; no reconnects this run")
                        _providerLoadFailed.value = true
                    }
                    .getOrNull()
                // A failed load is not an empty provider list: surface it (the flag
                // above), do not quietly behave as if nothing is configured.
                if (providers == null) return@supervisorScope
                providers.forEach { id ->
                    launch {
                        runCatchingNotCancelling { refreshProvider(id) }
                            .onFailure { e ->
                                Timber.w(e, "auto-connect: refresh failed for %s", id)
                            }
                    }
                }
            }
        }
    }
}
