package app.frank.connections

import androidx.test.core.app.ApplicationProvider
import app.frank.awaitUntil
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.time.Duration.Companion.milliseconds

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ModelPickerTest {

    companion object {
        @JvmStatic
        @org.junit.BeforeClass
        fun installFakeVault() {
            KeyVault.factory = { ObfuscatedKeyVault(it) }
        }
    }

    private val okEngine = MockEngine {
        respond(
            """{"data":[{"id":"m1"},{"id":"m2"},{"id":"fav-1"}]}""",
            HttpStatusCode.OK,
            headersOf(HttpHeaders.ContentType, "application/json"),
        )
    }

    private fun registryFor(store: ProviderStore): ConnectionRegistry =
        ConnectionRegistry(
            store,
            KeyVault(ApplicationProvider.getApplicationContext()),
            ConnectionValidator(HttpClient(okEngine) {
                install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
            }),
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
        )

    private suspend fun awaitConnected(registry: ConnectionRegistry, id: String) {
        awaitUntil("ModelPicker connection $id") {
            registry.connections.value.firstOrNull { (c, _) -> c.id == id }
                ?.second is ConnectionStatus.Connected
        }
    }

    @Test
    fun `search filters connected models case-insensitively`() = runTest {
        val store =
            ProviderStore(ApplicationProvider.getApplicationContext(), "providers_r24_search")
        val registry = registryFor(store)
        val id = registry.addConnection(ProviderKind.OPENAI_COMPAT, "G", null, "sk", "m1")
        awaitConnected(registry, id)

        val pair = registry.connections.value.first { (c, _) -> c.id == id }
        val models = (pair.second as ConnectionStatus.Connected).modelIds
        val hits = models.filter { it.contains("FAV", ignoreCase = true) }
        assertEquals(listOf("fav-1"), hits)
    }

    @Test
    fun `toggle favorite flips membership in favoriteModels`() = runTest {
        val store = ProviderStore(ApplicationProvider.getApplicationContext(), "providers_r24_fav")
        val registry = registryFor(store)
        val id = registry.addConnection(ProviderKind.OPENAI_COMPAT, "G", null, "sk", "m1")
        awaitConnected(registry, id)

        registry.toggleFavorite(id, "fav-1")
        val afterAdd = registry.connections
            .first { list -> list.any { (c, _) -> c.id == id && "fav-1" in c.favoriteModels } }
            .first { (c, _) -> c.id == id }
            .first
        assertTrue("fav-1" in afterAdd.favoriteModels)

        registry.toggleFavorite(id, "fav-1")
        val afterRemove = registry.connections
            .first { list -> list.any { (c, _) -> c.id == id && "fav-1" !in c.favoriteModels } }
            .first { (c, _) -> c.id == id }
            .first
        assertTrue("fav-1" !in afterRemove.favoriteModels)
    }
}
