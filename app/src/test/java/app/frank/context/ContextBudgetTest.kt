package app.frank.context

import app.frank.connections.ConnectionStatus
import app.frank.connections.ProviderConnection
import app.frank.connections.ProviderKind
import app.frank.llm.LlmModel
import app.frank.models.ModelRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ContextBudgetTest {

    @Test
    fun `null current model returns null`() {
        assertNull(budgetFor(null, emptyList()))
    }

    @Test
    fun `connected cloud model returns its context`() {
        val conn = compatConn()
        val status = ConnectionStatus.Connected(listOf(LlmModel("gpt-4o", context = 128000)))
        val result = budgetFor(ModelRef.Cloud(conn.id, "gpt-4o"), listOf(conn to status))
        assertEquals(128000, result)
    }

    @Test
    fun `connected cloud model without context returns null`() {
        val conn = compatConn()
        val status = ConnectionStatus.Connected(listOf(LlmModel("gpt-4o", context = null)))
        val result = budgetFor(ModelRef.Cloud(conn.id, "gpt-4o"), listOf(conn to status))
        assertNull(result)
    }

    @Test
    fun `model missing from the connected list returns null`() {
        val conn = compatConn()
        val status = ConnectionStatus.Connected(listOf(LlmModel("gpt-4o", context = 128000)))
        val result = budgetFor(ModelRef.Cloud(conn.id, "other-model"), listOf(conn to status))
        assertNull(result)
    }

    @Test
    fun `disconnected connection returns null`() {
        val conn = compatConn()
        val result = budgetFor(
            ModelRef.Cloud(conn.id, "gpt-4o"),
            listOf(conn to ConnectionStatus.Disconnected),
        )
        assertNull(result)
    }

    @Test
    fun `missing connection returns null`() {
        val result = budgetFor(ModelRef.Cloud("missing-id", "gpt-4o"), emptyList())
        assertNull(result)
    }

    @Test
    fun `no provider-kind fallback defaults`() {
        val conn = compatConn()
        val result = budgetFor(
            ModelRef.Cloud(conn.id, "gpt-4o"),
            listOf(conn to ConnectionStatus.HttpError(401, "unauthorized")),
        )
        assertNull(result)
    }

    private fun compatConn() =
        ProviderConnection(
            kind = ProviderKind.OPENAI_COMPAT,
            displayName = "OpenAI",
            modelId = "gpt-4o"
        )
}
