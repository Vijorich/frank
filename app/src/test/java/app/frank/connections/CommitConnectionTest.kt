package app.frank.connections

import androidx.test.core.app.ApplicationProvider
import app.frank.llm.LlmModel
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CommitConnectionTest {

    companion object {
        @JvmStatic
        @org.junit.BeforeClass
        fun installFakeVault() {
            KeyVault.factory = { ObfuscatedKeyVault(it) }
        }
    }

    private val noNetworkEngine = MockEngine {
        error("commitConnection must not hit the network")
    }

    private fun registryFor(store: ProviderStore): ConnectionRegistry =
        ConnectionRegistry(
            store,
            KeyVault(ApplicationProvider.getApplicationContext()),
            ConnectionValidator(HttpClient(noNetworkEngine) {
                install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
            }),
            CoroutineScope(Dispatchers.Unconfined),
        )

    private val status = ConnectionStatus.Connected(
        listOf(LlmModel("m1"), LlmModel("m2"), LlmModel("fav-1")),
    )

    @Test
    fun `commitConnection persists without validating`() = runTest {
        val store = ProviderStore(
            ApplicationProvider.getApplicationContext(),
            "providers_commit_${System.nanoTime()}"
        )
        val registry = registryFor(store)

        val id = registry.commitConnection(
            status = status,
            kind = ProviderKind.OPENAI_COMPAT,
            name = "Groq",
            baseUrlOverride = null,
            apiKey = "sk-g",
            modelId = "m1",
            favoriteModels = setOf("fav-1"),
        )

        val list = store.providers.first()
        val conn = list.first { it.id == id }
        assertEquals("m1", conn.modelId)
        assertEquals(setOf("fav-1"), conn.favoriteModels)

        val pair = registry.connections.value.first { (c, _) -> c.id == id }
        assertEquals(status, pair.second)
    }

    @Test
    fun `commitConnection drops favorites not present in the fetched model list`() = runTest {
        val store = ProviderStore(
            ApplicationProvider.getApplicationContext(),
            "providers_commit_fav_${System.nanoTime()}"
        )
        val registry = registryFor(store)

        val id = registry.commitConnection(
            status = status,
            kind = ProviderKind.OPENAI_COMPAT,
            name = "Groq",
            baseUrlOverride = null,
            apiKey = "sk-g",
            modelId = null,
            favoriteModels = setOf("ghost-model", "m2"),
        )

        val conn = store.providers.first().first { it.id == id }
        assertEquals(setOf("m2"), conn.favoriteModels)
    }

    @Test
    fun `validate does not persist`() = runTest {
        val store = ProviderStore(
            ApplicationProvider.getApplicationContext(),
            "providers_validate_${System.nanoTime()}"
        )
        val engine = MockEngine {
            respond(
                """{"data":[{"id":"m1"}]}""",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val registry = ConnectionRegistry(
            store,
            KeyVault(ApplicationProvider.getApplicationContext()),
            ConnectionValidator(HttpClient(engine) {
                install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
            }),
            CoroutineScope(Dispatchers.Unconfined),
        )

        val s = registry.validate(ProviderKind.OPENAI_COMPAT, null, "sk")
        assertTrue(s is ConnectionStatus.Connected)
        assertTrue(store.providers.first().isEmpty())
    }
}
