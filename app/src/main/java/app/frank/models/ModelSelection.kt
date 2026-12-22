package app.frank.models

import android.content.Context
import androidx.datastore.preferences.core.stringPreferencesKey
import app.frank.SettingsDataStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json

/**
 * Backed by a Preferences DataStore ("model_selection"). The one-time blocking initial
 * read runs at construction; [AppStartup][app.frank.di.AppStartup] warms this singleton
 * on Dispatchers.IO during startup so the first access from composition never blocks
 * the main thread on DataStore. Setters update the StateFlow immediately and persist
 * asynchronously.
 */
@SingleIn(AppScope::class)
@Inject
class ModelSelection(context: Context) {

    private val dataStore = SettingsDataStore.of(context.applicationContext, FILE_NAME)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }

    val lastWriteFailed: StateFlow<Boolean> = dataStore.lastWriteFailed

    fun retryPersist() = dataStore.retryPersist(scope)

    private val _current = MutableStateFlow(readCurrent())
    val current: StateFlow<ModelRef?> = _current

    fun set(ref: ModelRef?) {
        _current.value = ref
        dataStore.put(
            scope,
            keyCurrent,
            ref?.let { json.encodeToString(ModelRef.serializer(), it) },
        )
    }

    private fun readCurrent(): ModelRef? =
        dataStore.readBlocking()[keyCurrent]?.let { raw ->
            runCatching { json.decodeFromString(ModelRef.serializer(), raw) }.getOrNull()
        }

    companion object {
        const val KEY_CURRENT = "current_model"
        private const val FILE_NAME = "model_selection"
        private val keyCurrent = stringPreferencesKey(KEY_CURRENT)
    }
}
