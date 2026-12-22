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
import app.frank.models.ModelRef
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

/**
 * Turbine coverage for [ProviderDetailViewModel] states and effects, focused on the
 * revalidation triggered by [ProviderDetailViewModel.updateConnection].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class ProviderDetailViewModelTest {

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


    private fun store() = ProviderStore(ctx, "providers_dvm_${System.nanoTime()}")

    private fun registry(
        engine: MockEngine,
        store: ProviderStore,
        scope: kotlinx.coroutines.CoroutineScope
    ) =
        ConnectionRegistry(store, KeyVault(ctx), ConnectionValidator(HttpClient(engine) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }), scope)

    @Test
    fun `updateConnection with an unchanged url renames without revalidating`() = runTest {
        val store = store()
        val calls = AtomicInteger()
        val engine = MockEngine {
            calls.incrementAndGet()
            respond(
                """{"data":[{"id":"m1"}]}""",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val registry = registry(engine, store, backgroundScope)
        val id = registry.addConnection(ProviderKind.OPENAI_COMPAT, "Groq", null, "sk-g", "m1")
        val afterAdd = calls.get()

        val vm = ProviderDetailViewModel(id, ProvidersScreenDeps(registry, ModelSelection(ctx)))
        vm.state.test {
            awaitUntil { it.pair != null }
            vm.requestEdit(true)
            awaitUntil { it.editOpen }
            vm.updateConnection("Renamed", null)
            val renamed = awaitUntil { it.pair?.first?.displayName == "Renamed" && !it.editOpen }
            assertTrue(renamed.pair!!.second is ConnectionStatus.Connected)
            assertEquals(afterAdd, calls.get())
        }
    }

    @Test
    fun `updateConnection with a changed url revalidates and surfaces failure`() = runTest {
        val store = store()
        val good = registry(okEngine, store, backgroundScope)
        val id = good.addConnection(ProviderKind.OPENAI_COMPAT, "Groq", null, "sk-g", "m1")
        val bad = registry(badEngine, store, backgroundScope)

        val vm = ProviderDetailViewModel(id, ProvidersScreenDeps(bad, ModelSelection(ctx)))
        vm.state.test {
            awaitUntil { it.pair != null }
            vm.updateConnection("Groq", "https://broken.example.com/v1")
            val failed =
                awaitUntil { it.pair?.second == ConnectionStatus.HttpError(401, "Invalid API key") }
            assertEquals("https://broken.example.com/v1", failed.pair!!.first.baseUrlOverride)
            assertTrue(!vm.state.value.editOpen)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `updateConnection with a changed valid url revalidates to Connected`() = runTest {
        val store = store()
        val registry = registry(okEngine, store, backgroundScope)
        val id = registry.addConnection(ProviderKind.OPENAI_COMPAT, "Groq", null, "sk-g", "m1")

        val vm = ProviderDetailViewModel(id, ProvidersScreenDeps(registry, ModelSelection(ctx)))
        vm.state.test {
            awaitUntil { it.pair != null }
            vm.updateConnection("Groq", "https://ok.example.com/v1")
            val updated = awaitUntil {
                it.pair?.first?.baseUrlOverride == "https://ok.example.com/v1" &&
                    it.pair.second is ConnectionStatus.Connected
            }
            assertTrue(updated.pair!!.second is ConnectionStatus.Connected)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `hideAllModels emits ActiveModelHidden when the selected model gets hidden`() = runTest {
        val store = store()
        val registry = registry(okEngine, store, backgroundScope)
        val id = registry.addConnection(ProviderKind.OPENAI_COMPAT, "Groq", null, "sk-g", "m1")
        val selection = ModelSelection(ctx)
        selection.set(ModelRef.Cloud(id, "m1"))

        val vm = ProviderDetailViewModel(id, ProvidersScreenDeps(registry, selection))
        vm.state.test {
            awaitUntil { it.pair?.second is ConnectionStatus.Connected }
            vm.effects.test {
                vm.hideAllModels()
                assertEquals(ProviderDetailEffect.ActiveModelHidden, awaitItem())
            }
            val hidden = awaitUntil { it.pair?.first?.hiddenModels == setOf("m1", "m2") }
            assertEquals(setOf("m1", "m2"), hidden.pair!!.first.hiddenModels)
        }
    }

    @Test
    fun `refresh failure surfaces as a failed status without crashing`() = runTest {
        val store = store()
        val good = registry(okEngine, store, backgroundScope)
        val id = good.addConnection(ProviderKind.OPENAI_COMPAT, "Groq", null, "sk-g", "m1")
        val bad = registry(badEngine, store, backgroundScope)

        val vm = ProviderDetailViewModel(id, ProvidersScreenDeps(bad, ModelSelection(ctx)))
        vm.state.test {
            awaitUntil { it.pair != null }
            vm.refresh()
            val failed =
                awaitUntil { it.pair?.second == ConnectionStatus.HttpError(401, "Invalid API key") }
            assertEquals(ConnectionStatus.HttpError(401, "Invalid API key"), failed.pair!!.second)
        }
    }
}
