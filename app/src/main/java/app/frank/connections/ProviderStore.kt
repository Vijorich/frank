package app.frank.connections

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.frank.SettingsDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.util.WeakHashMap

class ProviderStore(context: Context, fileName: String = DEFAULT_FILE_NAME) {

    private val handle: StoreHandle = handleFor(context.applicationContext, fileName)

    private val key = stringPreferencesKey("providers_json")

    /** Where a blob that failed to decode is preserved before the next write replaces
     *  it. Same DataStore as [key], so the quarantine lands in the same atomic commit
     *  as the overwrite and the raw text is never lost. */
    private val corruptKey = stringPreferencesKey("providers_json.corrupt")

    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(ProviderConnection.serializer())

    private val _loadFailed = MutableStateFlow(false)

    /** True from the moment a stored blob failed to decode (latched for the process).
     *  The blob is quarantined under [corruptKey] before any write can replace it, so
     *  this flag means "saved connections were corrupt and were preserved for
     *  diagnosis/recovery", not "the blob is gone". Read by the UI layer. */
    val loadFailed: StateFlow<Boolean> = _loadFailed

    val providers: Flow<List<ProviderConnection>> =
        handle.dataStore.data.map { prefs ->
            prefs[key]?.let { raw ->
                val decoded = runCatching { json.decodeFromString(serializer, raw) }
                decoded.getOrNull() ?: run {
                    // Never a clean silent empty list: a truncated or schema-drifted
                    // blob must be diagnosable — connections are recoverable by
                    // re-adding, but only if the failure is visible (and the raw blob
                    // is preserved by [write] before the read-model overwrites it).
                    _loadFailed.value = true
                    Timber.e(
                        decoded.exceptionOrNull(),
                        "ProviderStore: stored provider list is corrupt; starting from an empty list (raw prefix: %s)",
                        raw.take(200)
                    )
                    emptyList()
                }
            } ?: emptyList()
        }

    private suspend fun read(): List<ProviderConnection> = providers.first()

    private fun parse(raw: String): List<ProviderConnection>? =
        runCatching { json.decodeFromString(serializer, raw) }.getOrNull()

    private suspend fun write(list: List<ProviderConnection>) {
        handle.dataStore.edit { prefs ->
            // Quarantine a corrupt blob in the same commit that overwrites it: the
            // debounced read-model write would otherwise destroy the only copy of
            // whatever the user had. The first corrupt blob wins (it is the original).
            val raw = prefs[key]
            if (raw != null && prefs[corruptKey] == null && parse(raw) == null) {
                prefs[corruptKey] = raw
                _loadFailed.value = true
                Timber.e(
                    "ProviderStore: quarantined a corrupt provider blob under %s before overwriting it (raw prefix: %s)",
                    corruptKey.name,
                    raw.take(200),
                )
            }
            prefs[key] = json.encodeToString(serializer, list)
        }
    }

    /** Serializes every read-modify-write. The lock is shared per (context, file) like
     *  the DataStore handle itself: several instances over one file (preview + graph,
     *  tests) must not interleave their read-then-writes either. */
    private suspend fun <T> locked(block: suspend () -> T): T =
        handle.mutationMutex.withLock { block() }

    private suspend fun mutate(id: String, f: (ProviderConnection) -> ProviderConnection) = locked {
        write(read().map { if (it.id == id) f(it) else it })
    }

    suspend fun upsert(conn: ProviderConnection) = locked {
        val list = read()
        write(if (list.any { it.id == conn.id }) list.map { if (it.id == conn.id) conn else it } else list + conn)
    }

    suspend fun remove(id: String) = locked {
        write(read().filterNot { it.id == id })
    }

    suspend fun setModel(id: String, modelId: String?) {
        mutate(id) { it.copy(modelId = modelId) }
    }

    suspend fun toggleFavoriteModel(id: String, model: String) {
        mutate(id) {
            it.copy(favoriteModels = if (model in it.favoriteModels) it.favoriteModels - model else it.favoriteModels + model)
        }
    }

    suspend fun setHiddenModels(id: String, models: Set<String>) {
        mutate(id) { it.copy(hiddenModels = models) }
    }

    suspend fun toggleHiddenModel(id: String, model: String) {
        mutate(id) {
            it.copy(hiddenModels = if (model in it.hiddenModels) it.hiddenModels - model else it.hiddenModels + model)
        }
    }

    suspend fun updateConnection(id: String, displayName: String, baseUrlOverride: String?) {
        mutate(id) { it.copy(displayName = displayName, baseUrlOverride = baseUrlOverride) }
    }

    suspend fun pruneHiddenModels(id: String, validIds: Set<String>) {
        mutate(id) { it.copy(hiddenModels = it.hiddenModels.intersect(validIds)) }
    }

    companion object {
        private const val DEFAULT_FILE_NAME = "providers"

        private class StoreHandle(
            val dataStore: DataStore<Preferences>,
            val mutationMutex: Mutex,
        )

        /**
         * Per-(application context, file name) mutation locks. The DataStore handle
         * itself comes from [SettingsDataStore.dataStore] — one DataStore per file
         * per process, Robolectric tests isolated per Application — so only the
         * serialized-write lock is ProviderStore's own: several instances over one
         * file (preview + graph, tests) must not interleave their read-then-writes,
         * and nothing in SettingsDataStore serializes read-modify-write cycles.
         */
        private val mutationLocks = WeakHashMap<Context, MutableMap<String, Mutex>>()

        private fun handleFor(context: Context, fileName: String): StoreHandle {
            // Normalize exactly like SettingsDataStore.of: callers may pass any
            // Context, and keying the lock map on the raw context could mint a second
            // mutex over the one DataStore file (and pin a short-lived Activity).
            val app = context.applicationContext
            val mutationMutex = synchronized(mutationLocks) {
                mutationLocks.getOrPut(app) { HashMap() }.getOrPut(fileName) { Mutex() }
            }
            return StoreHandle(
                dataStore = SettingsDataStore.dataStore(app, fileName),
                mutationMutex = mutationMutex,
            )
        }
    }
}
