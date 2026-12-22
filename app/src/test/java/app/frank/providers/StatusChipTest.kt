package app.frank.providers

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.connections.ConnectionStatus
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class StatusChipTest {

    @get:Rule
    val rule = createComposeRule()

    private fun set(status: ConnectionStatus) {
        rule.setContent { MaterialTheme { StatusChip(status) } }
    }

    @Test
    fun `connected shows dot with state label`() {
        set(ConnectionStatus.Connected(emptyList()))
        rule.onNodeWithText("Connected").assertExists()
    }

    @Test
    fun `http error shows text`() {
        set(ConnectionStatus.HttpError(401, "unauthorized"))
        rule.onNodeWithText("HTTP 401").assertExists()
    }

    @Test
    fun `validating is labelled like every sibling state`() {
        // The waiting state must not be the one unlabelled chip on the row.
        set(ConnectionStatus.Validating)
        rule.onNodeWithText("Validating…").assertExists()
    }
}
