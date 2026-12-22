package app.frank.preview

import android.content.Context
import androidx.room3.Room
import app.frank.connections.ConnectionRegistry
import app.frank.connections.ConnectionValidator
import app.frank.connections.KeyVault
import app.frank.connections.ProviderStore
import app.frank.db.AppDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class PreviewKeyVault : KeyVault {
    private val map = mutableMapOf<String, String>()
    override fun put(providerId: String, key: String) {
        map[providerId] = key
    }

    override fun get(providerId: String): String? = map[providerId]
    override fun delete(providerId: String) {
        map.remove(providerId)
    }

    override fun has(providerId: String): Boolean = map.containsKey(providerId)

    override fun clearAll() {
        map.clear()
    }
}

fun previewScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

fun previewConnectionRegistry(
    context: Context,
    scope: CoroutineScope = previewScope(),
): ConnectionRegistry = ConnectionRegistry(
    ProviderStore(context),
    PreviewKeyVault(),
    ConnectionValidator(),
    scope,
)

/** In-memory database for @Previews: no context needed (the in-memory builder ignores it)
 *  and deliberately NOT the production [DatabaseFactory][app.frank.db.DatabaseFactory]
 *  wiring (no driver override, no schema export) — previews only render. */
fun previewDatabase(): AppDatabase =
    Room.inMemoryDatabaseBuilder<AppDatabase>().build()
