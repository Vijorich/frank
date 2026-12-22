package app.frank.chat

import android.content.Context
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.awaitText
import app.frank.awaitUntil
import app.frank.chatvm.ChatSettings
import app.frank.connections.ConnectionRegistry
import app.frank.connections.ConnectionStatus
import app.frank.connections.ConnectionValidator
import app.frank.connections.ObfuscatedKeyVault
import app.frank.connections.ProviderKind
import app.frank.connections.ProviderStore
import app.frank.context.ContextSettings
import app.frank.context.TokenCounter
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.llm.LlmModel
import app.frank.models.ModelRef
import app.frank.models.ModelSelection
import app.frank.personas.PersonaRepository
import app.frank.ui.FrankTheme
import app.frank.settings.ThemeMode
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ContextInfoSheetUiTest {

    @get:Rule
    val rule = createComposeRule()

    private fun seededRegistry(ctx: Context, modelId: String): Pair<ConnectionRegistry, String> {
        val registry = ConnectionRegistry(
            ProviderStore(ctx, "providers_cis_${System.nanoTime()}"),
            ObfuscatedKeyVault(ctx),
            ConnectionValidator(),
            CoroutineScope(Dispatchers.Unconfined + Job()),
        )
        val connId = kotlinx.coroutines.runBlocking {
            registry.commitConnection(
                status = ConnectionStatus.Connected(listOf(LlmModel(modelId, context = 8192))),
                kind = ProviderKind.OPENAI_COMPAT,
                name = "Seeded",
                baseUrlOverride = null,
                apiKey = "k",
                modelId = modelId,
            )
        }
        return registry to connId
    }

    private fun deps(
        model: ModelRef? = null,
        contextSettings: ContextSettings? = null,
        chatSettings: ChatSettings? = null,
        personaRepo: PersonaRepository? = null,
        registry: ConnectionRegistry? = null,
    ): ContextInfoSheetDeps {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        return ContextInfoSheetDeps(
            runtime = testChatRuntime(
                ctx = ctx,
                registry = registry ?: testRegistry(ctx),
                personaRepo = personaRepo
                    ?: PersonaRepository(TestStores.personas(TestDb.inMemory())),
                chatSettings = chatSettings ?: ChatSettings(ctx),
                contextSettings = contextSettings ?: ContextSettings(ctx),
                modelSelection = ModelSelection(ctx).apply { if (model != null) set(model) },
            ),
        )
    }

    private fun sheet(
        deps: ContextInfoSheetDeps,
        messages: List<StoredMessage> = listOf(StoredMessage(role = "user", text = "hello")),
    ) {
        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                ContextInfoSheet(messages = messages.toImmutableList(), onDismiss = {}, deps = deps)
            }
        }
    }

    @Test
    fun `pending computation shows loading instead of false zero counts`() {
        val dispatcher = StandardTestDispatcher()
        sheet(deps().copy(usageDispatcher = dispatcher))

        rule.onNodeWithText("Calculating context usage").assertIsDisplayed()
        rule.onNodeWithContentDescription("Calculating context usage").assertExists()
        rule.onNodeWithTag("contextInfoUsage").assertDoesNotExist()
        rule.onNodeWithTag("contextRowUser").assertDoesNotExist()
        rule.onNodeWithTag("contextRowPersona").assertDoesNotExist()

        dispatcher.scheduler.advanceUntilIdle()
        rule.waitForIdle()

        val expected = TokenCounter.approximate().count("hello")
        rule.onNodeWithTag("contextRowUserTokens")
            .assert(hasText("$expected token", substring = true))
        rule.onNodeWithTag("contextInfoUsage").assertExists()
        rule.onNodeWithText("Calculating context usage").assertDoesNotExist()
    }

    @Test
    fun `budget known shows progress and percent`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val (registry, connId) = seededRegistry(ctx, "test-model")
        sheet(deps(model = ModelRef.Cloud(connId, "test-model"), registry = registry))
        // The usage block is computed off the main thread (see usageDispatcher).
        rule.awaitText("Context budget: 1024 tokens")
        rule.onNodeWithTag("contextInfoProgress").assertExists()
        rule.awaitUntil("Estimated row") {
            rule.onAllNodesWithText("Estimated:", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `budget unknown shows unknown and hides percent`() {
        sheet(deps())
        rule.awaitText("Context budget: unknown")
        rule.onNodeWithTag("contextInfoProgress").assertDoesNotExist()
        rule.awaitUntil("Total row") {
            rule.onAllNodesWithText("Total:", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Estimated:", substring = true).assertDoesNotExist()
    }

    @Test
    fun `disabled block row shows disabled marker`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val settings = ContextSettings(ctx).apply { setSystemDataContextEnabled(false) }
        sheet(deps(contextSettings = settings))
        rule.awaitText("System data (disabled)")
    }

    @Test
    fun `tool definition row appears`() {
        sheet(deps())
        // The account is computed off the main thread (the tool list is serialized
        // there too), so wait for the row instead of asserting on the first idle frame.
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("contextRowToolDefs").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Tool definitions").assertExists()
    }

    @Test
    fun `approximate marker for unknown model`() {
        sheet(deps(model = ModelRef.Cloud("missing-provider", "gemma")))
        // The account is computed off the main thread; wait for the row to land.
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("contextRowPersonaTokens").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("contextRowPersonaTokens").assertExists()
        rule.onNodeWithTag("contextRowPersonaTokens").assert(hasText("≈", substring = true))
    }

    @Test
    fun `token rows show numbers`() {
        sheet(deps(model = ModelRef.Cloud("missing-provider", "gemma")))
        val expected = TokenCounter.approximate().count("hello")
        // The account is computed off the main thread (the tool list is serialized there
        // too), so wait for the row instead of asserting on the first idle frame.
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("contextRowUserTokens").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("contextRowUserTokens")
            .assert(hasText("$expected token", substring = true))
    }
}
