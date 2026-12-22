package app.frank.onboarding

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
 * Backed by a Preferences DataStore ("onboarding_prefs"). The StateFlow mirror is
 * seeded by a documented one-time blocking read ([seed], called at startup like every
 * other settings store); [setDone] persists asynchronously and updates the mirror, so
 * composition reads never block.
 */
object OnboardingPrefs {

    internal const val FILE_NAME = "onboarding_prefs"
    internal val keyDone = booleanPreferencesKey("done")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _isDone = MutableStateFlow(false)

    /** True once the mirror was seeded from disk; re-seeding would clobber a [setDone]
     *  that raced the seed. */
    @Volatile
    private var seeded = false

    /** A [setDone] happened in this process: the seed must never downgrade the mirror
     *  below an explicit completion (its async disk write may still be in flight when
     *  the startup seed reads the file). */
    @Volatile
    private var explicitDone = false

    /** One-time blocking seed; idempotent. Called from AppStartup, off the main thread. */
    fun seed(ctx: Context) {
        if (seeded) return
        synchronized(this) {
            if (seeded) return
            val read = SettingsDataStore.of(ctx, FILE_NAME).readBlocking()[keyDone] ?: false
            _isDone.value = read || explicitDone
            seeded = true
        }
    }

    val isDone: StateFlow<Boolean> = _isDone.asStateFlow()

    fun setDone(ctx: Context) {
        explicitDone = true
        _isDone.value = true
        SettingsDataStore.of(ctx, FILE_NAME).editAsync(scope) { it[keyDone] = true }
    }

    /** The "start over" action: un-completes the wizard so the app returns to
     *  onboarding. Mirror first, async persist second — the same contract as
     *  [setDone], minus the [explicitDone] latch (a later seed must not upgrade a
     *  deliberate reset back to done). */
    fun reset(ctx: Context) {
        explicitDone = false
        _isDone.value = false
        SettingsDataStore.of(ctx, FILE_NAME).put(scope, keyDone, null)
    }
}
