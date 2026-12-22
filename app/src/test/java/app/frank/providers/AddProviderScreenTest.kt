package app.frank.providers

import android.content.Context
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.awaitUntil
import app.frank.connections.ConnectionRegistry
import app.frank.connections.ConnectionStatus
import app.frank.connections.ConnectionValidator
import app.frank.connections.ObfuscatedKeyVault
import app.frank.connections.ProviderKind
import app.frank.connections.ProviderStore
import app.frank.llm.LlmModel
import app.frank.models.ModelSelection
import app.frank.ui.FrankTheme
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class AddProviderScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private val okEngine = MockEngine {
        respond(
            """{"data":[{"id":"m1"},{"id":"m2"}]}""",
            HttpStatusCode.OK,
            headersOf(HttpHeaders.ContentType, "application/json"),
        )
    }
    private val badEngine = MockEngine { respondError(HttpStatusCode.Unauthorized) }

    private fun store() = ProviderStore(ctx, "add_provider_screen_${System.nanoTime()}")

    private fun registry(engine: MockEngine, store: ProviderStore) = ConnectionRegistry(
        store,
        ObfuscatedKeyVault(ctx),
        ConnectionValidator(HttpClient(engine) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }),
        CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
    )

    private fun setScreen(
        engine: MockEngine,
        store: ProviderStore,
        onBack: () -> Unit = {},
    ): ModelSelection {
        val selection = ModelSelection(ctx)
        rule.setContent {
            AddProviderScreen(
                onBack = onBack,
                deps = ProvidersScreenDeps(registry(engine, store), selection),
            )
        }
        rule.waitUntil(5_000) {
            rule.onAllNodesWithTag("add_provider_connect").fetchSemanticsNodes().isNotEmpty()
        }
        return selection
    }

    @Test
    fun `connect stays disabled until the api key is filled`() {
        setScreen(okEngine, store())
        rule.onNodeWithTag("add_provider_name").assertExists()
        rule.onNodeWithTag("add_provider_base_url").assertExists()
        rule.onNodeWithTag("add_provider_api_key").assertExists()
        rule.onNodeWithTag("add_provider_kind").assertExists()

        rule.onNodeWithTag("add_provider_connect").assertIsNotEnabled()
        rule.onNodeWithTag("add_provider_api_key").performTextInput("sk-key")
        rule.onNodeWithTag("add_provider_connect").assertIsEnabled()
    }

    @Test
    fun `required fields are marked with an asterisk and the optional name is not`() {
        setScreen(okEngine, store())
        rule.onNodeWithText("Base URL*").assertExists()
        rule.onNodeWithText("API key*").assertExists()
        rule.onNodeWithText("Connection name").assertExists()
        rule.onNodeWithText("Connection name*").assertDoesNotExist()
    }

    @Test
    fun `the kind menu swaps the provider type and the default base url`() {
        setScreen(okEngine, store())
        rule.onNodeWithTag("add_provider_kind").performClick()
        rule.onNodeWithText("Anthropic").performClick()
        rule.waitUntil(5_000) {
            rule.onAllNodesWithTag("add_provider_base_url")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        rule.onNodeWithTag("add_provider_base_url")
            .assertTextContains("https://api.anthropic.com/v1/", substring = true)
    }

    @Test
    fun `a manually entered loopback url enables a keyless connect`() {
        val store = store()
        setScreen(okEngine, store)
        rule.onNodeWithTag("add_provider_base_url").performTextClearance()
        rule.onNodeWithTag("add_provider_base_url")
            .performTextInput("http://127.0.0.1:11434/v1")

        rule.onNodeWithText("API key*").assertDoesNotExist()
        rule.onNodeWithText("A server on this device needs no API key").assertExists()
        rule.onNodeWithTag("add_provider_connect").assertIsEnabled()
    }

    @Test
    fun `the preset menu lists only the curated providers and a pick names the connection`() {
        val store = store()
        var backCalls = 0
        setScreen(okEngine, store, onBack = { backCalls++ })

        rule.onNodeWithTag("add_provider_kind").performClick()
        rule.onNodeWithText("OpenRouter").assertExists()
        rule.onNodeWithText("DeepSeek").assertExists()
        rule.onNodeWithText("Groq").assertDoesNotExist()
        rule.onNodeWithText("Ollama (on this device)").assertDoesNotExist()
        rule.onNodeWithText("Mistral").assertDoesNotExist()
        rule.onNodeWithText("Together").assertDoesNotExist()
        rule.onNodeWithText("LM Studio (on this device)").assertDoesNotExist()
        rule.onNodeWithText("DeepSeek").performClick()

        rule.onNodeWithTag("add_provider_base_url")
            .assertTextContains("https://api.deepseek.com", substring = true)
        rule.onNodeWithTag("add_provider_kind").assertContentDescriptionEquals("AI: DeepSeek")

        // A blank name saves under the preset's friendly label.
        rule.onNodeWithTag("add_provider_api_key").performTextInput("sk-key")
        rule.onNodeWithTag("add_provider_connect").performClick()
        rule.awaitUntil("model picker") {
            rule.onAllNodesWithTag("connect_skip_model").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("connect_skip_model").performClick()
        rule.awaitUntil("connection committed") { backCalls == 1 }
        val conn = runBlocking { store.providers.first() }.single()
        assertEquals("DeepSeek", conn.displayName)
        assertEquals(ProviderKind.OPENAI_COMPAT, conn.kind)
        assertEquals("https://api.deepseek.com", conn.baseUrlOverride)
    }

    @Test
    fun `long pressing the kind field opens the kind menu`() {
        setScreen(okEngine, store())
        rule.onNodeWithTag("add_provider_kind").performTouchInput { longClick() }
        rule.onNodeWithText("Anthropic").assertExists()
    }

    @Test
    fun `returning from the model picker does not resurrect the kind menu`() {
        var state by mutableStateOf(AddProviderUiState())
        val snackbar = SnackbarHostState()
        rule.setContent {
            FrankTheme {
                AddProviderContent(
                    state = state,
                    snackbarHostState = remember { snackbar },
                    onNavigateUp = { state = state.copy(validated = null) },
                )
            }
        }

        rule.onNodeWithTag("add_provider_kind").performClick()
        rule.onNodeWithText("Anthropic").assertExists()

        rule.runOnIdle {
            state = state.copy(
                validated = ConnectionStatus.Connected(listOf(LlmModel("m1"))),
            )
        }
        rule.awaitUntil("model picker") {
            rule.onAllNodesWithTag("connect_model_m1").fetchSemanticsNodes().isNotEmpty()
        }

        rule.onNodeWithContentDescription("Back").performClick()
        rule.awaitUntil("form is back") {
            rule.onAllNodesWithTag("add_provider_kind").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onAllNodesWithText("Anthropic").assertCountEquals(0)
    }

    @Test
    fun `a failed validation shows the status snackbar and keeps the form`() {
        val store = store()
        setScreen(badEngine, store)
        rule.onNodeWithTag("add_provider_api_key").performTextInput("sk-key")
        rule.onNodeWithTag("add_provider_connect").performClick()
        rule.awaitUntil("compose condition") {
            rule.onAllNodesWithText("HTTP 401").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("add_provider_connect").assertExists()
        assertTrue(runBlocking { store.providers.first() }.isEmpty())
    }

    @Test
    fun `the happy path validates, picks a model, commits and navigates back`() {
        val store = store()
        var backCalls = 0
        val selection = setScreen(okEngine, store, onBack = { backCalls++ })

        rule.onNodeWithTag("add_provider_name").performTextInput("Groq")
        rule.onNodeWithTag("add_provider_api_key").performTextInput("sk-key")
        rule.onNodeWithTag("add_provider_connect").performClick()

        rule.awaitUntil("compose condition") {
            rule.onAllNodesWithTag("connect_model_m1").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("connect_model_m1").performClick()
        rule.onNodeWithTag("connect_fav_m2").performClick()
        rule.onNodeWithTag("connect_confirm").performClick()

        rule.awaitUntil("compose condition") { backCalls == 1 }
        val conn = runBlocking { store.providers.first() }.single()
        assertEquals("Groq", conn.displayName)
        assertEquals("m1", conn.modelId)
        assertEquals(setOf("m2"), conn.favoriteModels)
        assertTrue(selection.current.value is app.frank.models.ModelRef.Cloud)
    }

    @Test
    fun `skipping the model commits without one and navigates back`() {
        val store = store()
        var backCalls = 0
        setScreen(okEngine, store, onBack = { backCalls++ })

        rule.onNodeWithTag("add_provider_api_key").performTextInput("sk-key")
        rule.onNodeWithTag("add_provider_connect").performClick()
        rule.awaitUntil("compose condition") {
            rule.onAllNodesWithTag("connect_skip_model").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("connect_skip_model").performClick()

        rule.awaitUntil("compose condition") { backCalls == 1 }
        val conn = runBlocking { store.providers.first() }.single()
        // Blank name falls back to the selected preset's friendly label.
        assertEquals("OpenAI", conn.displayName)
        assertEquals(null, conn.modelId)
    }

    /**
     * The commit path hops through real IO dispatchers (vault, DataStore); the
     * compose clock pumping in [createComposeRule.waitUntil] can starve those
     * completions, so give the main looper real idle time between checks.
     */

    @Test
    fun `the model picker replaces the form with a directional transition`() {
        var state by mutableStateOf(AddProviderUiState())
        rule.setContent {
            FrankTheme {
                AddProviderContent(
                    state = state,
                    snackbarHostState = SnackbarHostState(),
                )
            }
        }
        rule.waitForIdle()
        val formLeft = rule.onNodeWithTag("add_provider_kind").fetchSemanticsNode().boundsInRoot.left
        val pickerSettledLeft: Float
        val pickerMidLeft: Float
        val formMidLeft: Float

        rule.mainClock.autoAdvance = false
        try {
            rule.runOnIdle {
                state = state.copy(
                    validated = ConnectionStatus.Connected(
                        listOf(LlmModel("m1"), LlmModel("m2")),
                    ),
                )
            }
            val formLefts = mutableListOf<Float>()
            val pickerLefts = mutableListOf<Float>()
            repeat(30) {
                rule.mainClock.advanceTimeByFrame()
                rule.waitForIdle()
                rule.onAllNodesWithTag("add_provider_kind").fetchSemanticsNodes().firstOrNull()
                    ?.let { formLefts.add(it.boundsInRoot.left) }
                rule.onAllNodesWithTag("connect_model_search").fetchSemanticsNodes().firstOrNull()
                    ?.let { pickerLefts.add(it.boundsInRoot.left) }
            }
            assertTrue(
                "the picker must be composed during the transition",
                pickerLefts.isNotEmpty(),
            )
            pickerSettledLeft = pickerLefts.last()
            pickerMidLeft = pickerLefts.max()
            formMidLeft = formLefts.min()

            assertTrue(
                "the outgoing form must move toward the start (settled=$formLeft mid=$formMidLeft)",
                formMidLeft < formLeft - 1f,
            )
            assertTrue(
                "the incoming picker must come from the end " +
                    "(mid=$pickerMidLeft settled=$pickerSettledLeft)",
                pickerMidLeft > pickerSettledLeft + 1f,
            )
            assertEquals(1, rule.onAllNodesWithTag("connect_model_search").fetchSemanticsNodes().size)

            // Picking a model updates the same content; it must not replay the
            // picker's entrance.
            rule.runOnIdle { state = state.copy(pickedModel = "m1") }
            rule.mainClock.advanceTimeByFrame()
            assertEquals(1, rule.onAllNodesWithTag("connect_model_search").fetchSemanticsNodes().size)

            // Dismissing reverses the direction: the form re-enters from the start.
            rule.runOnIdle { state = state.copy(validated = null) }
            val backFormLefts = mutableListOf<Float>()
            val leavingPickerLefts = mutableListOf<Float>()
            repeat(30) {
                rule.mainClock.advanceTimeByFrame()
                rule.waitForIdle()
                rule.onAllNodesWithTag("add_provider_kind").fetchSemanticsNodes().firstOrNull()
                    ?.let { backFormLefts.add(it.boundsInRoot.left) }
                rule.onAllNodesWithTag("connect_model_search").fetchSemanticsNodes().firstOrNull()
                    ?.let { leavingPickerLefts.add(it.boundsInRoot.left) }
            }
            assertTrue(
                "back must bring the form in from the start " +
                    "(settled=$formLeft mid=${backFormLefts.min()})",
                backFormLefts.min() < formLeft - 1f,
            )
            assertTrue(
                "the outgoing picker must leave toward the end " +
                    "(mid=${leavingPickerLefts.max()} settled=$pickerSettledLeft)",
                leavingPickerLefts.max() > pickerSettledLeft + 1f,
            )
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }
}
