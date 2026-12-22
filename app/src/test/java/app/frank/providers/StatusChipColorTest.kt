package app.frank.providers

import androidx.compose.material3.lightColorScheme
import app.frank.connections.ConnectionStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class StatusChipColorTest {

    private val scheme = lightColorScheme()

    @Test
    fun `connected uses primary`() {
        assertEquals(
            scheme.primary,
            statusContainerColor(ConnectionStatus.Connected(emptyList()), scheme)
        )
    }

    @Test
    fun `validating uses secondary`() {
        assertEquals(scheme.secondary, statusContainerColor(ConnectionStatus.Validating, scheme))
    }

    @Test
    fun `error statuses use error`() {
        assertEquals(
            scheme.error,
            statusContainerColor(ConnectionStatus.HttpError(500, "x"), scheme)
        )
        assertEquals(scheme.error, statusContainerColor(ConnectionStatus.NetworkError("x"), scheme))
    }

    @Test
    fun `disconnected uses outline`() {
        assertEquals(scheme.outline, statusContainerColor(ConnectionStatus.Disconnected, scheme))
    }
}
