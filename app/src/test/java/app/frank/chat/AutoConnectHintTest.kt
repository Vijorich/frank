package app.frank.chat

import app.frank.connections.ConnectionStatus
import app.frank.connections.ProviderConnection
import app.frank.connections.ProviderKind
import app.frank.llm.LlmModel
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoConnectHintTest {

    private val conn =
        ProviderConnection(id = "p", kind = ProviderKind.OPENAI_COMPAT, displayName = "x")

    @Test
    fun `validating provider marks busy`() {
        assertTrue(autoConnectBusy(listOf(conn to ConnectionStatus.Validating)))
    }

    @Test
    fun `settled states are not busy`() {
        val connections = listOf(
            conn to ConnectionStatus.Connected(listOf(LlmModel("m"))),
            conn.copy(id = "q") to ConnectionStatus.HttpError(401, "bad key"),
            conn.copy(id = "r") to ConnectionStatus.NetworkError("offline"),
            conn.copy(id = "s") to ConnectionStatus.Disconnected,
        )
        assertFalse(autoConnectBusy(connections))
        assertFalse(autoConnectBusy(emptyList()))
    }
}
