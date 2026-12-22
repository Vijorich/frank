package app.frank.connections

import androidx.test.core.app.ApplicationProvider
import app.frank.awaitUntil
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.time.Duration.Companion.milliseconds

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ConnectionRegistryTest {

    companion object {
        @JvmStatic
        @org.junit.BeforeClass
        fun installFakeVault() {
            KeyVault.factory = { ObfuscatedKeyVault(it) }
        }
    }

    private val okEngine = MockEngine {
        respond(
            """{"data":[{"id":"m1"},{"id":"m2"}]}""",
            HttpStatusCode.OK,
            headersOf(HttpHeaders.ContentType, "application/json"),
        )
    }
    private val badEngine = MockEngine { respondError(HttpStatusCode.Unauthorized) }

    private fun registryFor(
        engine: MockEngine,
        store: ProviderStore,
        vault: KeyVault,
        scope: kotlinx.coroutines.CoroutineScope,
    ) = ConnectionRegistry(store, vault, ConnectionValidator(HttpClient(engine) {
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
    }), scope)

    private fun registryFor(
        engine: MockEngine,
        store: ProviderStore,
        vault: KeyVault,
        scope: kotlinx.coroutines.test.TestScope,
    ) = registryFor(engine, store, vault, scope.backgroundScope)

    @Test
    fun `registry state distinguishes initial loading from a loaded empty list`() = runTest {
        val registry = registryFor(
            okEngine,
            uniqueStore(),
            KeyVault(ApplicationProvider.getApplicationContext()),
            this,
        )

        assertTrue(registry.state.value.loading)
        val loaded = registry.state.first { !it.loading }
        assertTrue(loaded.connections.isEmpty())
    }

    @Test
    fun `add valid connection persists key and row`() = runTest {
        val store = uniqueStore()
        val vault = KeyVault(ApplicationProvider.getApplicationContext())
        val registry = registryFor(okEngine, store, vault, this)

        val id = registry.addConnection(ProviderKind.OPENAI_COMPAT, "Groq", null, "sk-g", "m1")

        val list = store.providers.first()
        assertTrue(list.any { it.id == id })
        assertTrue(vault.has(id))
        assertEquals("m1", list.first { it.id == id }.modelId)
    }

    @Test
    fun `add invalid key throws and persists nothing`() = runTest {
        val store = uniqueStore()
        val vault = KeyVault(ApplicationProvider.getApplicationContext())
        val before = store.providers.first().size
        val registry = registryFor(badEngine, store, vault, this)

        try {
            registry.addConnection(ProviderKind.OPENAI_COMPAT, "Groq", null, "bad", null)
            fail("expected ValidationException")
        } catch (e: ValidationException) {
            assertEquals(ConnectionStatus.HttpError(401, "Invalid API key"), e.status)
        }
        assertEquals(before, store.providers.first().size)
        assertEquals(0, vault.get("anything")?.length ?: 0)
    }

    @Test
    @kotlinx.coroutines.ExperimentalCoroutinesApi
    fun `activeConnection picks connected with selected model`() = runTest {
        val store =
            ProviderStore(ApplicationProvider.getApplicationContext(), "providers_reg_active")
        val vault = KeyVault(ApplicationProvider.getApplicationContext())
        val registry = registryFor(
            okEngine, store, vault,
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        )

        val idNoModel = registry.addConnection(ProviderKind.OPENAI_COMPAT, "G1", null, "k", null)
        assertNull(awaitActive(registry, wantNone = true))

        val idWithModel = registry.addConnection(ProviderKind.OPENAI_COMPAT, "G2", null, "k", "m1")
        val active = awaitActive(registry)
        assertNotNull(active)
        assertEquals(idWithModel, active!!.first.id)

        registry.selectModel(idNoModel, "m2")
        assertNotNull(awaitActive(registry))
    }

    private suspend fun awaitActive(
        registry: ConnectionRegistry,
        wantNone: Boolean = false,
    ): Pair<ProviderConnection, ConnectionStatus>? {
        awaitUntil(if (wantNone) "no active connection" else "active connection") {
            val active = registry.activeConnection()
            if (wantNone) {
                val anyConnected =
                    registry.connections.value.any { (_, s) -> s is ConnectionStatus.Connected }
                anyConnected && active == null
            } else {
                active != null
            }
        }
        return registry.activeConnection()
    }

    @Test
    fun `failed refresh preserves key, retry succeeds and surfaces models`() = runTest {
        val store = uniqueStore()
        val vault = KeyVault(ApplicationProvider.getApplicationContext())
        val calls = java.util.concurrent.atomic.AtomicInteger(0)
        val engine = MockEngine {
            when (calls.getAndIncrement()) {
                1 -> respondError(HttpStatusCode.Unauthorized)
                else -> respond(
                    """{"data":[{"id":"m1"},{"id":"m2"}]}""", HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "application/json")
                )
            }
        }
        val registry = registryFor(engine, store, vault, this)

        val id = registry.addConnection(ProviderKind.OPENAI_COMPAT, "Groq", null, "sk-g", null)

        registry.refresh(id)
        assertEquals("sk-g", vault.get(id))
        val failed = registry.connections
            .first { list -> list.any { it.first.id == id && it.second is ConnectionStatus.HttpError } }
            .first { it.first.id == id }
            .second
        assertTrue(failed is ConnectionStatus.HttpError)

        registry.refresh(id)
        val recovered = registry.connections
            .first { list -> list.any { it.first.id == id && it.second is ConnectionStatus.Connected } }
            .first { it.first.id == id }
            .second
        assertEquals(listOf("m1", "m2"), (recovered as ConnectionStatus.Connected).modelIds)
        assertEquals("sk-g", vault.get(id))
    }

    @Test
    fun `removeConnection deletes key and row`() = runTest {
        val store = uniqueStore()
        val vault = KeyVault(ApplicationProvider.getApplicationContext())
        val registry = registryFor(okEngine, store, vault, this)

        val id = registry.addConnection(ProviderKind.OPENAI_COMPAT, "G", null, "k", null)
        registry.removeConnection(id)

        assertTrue(store.providers.first().none { it.id == id })
        assertTrue(!vault.has(id))
    }

    @Test
    fun `concurrent refreshes coalesce into a single request`() = runTest {
        val store = uniqueStore()
        val vault = KeyVault(ApplicationProvider.getApplicationContext())
        val calls = java.util.concurrent.atomic.AtomicInteger(0)
        val engine = MockEngine {
            calls.incrementAndGet()
            kotlinx.coroutines.delay(50)
            respond(
                """{"data":[{"id":"m1"}]}""",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val registry = registryFor(engine, store, vault, this)
        val id = registry.addConnection(ProviderKind.OPENAI_COMPAT, "G", null, "k", null)
        val afterAdd = calls.get()

        kotlinx.coroutines.coroutineScope {
            launch { registry.refresh(id) }
            launch { registry.refresh(id) }
            launch { registry.refresh(id) }
        }

        assertEquals(afterAdd + 1, calls.get())
        val status = registry.connections
            .first { list -> list.any { it.first.id == id && it.second is ConnectionStatus.Connected } }
            .first { it.first.id == id }
            .second
        assertTrue(status is ConnectionStatus.Connected)
    }

    @Test
    fun `sequential refreshes each hit the network again`() = runTest {
        val store = uniqueStore()
        val vault = KeyVault(ApplicationProvider.getApplicationContext())
        val calls = java.util.concurrent.atomic.AtomicInteger(0)
        val engine = MockEngine {
            calls.incrementAndGet()
            respond(
                """{"data":[{"id":"m1"}]}""",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val registry = registryFor(engine, store, vault, this)
        val id = registry.addConnection(ProviderKind.OPENAI_COMPAT, "G", null, "k", null)
        val afterAdd = calls.get()

        registry.refresh(id)
        registry.refresh(id)

        assertEquals(afterAdd + 2, calls.get())
    }

    @Test
    fun `updateConnection revalidates a changed base url and surfaces failure`() = runTest {
        val store = uniqueStore()
        val vault = KeyVault(ApplicationProvider.getApplicationContext())
        val registry = registryFor(okEngine, store, vault, this)
        val id = registry.addConnection(ProviderKind.OPENAI_COMPAT, "G", null, "sk-g", "m1")

        val bad = ConnectionRegistry(store, vault, ConnectionValidator(HttpClient(badEngine) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }), backgroundScope)
        bad.updateConnection(id, "G2", "https://broken.example.com/v1")

        val failed = ConnectionStatus.HttpError(401, "Invalid API key")
        val (conn, status) = bad.connections
            .first { list -> list.any { it.first.id == id && it.second == failed } }
            .first { it.first.id == id }
        assertEquals("G2", conn.displayName)
        assertEquals("https://broken.example.com/v1", conn.baseUrlOverride)
        assertEquals(failed, status)
    }

    @Test
    fun `updateConnection without url change skips validation`() = runTest {
        val store = uniqueStore()
        val vault = KeyVault(ApplicationProvider.getApplicationContext())
        val calls = java.util.concurrent.atomic.AtomicInteger(0)
        val engine = MockEngine {
            calls.incrementAndGet()
            respond(
                """{"data":[{"id":"m1"}]}""",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val registry = registryFor(engine, store, vault, this)
        val id = registry.addConnection(ProviderKind.OPENAI_COMPAT, "G", null, "sk-g", "m1")
        val afterAdd = calls.get()

        registry.updateConnection(id, "Renamed", null)

        assertEquals(afterAdd, calls.get())
        val (conn, status) = registry.connections
            .first { list ->
                list.any {
                    it.first.id == id && it.first.displayName == "Renamed" &&
                        it.second is ConnectionStatus.Connected
                }
            }
            .first { it.first.id == id }
        assertEquals("Renamed", conn.displayName)
        assertTrue(status is ConnectionStatus.Connected)
    }

    private fun uniqueStore() = ProviderStore(
        ApplicationProvider.getApplicationContext(),
        "providers_purge_${System.nanoTime()}",
    )
}
