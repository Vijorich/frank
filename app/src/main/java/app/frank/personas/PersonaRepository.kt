package app.frank.personas

import android.content.Context
import androidx.datastore.preferences.core.stringPreferencesKey
import app.frank.SettingsDataStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Chosen persona for new chats. The selection persists in its own DataStore file and is
 * hydrated once the store's initial load completes — [AppStartup][app.frank.di.AppStartup]
 * awaits [awaitSelectionHydrated] before flipping dataReady, so the UI never sees the
 * un-hydrated state. [select] is the sole writer.
 *
 * The no-DataStore constructor is for tests, which await the store load themselves
 * (TestStores.personas) and get a synchronous in-memory seed instead.
 */
class PersonaRepository(
    val store: PersonaStore,
    context: Context?,
) {
    constructor(store: PersonaStore) : this(store, context = null) {
        if (userSelected.compareAndSet(false, true)) {
            _selected.value = store.getDefault().id
        }
        hydrated.complete(Unit)
    }

    private val dataStore = context?.let { SettingsDataStore.of(it.applicationContext, FILE_NAME) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val personas: StateFlow<List<Persona>> = store.personas

    private val hydrated = CompletableDeferred<Unit>()

    private val _selected = MutableStateFlow<String?>(null)
    val selected: StateFlow<String?> = _selected

    /** A select() racing the initial hydration wins over the stored value. */
    private val userSelected = AtomicBoolean(false)

    init {
        // One-time blocking read; production constructs on Dispatchers.IO inside the
        // AppStartup warm-up.
        val storedId = runCatching { dataStore?.readBlocking()?.get(keySelected) }.getOrNull()
        scope.launch {
            store.awaitReady()
            if (userSelected.compareAndSet(false, true)) {
                _selected.value = storedId
                    ?.takeIf { id -> store.personas.value.any { it.id == id } }
                    ?: store.getDefault().id
            }
            hydrated.complete(Unit)
        }
    }

    fun select(personaId: String) {
        userSelected.set(true)
        _selected.value = personaId
        dataStore?.editAsync(scope) { it[keySelected] = personaId }
    }

    /** Completes once [selected] holds the persisted (or default) persona id. */
    suspend fun awaitSelectionHydrated() = hydrated.await()

    fun find(id: String): Persona? = personas.value.firstOrNull { it.id == id }

    fun current(): Persona = selected.value?.let { find(it) } ?: store.getDefault()

    companion object {
        private const val FILE_NAME = "persona_selection"
        private val keySelected = stringPreferencesKey("selected_persona_id")
    }
}
