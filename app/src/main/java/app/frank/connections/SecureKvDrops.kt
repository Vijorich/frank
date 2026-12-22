package app.frank.connections

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber

/**
 * Process-wide signal that [KeystoreSecureKv] removed at least one stored secret it
 * could not decrypt. A boolean is enough: the gate only needs to know that something
 * was lost, and repeated drops (including the double visit through [KeyVault.has])
 * must not multiply the notice.
 */
internal object SecureKvDrops {

    private val _dropped = MutableStateFlow(false)

    val dropped: StateFlow<Boolean> = _dropped.asStateFlow()

    /** Called from [KeystoreSecureKv.get]'s drop branch only. */
    fun record(key: String) {
        Timber.w("Dropped unreadable secure value for %s", key)
        _dropped.value = true
    }

    /** Test-only: clears the process-wide flag between cases in one sandbox. */
    internal fun resetForTest() {
        _dropped.value = false
    }
}
