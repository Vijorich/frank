package app.frank.chat

import app.frank.connections.ConnectionStatus
import app.frank.connections.ProviderConnection
import app.frank.connections.ProviderKind
import app.frank.llm.LlmModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CanSendTest {

    private val conn = ProviderConnection(
        id = "p",
        kind = ProviderKind.OPENAI_COMPAT,
        displayName = "Fake",
        modelId = "gpt"
    )
    private val connected = listOf(conn to ConnectionStatus.Connected(listOf(LlmModel("gpt"))))
    private val disconnected = listOf(conn to ConnectionStatus.Disconnected)

    @Test
    fun `connected provider allows send`() {
        assertTrue(canSend(connected))
    }

    @Test
    fun `connected provider without a model still enables model repair`() {
        val noModel = listOf(
            conn.copy(modelId = null) to
                ConnectionStatus.Connected(listOf(LlmModel("gpt"))),
        )
        // ChatTopBar uses this same connected-provider predicate for its Model action;
        // the Models screen is how a skipped model gets repaired.
        assertTrue(canSend(noModel))
    }

    @Test
    fun `disconnected provider blocks send`() {
        assertFalse(canSend(disconnected))
    }

    @Test
    fun `no connections blocks send`() {
        assertFalse(canSend(emptyList()))
    }

    @Test
    fun `cloud model label resolves from the connected model list`() {
        val withLabel = listOf(
            conn to ConnectionStatus.Connected(listOf(LlmModel("gpt", label = "GPT-4o"))),
        )
        assertEquals("GPT-4o", cloudModelLabel("p", "gpt", withLabel))
    }

    @Test
    fun `cloud model label falls back to the id when the model is unknown`() {
        assertEquals("gpt", cloudModelLabel("p", "gpt", disconnected))
    }
}
