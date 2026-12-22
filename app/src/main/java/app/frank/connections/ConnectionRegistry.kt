package app.frank.connections

import app.frank.models.ModelRef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber

class ValidationException(val status: ConnectionStatus) : Exception("Validation failed: $status")

data class ConnectionRegistryState(
    val connections: List<Pair<ProviderConnection, ConnectionStatus>> = emptyList(),
    /** True until the provider store and status map complete their first combined emission. */
    val loading: Boolean = true,
    /** True when the stored provider list was corrupt and its raw blob had to be
     *  quarantined (see [ProviderStore.loadFailed]). The UI may surface this; the
     *  blob itself is preserved for diagnosis/recovery. */
    val providersLoadFailed: Boolean = false,
)

class ConnectionRegistry(
    private val store: ProviderStore,
    private val vault: KeyVault,
    private val validator: ConnectionValidator,
    private val scope: CoroutineScope,
) {
    private val statusMap = MutableStateFlow<Map<String, ConnectionStatus>>(emptyMap())

    private val refreshMutex = Mutex()
    private val inFlightRefresh = HashMap<String, Deferred<Unit>>()

    internal fun seedStatusForPreview(id: String, status: ConnectionStatus) {
        statusMap.update { it + (id to status) }
    }

    val state: StateFlow<ConnectionRegistryState> =
        combine(store.providers, store.loadFailed, statusMap) { list, loadFailed, statuses ->
            ConnectionRegistryState(
                connections = list.map { it to (statuses[it.id] ?: ConnectionStatus.Disconnected) },
                loading = false,
                providersLoadFailed = loadFailed,
            )
        }.stateIn(scope, SharingStarted.Eagerly, ConnectionRegistryState())

    val connections: StateFlow<List<Pair<ProviderConnection, ConnectionStatus>>> =
        state.map { it.connections }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    suspend fun validate(
        kind: ProviderKind,
        baseUrlOverride: String?,
        apiKey: String,
    ): ConnectionStatus = validator.validate(kind, baseUrlOverride, apiKey)

    suspend fun addConnection(
        kind: ProviderKind,
        name: String,
        baseUrlOverride: String?,
        apiKey: String,
        modelId: String? = null,
    ): String {
        val status = validator.validate(kind, baseUrlOverride, apiKey)
        if (status !is ConnectionStatus.Connected) throw ValidationException(status)
        return commitConnection(status, kind, name, baseUrlOverride, apiKey, modelId)
    }

    suspend fun commitConnection(
        status: ConnectionStatus.Connected,
        kind: ProviderKind,
        name: String,
        baseUrlOverride: String?,
        apiKey: String,
        modelId: String? = null,
        favoriteModels: Set<String> = emptySet(),
    ): String {
        val conn = ProviderConnection(
            kind = kind,
            displayName = name,
            baseUrlOverride = baseUrlOverride,
            modelId = modelId,
            favoriteModels = favoriteModels.filterTo(mutableSetOf()) { it in status.modelIds },
        )
        withContext(Dispatchers.IO) { vault.put(conn.id, apiKey) }
        store.upsert(conn)
        statusMap.update { it + (conn.id to status) }
        return conn.id
    }

    suspend fun replaceKey(id: String, newKey: String) {
        val conn = store.providers.first().firstOrNull { it.id == id }
            ?: throw ValidationException(ConnectionStatus.Disconnected)
        val status = validator.validate(conn.kind, conn.baseUrlOverride, newKey)
        if (status !is ConnectionStatus.Connected) throw ValidationException(status)
        withContext(Dispatchers.IO) { vault.put(id, newKey) }
        statusMap.update { it + (id to status) }
        store.pruneHiddenModels(id, status.modelIds.toSet())
    }

    suspend fun removeConnection(id: String) {
        withContext(Dispatchers.IO) { vault.delete(id) }
        store.remove(id)
        statusMap.update { it - id }
    }

    /**
     * Revalidates one connection. Concurrent refreshes of the same id coalesce onto a
     * single in-flight request (AutoConnector and a tool round can overlap), so the
     * provider sees one /models call and the status does not flicker.
     */
    suspend fun refresh(id: String) {
        val deferred = refreshMutex.withLock {
            inFlightRefresh.getOrPut(id) {
                scope.async {
                    try {
                        doRefresh(id)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Timber.w(e, "connection refresh failed for %s", id)
                        statusMap.update {
                            it + (id to ConnectionStatus.NetworkError(
                                e.message ?: "refresh failed"
                            ))
                        }
                    } finally {
                        refreshMutex.withLock { inFlightRefresh.remove(id) }
                    }
                }
            }
        }
        deferred.await()
    }

    private suspend fun doRefresh(id: String) {
        val conn = store.providers.first().firstOrNull { it.id == id } ?: return
        val key = withContext(Dispatchers.IO) { vault.get(id) } ?: run {
            statusMap.update { it + (id to ConnectionStatus.Disconnected) }
            return
        }
        statusMap.update { it + (id to ConnectionStatus.Validating) }
        val status = validator.validate(conn.kind, conn.baseUrlOverride, key)
        // The connection may have been removed while the request ran: re-inserting
        // its status would leave a permanently stale entry (removeConnection is the
        // only place statusMap entries are dropped).
        if (store.providers.first().none { it.id == id }) return
        statusMap.update { it + (id to status) }
        if (status is ConnectionStatus.Connected) store.pruneHiddenModels(
            id,
            status.modelIds.toSet()
        )
    }

    suspend fun selectModel(id: String, modelId: String) = store.setModel(id, modelId)

    suspend fun toggleFavorite(id: String, model: String) = store.toggleFavoriteModel(id, model)

    suspend fun setHiddenModels(id: String, models: Set<String>) = store.setHiddenModels(id, models)

    suspend fun toggleHiddenModel(id: String, model: String) = store.toggleHiddenModel(id, model)

    /**
     * Persists the edit; when the base URL changes the connection is revalidated
     * first, so a broken override lands with a failed status instead of masquerading
     * as usable.
     */
    suspend fun updateConnection(id: String, displayName: String, baseUrlOverride: String?) {
        val conn = store.providers.first().firstOrNull { it.id == id } ?: return
        if (baseUrlOverride == conn.baseUrlOverride || baseUrlOverride == conn.baseUrl) {
            store.updateConnection(id, displayName, conn.baseUrlOverride)
            return
        }
        val key = withContext(Dispatchers.IO) { vault.get(id) }
        if (key == null) {
            store.updateConnection(id, displayName, baseUrlOverride)
            statusMap.update { it + (id to ConnectionStatus.Disconnected) }
            return
        }
        statusMap.update { it + (id to ConnectionStatus.Validating) }
        val status = validator.validate(conn.kind, baseUrlOverride, key)
        store.updateConnection(id, displayName, baseUrlOverride)
        statusMap.update { it + (id to status) }
        if (status is ConnectionStatus.Connected) store.pruneHiddenModels(
            id,
            status.modelIds.toSet()
        )
    }

    /**
     * The stored API key for [id], or null when the connection has none.
     *
     * [KeyVault.get] is a blocking Keystore + SharedPreferences read, so the registry
     * performs it on [Dispatchers.IO] instead of leaving every caller to remember the
     * hop: chat prep and auto-connect can read a key from any dispatcher without
     * risking a main-thread Keystore stall.
     */
    suspend fun keyOf(id: String): String? = withContext(Dispatchers.IO) { vault.get(id) }

    fun activeConnection(): Pair<ProviderConnection, ConnectionStatus>? =
        connections.value.firstOrNull { (conn, status) ->
            status is ConnectionStatus.Connected && conn.modelId != null
        }

    fun connectionFor(ref: ModelRef?): Pair<ProviderConnection, ConnectionStatus>? = when (ref) {
        is ModelRef.Cloud -> connections.value.firstOrNull { (conn, status) ->
            conn.id == ref.connId && status is ConnectionStatus.Connected
        }

        null -> activeConnection()
    }
}
