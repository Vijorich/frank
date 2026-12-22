package app.frank

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import timber.log.Timber
import java.io.IOException
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Process-wide Preferences DataStore handles for the settings stores.
 *
 * Handles are cached per (application context, file name) — the same lifecycle
 * SharedPreferences had — so production gets exactly one DataStore per file (the
 * framework refuses duplicates) and Robolectric tests (one fresh Application per
 * test) stay isolated from each other.
 *
 * Fire-and-forget edits are tracked until completion so a later
 * [Handle.readBlocking] seed always observes writes launched before it: setters
 * stay non-suspend, but read-your-writes across store instances is preserved.
 */
internal object SettingsDataStore {

    internal class Handle internal constructor(
        private val store: DataStore<Preferences>,
        private val fileName: String,
    ) {

        private val pendingEdits = ConcurrentLinkedQueue<Job>()
        private val chainLock = Any()

        @Volatile
        private var editChain: Job? = null

        private val _lastWriteFailed = kotlinx.coroutines.flow.MutableStateFlow(false)

        /** True after the most recent fire-and-forget edit failed. Session-scoped. */
        val lastWriteFailed: kotlinx.coroutines.flow.StateFlow<Boolean> = _lastWriteFailed

        /** Ordered transforms from the first failed edit onward. Later successful
         *  edits join the list too, so replaying it in order reconstructs the final
         *  in-memory state even when two edits touched the same key. */
        private val pendingTransforms = mutableListOf<(MutablePreferences) -> Unit>()

        /**
         * Current state; joins fire-and-forget edits launched before this call.
         *
         * Failure policy: transient filesystem failures (an [IOException]) degrade to
         * empty preferences — a settings store must survive a flaky read. DataStore-
         * detected file corruption degrades the same way, NOT as a crash: the factory
         * installs a ReplaceFileCorruptionHandler that recreates the file from empty
         * (and even without it a CorruptionException, itself an IOException subclass,
         * would land in this catch). Any other exception (serialization failures,
         * programming errors) propagates to the caller: swallowing it here would
         * silently turn a real bug into every preference reading as unset.
         */
        suspend fun read(): Preferences {
            pendingEdits.forEach { runCatching { it.join() } }
            return try {
                store.data.first()
            } catch (e: IOException) {
                Timber.w(e, "SettingsDataStore(%s): read failed; seeding defaults", fileName)
                emptyPreferences()
            }
        }

        /** One-time blocking initial read for store construction. */
        fun readBlocking(): Preferences = runBlocking { read() }

        /** Synchronous edit that joins pending and in-flight edits first; used by tests
         *  to seed exact DataStore state before a store reads it. */
        suspend fun editNow(transform: (MutablePreferences) -> Unit): Preferences {
            pendingEdits.forEach { runCatching { it.join() } }
            val inFlight = synchronized(chainLock) { editChain }
            inFlight?.join()
            return store.edit { transform(it) }
        }

        /**
         * Non-suspend persist path: update the StateFlow first, then fire-and-forget.
         * Each edit joins the previously launched one, so back-to-back writes commit
         * in call order — independent `store.edit` jobs racing on the DataStore mutex
         * could otherwise let an older snapshot win and wipe the newer write. The
         * chain wiring is atomic under [chainLock]: two concurrent callers must not
         * observe the same `previous`, or their edits could commit out of call order.
         */
        fun editAsync(scope: CoroutineScope, transform: (MutablePreferences) -> Unit) {
            val job = synchronized(chainLock) {
                enqueue(scope, transform, retry = false)
            }
            job.start()
        }

        /** The single write path for a mirrored preference: persist [value], or
         *  remove the key when it is null. Callers that key "no value" to an
         *  empty collection or blank string pass null through their encoder. */
        fun <T> put(scope: CoroutineScope, key: Preferences.Key<T>, value: T?) {
            editAsync(scope) { it.setOrRemove(key, value) }
        }

        /** Replays every transform since the first failure, in original order. */
        fun retryPersist(scope: CoroutineScope) {
            val pending = synchronized(chainLock) {
                if (pendingTransforms.isEmpty()) return
                pendingTransforms.toList().also { pendingTransforms.clear() }
            }
            val replay: (MutablePreferences) -> Unit = { prefs -> pending.forEach { it(prefs) } }
            val job = synchronized(chainLock) {
                enqueue(scope, replay, retry = true)
            }
            job.start()
        }

        private fun enqueue(
            scope: CoroutineScope,
            transform: (MutablePreferences) -> Unit,
            retry: Boolean,
        ): Job {
            val previous = editChain
            return scope.launch(start = CoroutineStart.LAZY) {
                previous?.join()
                runCatching { store.edit { transform(it) } }
                    .onSuccess {
                        synchronized(chainLock) {
                            if (retry) {
                                pendingTransforms.clear()
                            } else if (pendingTransforms.isNotEmpty()) {
                                pendingTransforms.add(transform)
                            }
                            _lastWriteFailed.value = pendingTransforms.isNotEmpty()
                        }
                    }
                    .onFailure { e ->
                        synchronized(chainLock) {
                            pendingTransforms.add(transform)
                            _lastWriteFailed.value = true
                        }
                        Timber.e(
                            e,
                            "SettingsDataStore(%s): edit failed; in-memory state may diverge from disk",
                            fileName
                        )
                    }
            }.also { launched ->
                editChain = launched
                pendingEdits.add(launched)
                launched.invokeOnCompletion { pendingEdits.remove(launched) }
            }
        }

        /** The underlying DataStore for stores that run their own persistence
         *  lifecycle (e.g. ProviderStore's locked read-modify-write cycle) and need
         *  only the one-handle-per-file guarantee, not the seed/edit-chain
         *  machinery of [read]/[editAsync]. */
        val dataStore: DataStore<Preferences> get() = store
    }

    private val handles = WeakHashMap<Context, MutableMap<String, Handle>>()

    /** Raw [DataStore] access through the same handle cache as [of], for stores that
     *  manage their own persistence lifecycle (suspend edits, their own
     *  read-modify-write serialization) instead of the seed / fire-and-forget edit
     *  lifecycle. One DataStore per file per process holds here too. */
    internal fun dataStore(context: Context, fileName: String): DataStore<Preferences> =
        of(context, fileName).dataStore

    internal fun of(context: Context, fileName: String): Handle {
        val app = context.applicationContext
        // Resolve the file OUTSIDE the produceFile lambda: a lambda capturing `app`
        // would make the map value strongly reference its own WeakHashMap key, so the
        // entry could never be expunged and every Application would leak for the
        // whole process lifetime.
        val file = app.preferencesDataStoreFile(fileName)
        return synchronized(handles) {
            handles.getOrPut(app) { HashMap() }[fileName] ?: Handle(
                PreferenceDataStoreFactory.create(
                    scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                    // A corrupt prefs file must not wedge the store for the whole
                    // process lifetime (read() degrades to defaults, but every edit
                    // would keep failing): recreate the file from empty preferences,
                    // which is exactly the "seeding defaults" behavior below.
                    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                    produceFile = { file },
                ),
                fileName,
            ).also { handles.getValue(app)[fileName] = it }
        }
    }
}

/**
 * The one remove-or-put rule for a preference: null removes the key, any other
 * value persists it. Used directly inside a multi-key edit so a store that must
 * commit several keys atomically does not restate the rule per key.
 */
internal fun <T> MutablePreferences.setOrRemove(key: Preferences.Key<T>, value: T?) {
    if (value == null) remove(key) else this[key] = value
}
