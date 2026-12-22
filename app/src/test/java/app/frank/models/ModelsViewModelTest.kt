package app.frank.models

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import app.frank.awaitUntil
import app.frank.connections.ConnectionRegistry
import app.frank.connections.ConnectionValidator
import app.frank.connections.ObfuscatedKeyVault
import app.frank.connections.ProviderKind
import app.frank.connections.ProviderStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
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
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Turbine coverage for [ModelsViewModel]; same MockEngine registry harness as
 * [app.frank.providers.ProvidersViewModelsTest].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class ModelsViewModelTest {

    private val main = UnconfinedTestDispatcher()
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private val okEngine = MockEngine {
        respond(
            """{"data":[{"id":"m1"},{"id":"m2"}]}""",
            HttpStatusCode.OK,
            headersOf(HttpHeaders.ContentType, "application/json"),
        )
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(main)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }


    private class Fixture(val deps: ModelsScreenDeps, val store: ProviderStore)

    private fun fixture(scope: kotlinx.coroutines.CoroutineScope): Fixture {
        val store = ProviderStore(ctx, "models_vm_${System.nanoTime()}")
        val registry = ConnectionRegistry(
            store,
            ObfuscatedKeyVault(ctx),
            ConnectionValidator(HttpClient(okEngine) {
                install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
            }),
            scope
        )
        return Fixture(ModelsScreenDeps(registry, ModelSelection(ctx)), store)
    }

    private fun deps(scope: kotlinx.coroutines.CoroutineScope): ModelsScreenDeps =
        fixture(scope).deps

    @Test
    fun `state lists the unified models of a committed connection`() = runTest {
        val deps = deps(backgroundScope)
        val connId =
            deps.registry.addConnection(ProviderKind.OPENAI_COMPAT, "Groq", null, "sk-g", "m1")
        deps.modelSelection.set(ModelRef.Cloud(connId, "m1"))
        val vm = ModelsViewModel(deps)
        vm.state.test {
            val state = awaitUntil { it.unified.isNotEmpty() }
            assertEquals(listOf("m1", "m2"), state.unified.map { it.label })
            // The persisted selection marks the unified entry selected and floats it first.
            assertTrue(state.unified.first { it.label == "m1" }.selected)
        }
    }

    @Test
    fun `pick persists the selection, marks it current and emits Picked`() = runTest {
        val fx = fixture(backgroundScope)
        val deps = fx.deps
        deps.registry.addConnection(ProviderKind.OPENAI_COMPAT, "Groq", null, "sk-g", "m1")
        val vm = ModelsViewModel(deps)

        val effects = CopyOnWriteArrayList<ModelsEffect>()
        backgroundScope.launch(Dispatchers.Unconfined) { vm.effects.collect { effects += it } }

        vm.state.test {
            val state = awaitUntil { it.unified.isNotEmpty() }
            val m2 = state.unified.first { it.label == "m2" }
            vm.pick(m2)
            val picked = awaitUntil { it.unified.any { m -> m.label == "m2" && m.selected } }
            assertEquals("m2", picked.unified.first().label)
        }

        awaitUntil("ModelsEffect.Picked") { effects.any { it is ModelsEffect.Picked } }

        val current = deps.modelSelection.current.value
        assertTrue(current is ModelRef.Cloud && current.modelId == "m2")
        // Read through the store: registry.connections is stateIn on the test
        // scheduler and its cached pair can lag the DataStore write.
        val conn = runBlocking { fx.store.providers.first() }.single()
        assertEquals("m2", conn.modelId)
    }

    @Test
    fun `toggleFavorite flips the flag through the registry`() = runTest {
        val deps = deps(backgroundScope)
        deps.registry.addConnection(ProviderKind.OPENAI_COMPAT, "Groq", null, "sk-g", "m1")
        val vm = ModelsViewModel(deps)
        vm.state.test {
            val state = awaitUntil { it.unified.isNotEmpty() }
            val m1 = state.unified.first { it.label == "m1" }
            assertFalse(m1.favorite)
            vm.toggleFavorite(m1)
            val favorited = awaitUntil { it.unified.any { m -> m.label == "m1" && m.favorite } }
            assertTrue(favorited.unified.first { it.label == "m1" }.favorite)
            vm.toggleFavorite(favorited.unified.first { it.label == "m1" })
            val unfavorited = awaitUntil { it.unified.none { m -> m.label == "m1" && m.favorite } }
            assertFalse(unfavorited.unified.first { it.label == "m1" }.favorite)
        }
        val conn = deps.registry.connections.value.single().first
        assertTrue(conn.favoriteModels.isEmpty())
    }

    @Test
    fun `empty registry yields an empty unified list`() = runTest {
        val vm = ModelsViewModel(deps(backgroundScope))
        vm.state.test {
            assertTrue(awaitItem().unified.isEmpty())
            cancelAndIgnoreRemainingEvents()
        }
        assertTrue(vm.state.value.unified.isEmpty())
    }
}
