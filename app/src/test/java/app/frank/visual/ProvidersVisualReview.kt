package app.frank.visual

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import app.frank.connections.ConnectionStatus
import app.frank.connections.ProviderConnection
import app.frank.connections.ProviderKind
import app.frank.llm.LlmModel
import app.frank.models.ModelRef
import app.frank.models.ModelSelection
import app.frank.models.ModelsSectionContent
import app.frank.models.UnifiedModel
import app.frank.personas.PersonaEditScreen
import app.frank.personas.PersonaEditScreenDeps
import app.frank.personas.PersonasScreen
import app.frank.personas.PersonasScreenDeps
import app.frank.providers.AddProviderScreen
import app.frank.providers.ProviderDetailScreen
import app.frank.providers.ProvidersListScreen
import app.frank.providers.ProvidersScreenDeps
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.runner.RunWith
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * The connections and personas surfaces at the review default size: the
 * providers list, one provider's detail, the add-provider flow, the unified
 * model list and the persona list/edit screens.
 *
 * Opt-in: the [VisualReviewGate] runner fires zero test events unless
 * VISUAL_REVIEW is set (see [ReviewDevice] for the matrix classes).
 */
@RunWith(VisualReviewGate::class)
@Config(sdk = [34], qualifiers = "w412dp-h892dp")
class ProvidersVisualReview {

    @get:Rule
    val rule = createComposeRule()

    // Providers

    @Test
    fun `providers`() {
        val (registry, store) = providerRegistry()
        val connected = ProviderConnection(
            kind = ProviderKind.OPENAI_COMPAT,
            displayName = "OpenAI",
            modelId = "gpt-4o"
        )
        val local = ProviderConnection(
            kind = ProviderKind.OPENAI_COMPAT,
            displayName = "Ollama",
            baseUrlOverride = "http://127.0.0.1:11434",
        )
        runBlocking { store.upsert(connected); store.upsert(local) }
        registry.seedStatusForPreview(
            connected.id,
            ConnectionStatus.Connected(listOf(LlmModel("gpt-4o"), LlmModel("gpt-4o-mini")))
        )
        rule.setContent {
            ReviewChrome { ProvidersListScreen(onBack = {}, deps = ProvidersScreenDeps(registry, ModelSelection(reviewContext()))) }
        }
        rule.snap("providers")
    }

    @Test
    fun `provider detail`() {
        val (registry, store) = providerRegistry()
        val conn = ProviderConnection(
            kind = ProviderKind.OPENAI_COMPAT,
            displayName = "OpenAI",
            modelId = "gpt-4o",
            favoriteModels = setOf("gpt-4o-mini"),
        )
        runBlocking { store.upsert(conn) }
        registry.seedStatusForPreview(
            conn.id,
            ConnectionStatus.Connected(
                listOf(
                    LlmModel("gpt-4o"),
                    LlmModel("gpt-4o-mini"),
                    LlmModel("o3-mini")
                )
            ),
        )
        rule.setContent {
            ReviewChrome {
                ProviderDetailScreen(
                    id = conn.id,
                    onBack = {},
                    deps = ProvidersScreenDeps(registry, ModelSelection(reviewContext()))
                )
            }
        }
        rule.snap("provider_detail")
    }

    @Test
    fun `add provider`() {
        val (registry, _) = providerRegistry()
        rule.setContent {
            ReviewChrome {
                AddProviderScreen(
                    onBack = {},
                    deps = ProvidersScreenDeps(registry, ModelSelection(reviewContext()))
                )
            }
        }
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("add_provider_connect").fetchSemanticsNodes().isNotEmpty()
        }
        rule.snap("add_provider")
    }

    @Test
    fun `models`() {
        val models = listOf(
            UnifiedModel(
                ref = ModelRef.Cloud("p1", "gpt-4o"),
                key = "cloud/p1/gpt-4o",
                label = "gpt-4o",
                providerName = "OpenAI",
                favorite = true,
                selected = true,
            ),
            UnifiedModel(
                ref = ModelRef.Cloud("p1", "gpt-4o-mini"),
                key = "cloud/p1/gpt-4o-mini",
                label = "gpt-4o-mini",
                providerName = "OpenAI",
                favorite = false,
                selected = false,
            ),
            UnifiedModel(
                ref = ModelRef.Cloud("p2", "claude-sonnet-4-5"),
                key = "cloud/p2/claude-sonnet-4-5",
                label = "claude-sonnet-4-5",
                providerName = "Anthropic",
                favorite = false,
                selected = false,
            ),
            UnifiedModel(
                ref = ModelRef.Cloud("p3", "llama3.1:70b"),
                key = "cloud/p3/llama3.1:70b",
                label = "llama3.1:70b",
                providerName = "Ollama",
                favorite = false,
                selected = false,
            ),
        )
        rule.setContent {
            ReviewChrome { ModelsSectionContent(unified = models.toImmutableList()) }
        }
        rule.snap("models")
    }

    // Personas

    @Test
    fun `personas`() {
        val repo = personaRepo()
        addCustomPersona(repo, "Strength Coach", "🏋", "You are a no-nonsense strength coach.")
        addCustomPersona(repo, "Marathon Buddy", "🏃", "You are an endurance running coach.")
        rule.setContent {
            ReviewChrome {
                PersonasScreen(
                    onAddPersona = {},
                    onEditPersona = {},
                    deps = PersonasScreenDeps(repo)
                )
            }
        }
        rule.snap("personas")
    }

    @Test
    fun `persona edit`() {
        val repo = personaRepo()
        val custom =
            addCustomPersona(repo, "Strength Coach", "🏋", "You are a no-nonsense strength coach.")
        rule.setContent {
            ReviewChrome {
                PersonaEditScreen(
                    personaId = custom.id,
                    onBack = {},
                    deps = PersonaEditScreenDeps(repo)
                )
            }
        }
        rule.snap("persona_edit")
    }

    @Test
    fun `persona edit default`() {
        val repo = personaRepo()
        runBlocking { repo.store.awaitReady() }
        rule.setContent {
            ReviewChrome {
                PersonaEditScreen(
                    personaId = repo.store.getDefault().id,
                    onBack = {},
                    deps = PersonaEditScreenDeps(repo)
                )
            }
        }
        rule.snap("persona_edit_default")
    }
}
