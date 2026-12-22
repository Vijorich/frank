package app.frank.providers

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import app.frank.awaitTag
import app.frank.awaitUntil
import app.frank.connections.ConnectionRegistry
import app.frank.connections.ConnectionStatus
import app.frank.connections.ConnectionValidator
import app.frank.connections.KeyVault
import app.frank.connections.ProviderConnection
import app.frank.connections.ProviderKind
import app.frank.connections.ProviderStore
import app.frank.llm.LlmModel
import app.frank.models.ModelRef
import app.frank.models.ModelSelection
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProviderDetailScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private val scopes = mutableListOf<CoroutineScope>()
    private var lastStore: ProviderStore? = null

    @After
    fun tearDown() {
        scopes.forEach { it.cancel() }
    }

    private fun scope(): CoroutineScope =
        CoroutineScope(Job() + Dispatchers.Unconfined).also { scopes.add(it) }

    private fun registryWith(
        conn: ProviderConnection?,
        status: ConnectionStatus = ConnectionStatus.Disconnected,
    ): ConnectionRegistry {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val store = ProviderStore(ctx, "providers_detail_test_${System.nanoTime()}")
        lastStore = store
        val vault = object : KeyVault {
            override fun put(providerId: String, key: String) = Unit
            override fun get(providerId: String): String = "fake-key"
            override fun delete(providerId: String) = Unit
            override fun has(providerId: String): Boolean = true
            override fun clearAll() = Unit
        }
        val registry = ConnectionRegistry(store, vault, ConnectionValidator(), scope())
        if (conn != null) {
            runBlocking { store.upsert(conn) }
            if (status is ConnectionStatus.Connected) registry.seedStatusForPreview(conn.id, status)
        }
        return registry
    }

    private fun deps(
        registry: ConnectionRegistry,
        selection: ModelSelection = ModelSelection(ApplicationProvider.getApplicationContext()),
    ) = ProvidersScreenDeps(registry, selection)


    private fun storedHiddenModels(id: String): Set<String> =
        runBlocking { lastStore!!.providers.first().first { it.id == id }.hiddenModels }

    @Test
    fun `loading names the connection details being loaded`() {
        rule.setContent {
            MaterialTheme {
                ProviderDetailContent(
                    state = ProviderDetailUiState(),
                    onBack = {},
                    snackbarHostState = androidx.compose.runtime.remember {
                        androidx.compose.material3.SnackbarHostState()
                    },
                    onRefresh = {},
                    onHideAllModels = {},
                    onShowAllModels = {},
                    onToggleModelVisible = { _, _ -> },
                    onRequestDelete = {},
                    onConfirmDelete = {},
                    onRequestReplaceKey = {},
                    onReplaceKey = {},
                    onRequestEdit = {},
                    onUpdateConnection = { _, _, _ -> },
                )
            }
        }

        rule.onNodeWithText("Loading connection details").assertIsDisplayed()
        rule.onNodeWithContentDescription("Loading connection details").assertExists()
    }

    @Test
    fun `unknown id shows not found`() {
        val registry = registryWith(null)
        rule.setContent {
            MaterialTheme {
                ProviderDetailScreen(
                    id = "nope",
                    deps = deps(registry)
                )
            }
        }
        val layouts = mutableListOf<TextLayoutResult>()
        rule.onNodeWithText("Connection not found").assertExists()
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(layouts)
        assertEquals(22.sp, layouts.single().layoutInput.style.fontSize)
    }

    @Test
    fun `disconnected provider shows connect hint and no toggles`() {
        val conn = ProviderConnection(kind = ProviderKind.OPENAI_COMPAT, displayName = "Fake")
        val registry = registryWith(conn)
        rule.setContent {
            MaterialTheme {
                ProviderDetailScreen(
                    id = conn.id,
                    deps = deps(registry)
                )
            }
        }
        rule.onNodeWithText("Connect to see the models this AI offers").assertExists()
        rule.onNodeWithTag("model_visibility_m1").assertDoesNotExist()
    }

    @Test
    fun `connected provider lists models with toggles`() {
        val conn = ProviderConnection(kind = ProviderKind.OPENAI_COMPAT, displayName = "Fake")
        val registry = registryWith(
            conn,
            ConnectionStatus.Connected(listOf(LlmModel("m1"), LlmModel("m2"))),
        )
        rule.setContent {
            MaterialTheme {
                ProviderDetailScreen(
                    id = conn.id,
                    deps = deps(registry)
                )
            }
        }
        rule.awaitTag("model_visibility_m1")
        rule.onNodeWithTag("model_visibility_m1").assertExists()
        rule.onNodeWithTag("model_visibility_m2").assertExists()
    }

    @Test
    fun `toggle off persists hidden model`() {
        val conn = ProviderConnection(kind = ProviderKind.OPENAI_COMPAT, displayName = "Fake")
        val registry = registryWith(conn, ConnectionStatus.Connected(listOf(LlmModel("m1"))))
        rule.setContent {
            MaterialTheme {
                ProviderDetailScreen(
                    id = conn.id,
                    deps = deps(registry)
                )
            }
        }
        rule.awaitTag("model_visibility_m1")
        rule.onNodeWithTag("model_visibility_m1").performScrollTo().performClick()
        rule.awaitUntil("compose condition") { storedHiddenModels(conn.id) == setOf("m1") }
    }

    @Test
    fun `toggling back on restores model`() {
        val conn = ProviderConnection(kind = ProviderKind.OPENAI_COMPAT, displayName = "Fake")
        val registry = registryWith(conn, ConnectionStatus.Connected(listOf(LlmModel("m1"))))
        rule.setContent {
            MaterialTheme {
                ProviderDetailScreen(
                    id = conn.id,
                    deps = deps(registry)
                )
            }
        }
        // Scroll the section header controls into view first: scrolling the toggle itself
        // to the top edge can park it under the app bar, where its tap never lands.
        rule.awaitTag("models_hide_all")
        rule.onNodeWithTag("models_hide_all").performScrollTo()
        rule.awaitTag("model_visibility_m1")
        rule.onNodeWithTag("model_visibility_m1").performScrollTo().performClick()
        rule.awaitUntil("compose condition", timeoutMs = 20_000) {
            storedHiddenModels(conn.id) == setOf("m1")
        }
        // Store-visible is not row-visible: a second click while the row still carries
        // the checked semantics toggles it off AGAIN and the store never reaches the
        // empty set (seen as a 20s awaitUntil timeout in full runs). Wait for the row
        // to recompose to unchecked first.
        rule.awaitUntil("row reflects hidden state") {
            runCatching { rule.onNodeWithTag("model_visibility_m1").assertIsOff() }.isSuccess
        }
        rule.onNodeWithTag("model_visibility_m1").performScrollTo().performClick()
        rule.awaitUntil("compose condition", timeoutMs = 20_000) {
            storedHiddenModels(conn.id).isEmpty()
        }
    }

    @Test
    fun `toggling off active model clears selection`() {
        val conn = ProviderConnection(kind = ProviderKind.OPENAI_COMPAT, displayName = "Fake")
        val registry = registryWith(conn, ConnectionStatus.Connected(listOf(LlmModel("m1"))))
        val selection = ModelSelection(ApplicationProvider.getApplicationContext())
        selection.set(ModelRef.Cloud(conn.id, "m1"))
        rule.setContent {
            MaterialTheme {
                ProviderDetailScreen(
                    id = conn.id,
                    deps = deps(registry, selection)
                )
            }
        }
        rule.awaitTag("model_visibility_m1")
        rule.onNodeWithTag("model_visibility_m1").performScrollTo().performClick()
        rule.awaitUntil("compose condition") { selection.current.value == null }
    }

    @Test
    fun `delete opens confirm dialog`() {
        val conn = ProviderConnection(kind = ProviderKind.OPENAI_COMPAT, displayName = "Fake")
        val registry = registryWith(conn)
        rule.setContent {
            MaterialTheme {
                ProviderDetailScreen(
                    id = conn.id,
                    deps = deps(registry)
                )
            }
        }
        // Destructive actions live behind the top-bar overflow now.
        rule.onNodeWithContentDescription("More").performClick()
        rule.onNodeWithText("Delete connection").performClick()
        rule.onNodeWithText("Delete Fake?").assertExists()
    }

    @Test
    fun `edit dialog saves display name`() {
        val conn = ProviderConnection(kind = ProviderKind.OPENAI_COMPAT, displayName = "Fake")
        val registry = registryWith(conn)
        rule.setContent {
            MaterialTheme {
                ProviderDetailScreen(
                    id = conn.id,
                    deps = deps(registry)
                )
            }
        }
        rule.onNodeWithText("Edit connection").performClick()
        rule.onNodeWithTag("edit_name").performTextClearance()
        rule.onNodeWithTag("edit_name").performTextInput("Renamed")
        rule.onNodeWithText("Save").performClick()
        rule.awaitUntil("compose condition") { storedDisplayName(conn.id) == "Renamed" }
    }

    private fun storedDisplayName(id: String): String =
        runBlocking { lastStore!!.providers.first().first { it.id == id }.displayName }

    @Test
    fun `edit dialog blank name falls back to the provider name`() {
        val conn = ProviderConnection(kind = ProviderKind.OPENAI_COMPAT, displayName = "Fake")
        val registry = registryWith(conn)
        rule.setContent {
            MaterialTheme {
                ProviderDetailScreen(
                    id = conn.id,
                    deps = deps(registry)
                )
            }
        }
        rule.onNodeWithText("Edit connection").performClick()
        rule.onNodeWithTag("edit_name").performTextClearance()
        rule.onNodeWithText("Save").performClick()
        rule.awaitUntil("compose condition") {
            storedDisplayName(conn.id) == "OpenAI"
        }
    }

    @Test
    fun `edit dialog blank name falls back to the matching preset name`() {
        val conn = ProviderConnection(
            kind = ProviderKind.OPENAI_COMPAT,
            displayName = "Fake",
            baseUrlOverride = "https://openrouter.ai/api/v1",
        )
        val registry = registryWith(conn)
        rule.setContent {
            MaterialTheme {
                ProviderDetailScreen(
                    id = conn.id,
                    deps = deps(registry)
                )
            }
        }
        rule.onNodeWithText("Edit connection").performClick()
        rule.onNodeWithTag("edit_name").performTextClearance()
        rule.onNodeWithText("Save").performClick()
        rule.awaitUntil("compose condition") {
            storedDisplayName(conn.id) == "OpenRouter"
        }
    }

    @Test
    fun `edit dialog shows url for every kind`() {
        val conn = ProviderConnection(kind = ProviderKind.OPENAI_COMPAT, displayName = "Preset")
        val registry = registryWith(conn)
        rule.setContent {
            MaterialTheme {
                ProviderDetailScreen(
                    id = conn.id,
                    deps = deps(registry)
                )
            }
        }
        rule.onNodeWithText("Edit connection").performClick()
        rule.onNodeWithTag("edit_url").assertExists()
    }

    @Test
    fun `edit dialog shows url for custom kind`() {
        val conn = ProviderConnection(
            kind = ProviderKind.OPENAI_COMPAT,
            displayName = "Custom",
            baseUrlOverride = "http://127.0.0.1:11434",
        )
        val registry = registryWith(conn)
        rule.setContent {
            MaterialTheme {
                ProviderDetailScreen(
                    id = conn.id,
                    deps = deps(registry)
                )
            }
        }
        rule.onNodeWithText("Edit connection").performClick()
        rule.onNodeWithTag("edit_url").assertExists()
    }

    @Test
    fun `edit dialog rejects invalid url`() {
        val conn = ProviderConnection(
            kind = ProviderKind.OPENAI_COMPAT,
            displayName = "Custom",
            baseUrlOverride = "http://127.0.0.1:11434",
        )
        val registry = registryWith(conn)
        rule.setContent {
            MaterialTheme {
                ProviderDetailScreen(
                    id = conn.id,
                    deps = deps(registry)
                )
            }
        }
        rule.onNodeWithText("Edit connection").performClick()
        rule.onNodeWithTag("edit_url").performTextClearance()
        rule.onNodeWithTag("edit_url").performTextInput("not-a-url")
        rule.onNodeWithText("Save").assertIsNotEnabled()
    }

    @Test
    fun `edit dialog rejects blank url for custom kind`() {
        val conn = ProviderConnection(
            kind = ProviderKind.OPENAI_COMPAT,
            displayName = "Custom",
            baseUrlOverride = "http://127.0.0.1:11434",
        )
        val registry = registryWith(conn)
        rule.setContent {
            MaterialTheme {
                ProviderDetailScreen(
                    id = conn.id,
                    deps = deps(registry)
                )
            }
        }
        rule.onNodeWithText("Edit connection").performClick()
        rule.onNodeWithTag("edit_url").performTextClearance()
        rule.onNodeWithText("Save").assertIsNotEnabled()
    }

    @Test
    fun `edit dialog save keeps connection status`() {
        val conn = ProviderConnection(kind = ProviderKind.OPENAI_COMPAT, displayName = "Fake")
        val status = ConnectionStatus.Connected(listOf(LlmModel("m1")))
        val registry = registryWith(conn, status)
        rule.setContent {
            MaterialTheme {
                ProviderDetailScreen(
                    id = conn.id,
                    deps = deps(registry)
                )
            }
        }
        rule.onNodeWithText("Edit connection").performClick()
        rule.onNodeWithTag("edit_name").performTextClearance()
        rule.onNodeWithTag("edit_name").performTextInput("Renamed")
        rule.onNodeWithText("Save").performClick()
        rule.awaitUntil("compose condition") { storedDisplayName(conn.id) == "Renamed" }
        assertTrue(registry.connections.value.first { it.first.id == conn.id }.second is ConnectionStatus.Connected)
    }

    @Test
    fun `search filters model rows`() {
        val conn = ProviderConnection(kind = ProviderKind.OPENAI_COMPAT, displayName = "Fake")
        val registry =
            registryWith(conn, ConnectionStatus.Connected(listOf(LlmModel("m1"), LlmModel("m2"))))
        rule.setContent {
            MaterialTheme {
                ProviderDetailScreen(
                    id = conn.id,
                    deps = deps(registry)
                )
            }
        }
        rule.awaitTag("provider_model_search")
        rule.onNodeWithTag("provider_model_search").performTextInput("m2")
        rule.awaitTag("model_visibility_m2")
        rule.onNodeWithTag("model_visibility_m2").assertExists()
        rule.onNodeWithTag("model_visibility_m1").assertDoesNotExist()
    }

    @Test
    fun `hide all hides every model`() {
        val conn = ProviderConnection(kind = ProviderKind.OPENAI_COMPAT, displayName = "Fake")
        val registry =
            registryWith(conn, ConnectionStatus.Connected(listOf(LlmModel("m1"), LlmModel("m2"))))
        rule.setContent {
            MaterialTheme {
                ProviderDetailScreen(
                    id = conn.id,
                    deps = deps(registry)
                )
            }
        }
        rule.awaitTag("models_hide_all")
        rule.onNodeWithTag("models_hide_all").performScrollTo().performClick()
        rule.awaitUntil("compose condition") { storedHiddenModels(conn.id) == setOf("m1", "m2") }
    }

    @Test
    fun `show all restores every model`() {
        val conn = ProviderConnection(kind = ProviderKind.OPENAI_COMPAT, displayName = "Fake")
        val registry =
            registryWith(conn, ConnectionStatus.Connected(listOf(LlmModel("m1"), LlmModel("m2"))))
        rule.setContent {
            MaterialTheme {
                ProviderDetailScreen(
                    id = conn.id,
                    deps = deps(registry)
                )
            }
        }
        rule.awaitTag("models_hide_all")
        rule.onNodeWithTag("models_hide_all").performScrollTo().performClick()
        rule.awaitUntil("compose condition") { storedHiddenModels(conn.id) == setOf("m1", "m2") }
        rule.onNodeWithTag("models_show_all").performScrollTo().performClick()
        rule.awaitUntil("compose condition") { storedHiddenModels(conn.id).isEmpty() }
    }

    @Test
    fun `hiding active model shows snackbar`() {
        val conn = ProviderConnection(kind = ProviderKind.OPENAI_COMPAT, displayName = "Fake")
        val registry = registryWith(conn, ConnectionStatus.Connected(listOf(LlmModel("m1"))))
        val selection = ModelSelection(ApplicationProvider.getApplicationContext())
        selection.set(ModelRef.Cloud(conn.id, "m1"))
        rule.setContent {
            MaterialTheme {
                ProviderDetailScreen(
                    id = conn.id,
                    deps = deps(registry, selection)
                )
            }
        }
        rule.awaitTag("model_visibility_m1")
        rule.onNodeWithTag("model_visibility_m1").performScrollTo().performClick()
        rule.awaitUntil("compose condition") { selection.current.value == null }
        rule.onNodeWithText("Active model hidden. Pick a model to continue chatting.")
            .assertExists()
    }

    @Suppress("DEPRECATION") // StateRestorationTester has no v2 counterpart yet.
    @Test
    fun `the replace-key dialog keeps the half-typed key across restoration`() {
        val conn = ProviderConnection(kind = ProviderKind.OPENAI_COMPAT, displayName = "Fake")
        val registry = registryWith(conn, ConnectionStatus.Connected(listOf(LlmModel("m1"))))
        val tester = StateRestorationTester(rule)
        tester.setContent {
            MaterialTheme {
                ProviderDetailScreen(id = conn.id, deps = deps(registry))
            }
        }
        rule.awaitTag("model_visibility_m1")
        rule.onNodeWithText("Replace key").performScrollTo().performClick()
        rule.onNodeWithTag("prov_new_key").performTextInput("sk-half-typed")
        rule.waitForIdle()

        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()

        rule.onNodeWithTag("prov_new_key").assertTextContains("sk-half-typed")
    }

    @Suppress("DEPRECATION") // StateRestorationTester has no v2 counterpart yet.
    @Test
    fun `the edit dialog keeps name and url across restoration`() {
        val conn = ProviderConnection(kind = ProviderKind.OPENAI_COMPAT, displayName = "Fake")
        val registry = registryWith(conn, ConnectionStatus.Connected(listOf(LlmModel("m1"))))
        val tester = StateRestorationTester(rule)
        tester.setContent {
            MaterialTheme {
                ProviderDetailScreen(id = conn.id, deps = deps(registry))
            }
        }
        rule.awaitTag("model_visibility_m1")
        rule.onNodeWithText("Edit connection").performScrollTo().performClick()
        rule.onNodeWithTag("edit_name").performTextClearance()
        rule.onNodeWithTag("edit_name").performTextInput("Renamed")
        rule.waitForIdle()

        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()

        rule.onNodeWithTag("edit_name").assertTextContains("Renamed")
    }

    @Test
    fun `edit dialog stays open with drafts when the save fails`() {
        val conn = ProviderConnection(kind = ProviderKind.OPENAI_COMPAT, displayName = "Fake")
        val registry = registryWith(conn)
        val vm = ProviderDetailViewModel(
            conn.id,
            deps(registry),
            saveEdit = { _, _ -> throw IllegalStateException("disk full") },
        )
        rule.setContent {
            MaterialTheme {
                ProviderDetailScreen(id = conn.id, deps = deps(registry), vm = vm)
            }
        }
        rule.onNodeWithText("Edit connection").performClick()
        rule.onNodeWithTag("edit_name").performTextClearance()
        rule.onNodeWithTag("edit_name").performTextInput("Renamed")
        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()

        // The dialog never closed, so the typed drafts and the failure are both on screen.
        rule.onNodeWithTag("edit_name").assertTextContains("Renamed")
        rule.onNodeWithTag("edit_url").assertExists()
        rule.onNodeWithText("Couldn't save the changes. Try again.").assertExists()
        assertTrue(storedDisplayName(conn.id) == "Fake")
    }

    @Test
    fun `replace key double tap submits once and disables confirm while running`() {
        val conn = ProviderConnection(kind = ProviderKind.OPENAI_COMPAT, displayName = "Fake")
        val registry = registryWith(conn)
        val calls = AtomicInteger()
        val gate = CompletableDeferred<Unit>()
        val vm = ProviderDetailViewModel(
            conn.id,
            deps(registry),
            swapKey = {
                calls.incrementAndGet()
                gate.await()
            },
        )
        rule.setContent {
            MaterialTheme {
                ProviderDetailScreen(id = conn.id, deps = deps(registry), vm = vm)
            }
        }
        rule.onNodeWithText("Replace key").performScrollTo().performClick()
        rule.onNodeWithTag("prov_new_key").performTextInput("sk-new")
        rule.onNodeWithText("Validate & save").performClick()
        rule.awaitUntil("swap started") { calls.get() == 1 }

        rule.onNodeWithText("Validate & save").assertIsNotEnabled()
        rule.onNodeWithText("Validate & save").performClick()
        rule.waitForIdle()
        assertEquals(1, calls.get())

        gate.complete(Unit)
        rule.awaitUntil("dialog closed") {
            runCatching { rule.onNodeWithText("Replace API key").assertDoesNotExist() }.isSuccess
        }
    }

    @Test
    fun `edit dialog keyboard done on the url saves`() {
        val conn = ProviderConnection(kind = ProviderKind.OPENAI_COMPAT, displayName = "Fake")
        val registry = registryWith(conn)
        val saved = mutableListOf<Pair<String, String?>>()
        val vm = ProviderDetailViewModel(
            conn.id,
            deps(registry),
            saveEdit = { name, url -> saved.add(name to url) },
        )
        rule.setContent {
            MaterialTheme {
                ProviderDetailScreen(id = conn.id, deps = deps(registry), vm = vm)
            }
        }
        rule.onNodeWithText("Edit connection").performClick()
        rule.onNodeWithTag("edit_name").performTextClearance()
        rule.onNodeWithTag("edit_name").performTextInput("Renamed")
        // The dialog pre-fills the kind's default URL; clear it so the typed
        // URL replaces rather than appends.
        rule.onNodeWithTag("edit_url").performTextClearance()
        rule.onNodeWithTag("edit_url").performTextInput("https://ok.example.com/v1")
        rule.onNodeWithTag("edit_url").performImeAction()
        rule.awaitUntil("compose condition") { saved.size == 1 }
        assertEquals("Renamed", saved.first().first)
        assertEquals("https://ok.example.com/v1", saved.first().second)
    }

    @Test
    fun `replace key keyboard done submits the key`() {
        val conn = ProviderConnection(kind = ProviderKind.OPENAI_COMPAT, displayName = "Fake")
        val registry = registryWith(conn)
        val calls = AtomicInteger()
        val vm = ProviderDetailViewModel(
            conn.id,
            deps(registry),
            swapKey = { calls.incrementAndGet() },
        )
        rule.setContent {
            MaterialTheme {
                ProviderDetailScreen(id = conn.id, deps = deps(registry), vm = vm)
            }
        }
        rule.onNodeWithText("Replace key").performScrollTo().performClick()
        rule.onNodeWithTag("prov_new_key").performTextInput("sk-new")
        rule.onNodeWithTag("prov_new_key").performImeAction()
        rule.awaitUntil("swap submitted") { calls.get() == 1 }
    }
}
