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
import app.frank.connections.ProviderChoice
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Turbine coverage for [AddProviderViewModel]; same MockEngine registry harness
 * as [ProvidersViewModelsTest].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class AddProviderViewModelTest {

    private val main = UnconfinedTestDispatcher()
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private val okEngine = MockEngine {
        respond(
            """{"data":[{"id":"m1"},{"id":"m2"}]}""",
            HttpStatusCode.OK,
            headersOf(HttpHeaders.ContentType, "application/json"),
        )
    }
    private val emptyModelsEngine = MockEngine {
        respond(
            """{"data":[]}""",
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


    private fun store() = ProviderStore(ctx, "add_provider_vm_${System.nanoTime()}")

    private fun registry(
        engine: MockEngine,
        store: ProviderStore,
        scope: CoroutineScope,
        vault: KeyVault = ObfuscatedKeyVault(ctx),
    ) = ConnectionRegistry(store, vault, ConnectionValidator(HttpClient(engine) {
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
    }), scope)

    private fun vm(registry: ConnectionRegistry, selection: ModelSelection = ModelSelection(ctx)) =
        AddProviderViewModel(ProvidersScreenDeps(registry, selection))

    /**
     * Suspending wait for work that hops to Dispatchers.IO and back to the test
     * Main dispatcher. The plain [app.frank.awaitUntil] sleeps the test thread and
     * can starve that resumption under load; polling on Dispatchers.Default keeps
     * the test coroutine suspended so runTest can pump the dispatcher.
     */
    private suspend fun awaitCondition(
        label: String,
        timeoutMs: Long = 15_000,
        cond: () -> Boolean,
    ) {
        try {
            withContext(Dispatchers.Default) {
                withTimeout(timeoutMs) {
                    while (!cond()) delay(10)
                }
            }
        } catch (e: TimeoutCancellationException) {
            throw AssertionError("awaitCondition('$label') timed out after ${timeoutMs}ms")
        }
    }

    @Test
    fun `initial state carries the openai defaults and an empty form`() = runTest {
        val vm = vm(registry(okEngine, store(), backgroundScope))
        vm.state.test {
            val s = awaitItem()
            assertEquals(ProviderKind.OPENAI_COMPAT, s.kind)
            assertEquals("https://api.openai.com/v1", s.baseUrl)
            assertEquals("", s.name)
            assertEquals("", s.apiKey)
            assertFalse(s.connecting)
            assertNull(s.validated)
            assertFalse(s.pickingModel)
        }
    }

    @Test
    fun `switching kind swaps the untouched base url but keeps an edited one`() = runTest {
        val vm = vm(registry(okEngine, store(), backgroundScope))
        vm.state.test {
            awaitItem()
            vm.setChoice(ProviderChoice(ProviderKind.ANTHROPIC_COMPAT))
            assertEquals(
                "https://api.anthropic.com/v1/",
                awaitUntil { it.kind == ProviderKind.ANTHROPIC_COMPAT }.baseUrl,
            )
            vm.setBaseUrl("https://custom.example.com/v1")
            vm.setChoice(ProviderChoice(ProviderKind.OPENAI_COMPAT))
            val back = awaitUntil { it.kind == ProviderKind.OPENAI_COMPAT }
            assertEquals("https://custom.example.com/v1", back.baseUrl)
        }
    }

    @Test
    fun `picking a vendor preset fills both kind and url`() = runTest {
        val vm = vm(registry(okEngine, store(), backgroundScope))
        vm.state.test {
            awaitItem()
            vm.setChoice(ProviderChoice(ProviderKind.OPENAI_COMPAT, "https://api.deepseek.com"))
            val preset = awaitUntil { it.baseUrl == "https://api.deepseek.com" }
            assertEquals(ProviderKind.OPENAI_COMPAT, preset.kind)
            // A preset overwrites even a previously edited URL: it is an explicit endpoint pick.
            vm.setBaseUrl("https://custom.example.com/v1")
            vm.setChoice(ProviderChoice(ProviderKind.GEMINI_COMPAT, "https://generativelanguage.googleapis.com/v1beta"))
            val gemini = awaitUntil { it.kind == ProviderKind.GEMINI_COMPAT }
            assertEquals("https://generativelanguage.googleapis.com/v1beta", gemini.baseUrl)
        }
    }

    @Test
    fun `connect with models enters the picker step and confirm commits and selects`() = runTest {
        val store = store()
        val registry = registry(okEngine, store, backgroundScope)
        val selection = ModelSelection(ctx)
        val vm = vm(registry, selection)
        vm.setName("Groq")
        vm.setApiKey("sk-key")

        val effects = CopyOnWriteArrayList<AddProviderEffect>()
        backgroundScope.launch(Dispatchers.Unconfined) { vm.effects.collect { effects += it } }

        vm.state.test {
            awaitItem()
            vm.connect("OpenAI-compatible")
            val picked = awaitUntil { it.validated != null }
            assertFalse(picked.connecting)
            assertEquals(listOf("m1", "m2"), picked.validated?.modelIds)

            vm.pickModel("m1")
            awaitUntil { it.pickedModel == "m1" }
            vm.toggleFavorite("m2")
            awaitUntil { it.favorites == setOf("m2") }
            vm.confirmModel()
        }

        awaitCondition("AddProviderEffect.Done") { effects.any { it is AddProviderEffect.Done } }

        val conn = store.providers.first().single()
        assertEquals("Groq", conn.displayName)
        assertEquals("m1", conn.modelId)
        assertEquals(setOf("m2"), conn.favoriteModels)
        val ref = selection.current.value
        assertTrue(ref is ModelRef.Cloud && ref.modelId == "m1")
    }

    @Test
    fun `blank name falls back to the localized kind label`() = runTest {
        val store = store()
        val registry = registry(emptyModelsEngine, store, backgroundScope)
        val vm = vm(registry)
        vm.setApiKey("sk-key")

        val effects = CopyOnWriteArrayList<AddProviderEffect>()
        backgroundScope.launch(Dispatchers.Unconfined) { vm.effects.collect { effects += it } }

        vm.connect("Anthropic-compatible")

        awaitCondition("AddProviderEffect.Done") { effects.any { it is AddProviderEffect.Done } }
        val conn = store.providers.first().single()
        assertEquals("Anthropic-compatible", conn.displayName)
        assertNull(conn.modelId)
        // No models in the response: committed straight away, picker never shown.
        assertNull(vm.state.value.validated)
    }

    @Test
    fun `model-less commit uses the snapshot from delayed validation`() = runTest {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val engine = MockEngine {
            started.complete(Unit)
            release.await()
            respond(
                """{"data":[]}""",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val store = store()
        val vault = ObfuscatedKeyVault(ctx)
        val registry = registry(engine, store, backgroundScope, vault)
        val vm = vm(registry)
        vm.setChoice(
            ProviderChoice(
                ProviderKind.ANTHROPIC_COMPAT,
                " https://validated.example.com/v1 ",
            )
        )
        vm.setName(" Validated name ")
        vm.setApiKey(" validated-key ")

        vm.connect("Anthropic-compatible")
        started.await()
        vm.setChoice(
            ProviderChoice(ProviderKind.GEMINI_COMPAT, "https://mutated.example.com/v1")
        )
        vm.setName("Mutated name")
        vm.setApiKey("mutated-key")
        release.complete(Unit)

        withContext(Dispatchers.Default) { withTimeout(15_000) { store.providers.first { it.isNotEmpty() } } }
        val conn = store.providers.first().single()
        assertEquals(ProviderKind.ANTHROPIC_COMPAT, conn.kind)
        assertEquals("Validated name", conn.displayName)
        assertEquals("https://validated.example.com/v1", conn.baseUrlOverride)
        assertEquals("validated-key", vault.get(conn.id))
    }

    @Test
    fun `model commit uses the snapshot from delayed validation`() = runTest {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val engine = MockEngine {
            started.complete(Unit)
            release.await()
            respond(
                """{"data":[{"id":"m1"}]}""",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val store = store()
        val vault = ObfuscatedKeyVault(ctx)
        val registry = registry(engine, store, backgroundScope, vault)
        val vm = vm(registry)
        vm.setChoice(
            ProviderChoice(ProviderKind.OPENAI_COMPAT, " https://validated.example.com/v1 ")
        )
        vm.setName(" Validated name ")
        vm.setApiKey(" validated-key ")

        vm.connect("OpenAI-compatible")
        started.await()
        vm.setChoice(
            ProviderChoice(ProviderKind.ANTHROPIC_COMPAT, "https://mutated.example.com/v1")
        )
        vm.setName("Mutated name")
        vm.setApiKey("mutated-key")
        release.complete(Unit)
        awaitCondition("validated connection") { vm.state.value.validated != null }

        // Settings confirms explicitly; onboarding picks and confirms on the first model tap.
        vm.pickModel("m1")
        vm.confirmModel()

        withContext(Dispatchers.Default) { withTimeout(15_000) { store.providers.first { it.isNotEmpty() } } }
        val conn = store.providers.first().single()
        assertEquals(ProviderKind.OPENAI_COMPAT, conn.kind)
        assertEquals("Validated name", conn.displayName)
        assertEquals("https://validated.example.com/v1", conn.baseUrlOverride)
        assertEquals("validated-key", vault.get(conn.id))
        assertEquals("m1", conn.modelId)
    }

    @Test
    fun `failed validation reports the status and stays on the form`() = runTest {
        val registry = registry(badEngine, store(), backgroundScope)
        val vm = vm(registry)
        vm.setApiKey("sk-key")

        val effects = CopyOnWriteArrayList<AddProviderEffect>()
        backgroundScope.launch(Dispatchers.Unconfined) { vm.effects.collect { effects += it } }

        vm.state.test {
            awaitItem()
            vm.connect("OpenAI-compatible")
            val idle =
                awaitUntil { !it.connecting && it.validated == null && it.apiKey.isNotEmpty() }
            assertNull(idle.validated)
        }

        awaitCondition("AddProviderEffect.ShowStatus") { effects.any { it is AddProviderEffect.ShowStatus } }
        val shown = effects.filterIsInstance<AddProviderEffect.ShowStatus>().single()
        assertEquals(401, (shown.status as ConnectionStatus.HttpError).code)
    }

    @Test
    fun `an unreachable endpoint reports the network error status`() = runTest {
        // ConnectionValidator maps a throwing transport to NetworkError, so the
        // VM surfaces it as ShowStatus, not ConnectFailed.
        val boomEngine = MockEngine { error("network down") }
        val registry = registry(boomEngine, store(), backgroundScope)
        val vm = vm(registry)
        vm.setApiKey("sk-key")

        val effects = CopyOnWriteArrayList<AddProviderEffect>()
        backgroundScope.launch(Dispatchers.Unconfined) { vm.effects.collect { effects += it } }

        vm.connect("OpenAI-compatible")

        awaitCondition("AddProviderEffect.ShowStatus") { effects.any { it is AddProviderEffect.ShowStatus } }
        val shown = effects.filterIsInstance<AddProviderEffect.ShowStatus>().single()
        assertTrue(shown.status is ConnectionStatus.NetworkError)
        assertFalse(vm.state.value.connecting)
    }

    @Test
    fun `skip model commits without a model id and keeps favorites`() = runTest {
        val store = store()
        val registry = registry(okEngine, store, backgroundScope)
        val vm = vm(registry)
        vm.setApiKey("sk-key")

        val effects = CopyOnWriteArrayList<AddProviderEffect>()
        backgroundScope.launch(Dispatchers.Unconfined) { vm.effects.collect { effects += it } }

        vm.state.test {
            awaitItem()
            vm.connect("OpenAI-compatible")
            awaitUntil { it.validated != null }
            vm.toggleFavorite("m1")
            awaitUntil { it.favorites == setOf("m1") }
            vm.skipModel()
        }

        awaitCondition("AddProviderEffect.Done") { effects.any { it is AddProviderEffect.Done } }
        val conn = store.providers.first().single()
        assertNull(conn.modelId)
        assertEquals(setOf("m1"), conn.favoriteModels)
    }

    @Test
    fun `dismiss picker returns to the form keeping the entered fields`() = runTest {
        val registry = registry(okEngine, store(), backgroundScope)
        val vm = vm(registry)
        vm.setName("Groq")
        vm.setApiKey("sk-key")
        vm.state.test {
            awaitItem()
            vm.connect("OpenAI-compatible")
            awaitUntil { it.validated != null }
            vm.dismissPicker()
            val form = awaitUntil { it.validated == null }
            assertEquals("Groq", form.name)
            assertEquals("sk-key", form.apiKey)
        }
    }

    @Test
    fun `a loopback endpoint connects without an api key`() = runTest {
        val store = store()
        val vault = ObfuscatedKeyVault(ctx)
        val vm = vm(registry(okEngine, store, backgroundScope, vault))
        vm.setChoice(ProviderChoice(ProviderKind.OPENAI_COMPAT, "http://127.0.0.1:11434/v1"))
        vm.setName("Local server")
        val effects = CopyOnWriteArrayList<AddProviderEffect>()
        backgroundScope.launch(Dispatchers.Unconfined) { vm.effects.collect { effects += it } }
        // No setApiKey call: the key stays blank - the device's own server needs none.
        vm.connect("OpenAI-compatible")
        awaitCondition("validated") { vm.state.value.validated != null }
        assertFalse(vm.state.value.connecting)
        assertEquals(listOf("m1", "m2"), vm.state.value.validated?.modelIds)
        vm.skipModel()
        awaitCondition("AddProviderEffect.Done") { effects.any { it is AddProviderEffect.Done } }
        val conn = store.providers.first().single()
        assertEquals("Local server", conn.displayName)
        assertEquals("http://127.0.0.1:11434/v1", conn.baseUrlOverride)
        assertEquals("", vault.get(conn.id))
    }
}
