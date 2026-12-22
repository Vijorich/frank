package app.frank.providers

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import app.frank.connections.ConnectionStatus
import app.frank.connections.ProviderConnection
import app.frank.connections.ProviderKind
import app.frank.ui.LocalWidthClass
import app.frank.ui.WidthClass
import kotlinx.collections.immutable.persistentListOf

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ConnectionsScreenTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `the providers screen shows the empty state with the add FAB`() {
        rule.setContent { ProvidersListScreen() }
        rule.onNodeWithText("No AI connections yet").assertExists()
        rule.onNodeWithTag("providersAddFab").assertExists()
    }

    @Test
    @Config(sdk = [34], qualifiers = "w840dp-h800dp")
    fun `expanded providers list selects the open detail route`() {
        val conn = ProviderConnection(
            kind = ProviderKind.OPENAI_COMPAT,
            displayName = "Groq",
            modelId = "m1",
        )
        rule.setContent {
            CompositionLocalProvider(LocalWidthClass provides WidthClass.EXPANDED) {
                ProvidersSection(
                    state = ProvidersUiState(
                        connections = persistentListOf(
                            conn to ConnectionStatus.Connected(emptyList()),
                        ),
                    ),
                    onOpenDetail = {},
                    selectedProviderId = conn.id,
                )
            }
        }
        rule.onNodeWithTag("provider-row-${conn.id}").assertIsSelected()
    }

    @Test
    fun `connected row has no status word or extra trailing controls`() {
        val conn = ProviderConnection(
            kind = ProviderKind.OPENAI_COMPAT,
            displayName = "OpenAI",
            modelId = "gpt-4o",
        )
        rule.setContent {
            ProvidersSection(
                state = ProvidersUiState(
                    connections = persistentListOf(conn to ConnectionStatus.Connected(emptyList())),
                    loading = false,
                ),
                onOpenDetail = {},
            )
        }
        val row = rule.onNodeWithTag("provider-row-${conn.id}")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Connected"))
        row.assertExists()
        rule.onNodeWithText("Connected").assertDoesNotExist()
        rule.onNodeWithContentDescription("More").assertDoesNotExist()
    }

    @Test
    fun `disconnected row is spoken as disconnected and has no glyph`() {
        val conn = ProviderConnection(
            kind = ProviderKind.OPENAI_COMPAT,
            displayName = "Ollama",
        )
        rule.setContent {
            ProvidersSection(
                state = ProvidersUiState(
                    connections = persistentListOf(conn to ConnectionStatus.Disconnected),
                    loading = false,
                ),
                onOpenDetail = {},
            )
        }
        rule.onNodeWithTag("provider-row-${conn.id}")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Disconnected"))
        rule.onNodeWithTag("provider-status-${conn.id}", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `failed connection shows the error glyph instead of a status pill`() {
        val conn = ProviderConnection(
            kind = ProviderKind.OPENAI_COMPAT,
            displayName = "OpenAI",
        )
        rule.setContent {
            ProvidersSection(
                state = ProvidersUiState(
                    connections = persistentListOf(conn to ConnectionStatus.HttpError(401, "unauthorized")),
                    loading = false,
                ),
                onOpenDetail = {},
            )
        }
        rule.onNodeWithTag("provider-row-${conn.id}")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "HTTP 401"))
        rule.onNodeWithTag("provider-status-${conn.id}", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("HTTP 401").assertDoesNotExist()
    }

    @Test
    fun `validating row shows the live indicator`() {
        val conn = ProviderConnection(
            kind = ProviderKind.OPENAI_COMPAT,
            displayName = "OpenAI",
        )
        rule.setContent {
            ProvidersSection(
                state = ProvidersUiState(
                    connections = persistentListOf(conn to ConnectionStatus.Validating),
                    loading = false,
                ),
                onOpenDetail = {},
            )
        }
        rule.onNodeWithTag("provider-row-${conn.id}")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Validating…"))
        rule.onNodeWithTag("provider-status-${conn.id}", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `providers loading names the connections being loaded`() {
        rule.setContent {
            ProvidersSection(
                state = ProvidersUiState(loading = true),
                onOpenDetail = {},
            )
        }

        rule.onNodeWithText("Loading AI connections").assertIsDisplayed()
        rule.onNodeWithContentDescription("Loading AI connections").assertExists()
        rule.onNodeWithText("No AI connections yet").assertDoesNotExist()
    }

    @Test
    fun `the models screen shows the picker without an add FAB`() {
        rule.setContent { ModelsPickerScreen() }
        rule.onNodeWithTag("modelSearch").assertExists()
        rule.onNodeWithContentDescription("Add AI").assertDoesNotExist()
    }
}
