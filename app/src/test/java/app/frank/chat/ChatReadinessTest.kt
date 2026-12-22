package app.frank.chat

import app.frank.connections.ConnectionStatus
import app.frank.connections.ProviderConnection
import app.frank.connections.ProviderKind
import app.frank.llm.LlmModel
import app.frank.models.ModelRef
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatReadinessTest {

    private val conn = ProviderConnection(
        id = "p",
        kind = ProviderKind.OPENAI_COMPAT,
        displayName = "Fake",
        modelId = "gpt",
    )
    private val connected = conn to ConnectionStatus.Connected(listOf(LlmModel("gpt")))
    private val connectedWithoutModel = conn.copy(modelId = null) to
        ConnectionStatus.Connected(listOf(LlmModel("gpt")))
    private val disconnected = conn to ConnectionStatus.Disconnected

    @Test
    fun `no providers asks to connect AI`() {
        assertEquals(ChatReadiness.NO_PROVIDER, chatReadiness(emptyList(), null))
    }

    @Test
    fun `only disconnected providers ask to connect AI`() {
        assertEquals(ChatReadiness.NO_PROVIDER, chatReadiness(listOf(disconnected), null))
    }

    @Test
    fun `connected provider without a chosen model asks to pick one`() {
        assertEquals(ChatReadiness.NO_MODEL, chatReadiness(listOf(connectedWithoutModel), null))
    }

    @Test
    fun `connected provider with its default model is ready without an explicit selection`() {
        assertEquals(ChatReadiness.READY, chatReadiness(listOf(connected), null))
    }

    @Test
    fun `selected model on a connected provider is ready`() {
        assertEquals(
            ChatReadiness.READY,
            chatReadiness(listOf(connected), ModelRef.Cloud(conn.id, "gpt")),
        )
    }

    @Test
    fun `selection whose provider is not connected asks to connect AI`() {
        assertEquals(
            ChatReadiness.NO_PROVIDER,
            chatReadiness(listOf(disconnected), ModelRef.Cloud(conn.id, "gpt")),
        )
    }

    @Test
    fun `connected provider keeps an unknown provider selection unresolved`() {
        val other = conn.copy(id = "other")
        assertEquals(
            ChatReadiness.NO_MODEL,
            chatReadiness(listOf(connected, other to ConnectionStatus.Disconnected), ModelRef.Cloud("gone", "gpt")),
        )
    }
}
