package app.frank.providers

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import app.frank.awaitUntil
import app.frank.connections.ConnectionRegistry
import app.frank.connections.ConnectionStatus
import app.frank.connections.ConnectionValidator
import app.frank.connections.KeyVault
import app.frank.connections.ObfuscatedKeyVault
import app.frank.connections.ProviderKind
import app.frank.connections.ProviderStore
import app.frank.models.ModelSelection
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Turbine coverage for the providers ViewModels (screen tests only before).
 * Same MockEngine registry harness as [ConnectionRegistryTest][app.frank.connections.ConnectionRegistryTest]:
 * the registry gets the runTest `backgroundScope`, VM launches run on the
 * unconfined test Main.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class ProvidersViewModelsTest {

    private val main = UnconfinedTestDispatcher()
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private val okEngine = MockEngine {
        respond(
            """{"data":[{"id":"m1"},{"id":"m2"}]}""",
            HttpStatusCode.OK,
            headersOf(HttpHeaders.ContentType, "application/json"),
        )
    }
    private val badEngine = MockEngine { respondError(HttpStatusCode.Unauthorized) }

    @Before
    fun setUp() {
        Dispatchers.setMain(main)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    companion object {
        @JvmStatic
        @BeforeClass
        fun installFakeVault() {
            KeyVault.factory = { ObfuscatedKeyVault(it) }
        }
    }


    private fun store() = ProviderStore(ctx, "providers_vm_${System.nanoTime()}")

    private fun registry(
        engine: MockEngine,
        store: ProviderStore,
        scope: kotlinx.coroutines.CoroutineScope
    ) =
        ConnectionRegistry(store, KeyVault(ctx), ConnectionValidator(HttpClient(engine) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }), scope)

    @Test
    fun `providers list emits connections and clears loading`() = runTest {
        val store = store()
        val registry = registry(okEngine, store, backgroundScope)
        registry.addConnection(ProviderKind.OPENAI_COMPAT, "Groq", null, "sk-g", "m1")
        val vm = ProvidersViewModel(ProvidersScreenDeps(registry, ModelSelection(ctx)))
        vm.state.test {
            // Wait for the connected status too: the registry can first emit
            // the stored row with a Disconnected placeholder, then the final
            // Connected status, and a leftover emission fails the Turbine test.
            val listed = awaitUntil {
                it.connections.isNotEmpty() && !it.loading &&
                    it.connections.single().second is ConnectionStatus.Connected
            }
            assertEquals("Groq", listed.connections.single().first.displayName)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `provider detail renames and deletes with callback`() = runTest {
        val store = store()
        val registry = registry(okEngine, store, backgroundScope)
        val id = registry.addConnection(ProviderKind.OPENAI_COMPAT, "Groq", null, "sk-g", "m1")
        val vm = ProviderDetailViewModel(id, ProvidersScreenDeps(registry, ModelSelection(ctx)))
        vm.state.test {
            awaitUntil { it.pair != null }
            vm.requestEdit(true)
            awaitUntil { it.editOpen }
            vm.updateConnection("Переименовано", null)
            val renamed =
                awaitUntil { it.pair?.first?.displayName == "Переименовано" && !it.editOpen }
            var deleted = false
            vm.confirmDelete { deleted = true }
            awaitUntil { it.pair == null }
            awaitUntil("confirmDelete callback") { deleted }
            assertFalse(vm.state.value.confirmDelete)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `provider detail replaceKey failure reports status and keeps dialog open`() = runTest {
        val store = store()
        val good = registry(okEngine, store, backgroundScope)
        val id = good.addConnection(ProviderKind.OPENAI_COMPAT, "Groq", null, "sk-g", "m1")
        val bad = registry(badEngine, store, backgroundScope)
        val vm = ProviderDetailViewModel(id, ProvidersScreenDeps(bad, ModelSelection(ctx)))
        vm.state.test {
            awaitUntil { it.pair != null }
            vm.requestReplaceKey(true)
            awaitUntil { it.replaceKey }
            vm.replaceKey("bad")
            val failed = awaitUntil { it.replaceKeyError != null }
            assertEquals(401, (failed.replaceKeyError as ConnectionStatus.HttpError).code)
            assertTrue(failed.replaceKey)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
