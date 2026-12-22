package app.frank.providers

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.frank.connections.ConnectionStatus
import app.frank.connections.chipLabel
import app.frank.llm.LlmModel
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ChipLabelTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `disconnected`() {
        assertEquals("Disconnected", ConnectionStatus.Disconnected.chipLabel(ctx))
    }

    @Test
    fun `validating`() {
        assertEquals("Validating…", ConnectionStatus.Validating.chipLabel(ctx))
    }

    @Test
    fun `connected`() {
        assertEquals(
            "Connected",
            ConnectionStatus.Connected(listOf(LlmModel("a"), LlmModel("b"))).chipLabel(ctx),
        )
    }

    @Test
    fun `http error shows code`() {
        assertEquals("HTTP 401", ConnectionStatus.HttpError(401, "unauthorized").chipLabel(ctx))
    }

    @Test
    fun `network error`() {
        assertEquals("Network error", ConnectionStatus.NetworkError("boom").chipLabel(ctx))
    }
}
