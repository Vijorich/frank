package app.frank.connections

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import app.frank.SettingsDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Backed by a Preferences DataStore ("secure_drop_notice_prefs"). The StateFlow mirror
 * is seeded by a documented one-time blocking read ([seed], called from AppStartup's IO
 * loader), and [setShown] persists asynchronously while updating the mirror, so
 * composition never blocks. Same shape as [app.frank.onboarding.OnboardingPrefs].
 */
internal object SecureDropNoticePrefs {

    internal const val FILE_NAME = "secure_drop_notice_prefs"
    internal val keyShown = booleanPreferencesKey("shown")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _shown = MutableStateFlow(false)

    /** True once the mirror was seeded from disk; re-seeding would clobber a
     *  [setShown] that raced the seed. */
    @Volatile
    private var seeded = false

    /** A [setShown] happened in this process: the seed must never downgrade the mirror
     *  below an acknowledgement (its async disk write may still be in flight when the
     *  startup seed reads the file). */
    @Volatile
    private var explicitShown = false

    /** One-time blocking seed; idempotent. Called from AppStartup, off the main thread. */
    fun seed(ctx: Context) {
        if (seeded) return
        synchronized(this) {
            if (seeded) return
            val read = SettingsDataStore.of(ctx, FILE_NAME).readBlocking()[keyShown] ?: false
            _shown.value = read || explicitShown
            seeded = true
        }
    }

    val shown: StateFlow<Boolean> = _shown.asStateFlow()

    fun setShown(ctx: Context) {
        explicitShown = true
        _shown.value = true
        SettingsDataStore.of(ctx, FILE_NAME).editAsync(scope) { it[keyShown] = true }
    }

    /** Test-only: clears the process-wide mirror and seed guards between cases. */
    internal fun resetForTest() {
        synchronized(this) {
            _shown.value = false
            seeded = false
            explicitShown = false
        }
    }
}
