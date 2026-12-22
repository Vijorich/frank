package app.frank.models

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ModelSelectionTest {

    private fun selection() =
        ModelSelection(ApplicationProvider.getApplicationContext())

    @Test
    fun `current starts empty`() = runTest {
        assertNull(selection().current.value)
    }

    @Test
    fun `set cloud model round-trips conn and model ids`() = runTest {
        val s = selection()
        s.set(ModelRef.Cloud(connId = "conn-1", modelId = "gpt-4o"))
        assertEquals(ModelRef.Cloud("conn-1", "gpt-4o"), s.current.value)
    }

    @Test
    fun `cloud selection persists across instances`() = runTest {
        val s = selection()
        s.set(ModelRef.Cloud(connId = "conn-1", modelId = "gpt-4o"))

        val reloaded = ModelSelection(ApplicationProvider.getApplicationContext())
        assertEquals(ModelRef.Cloud("conn-1", "gpt-4o"), reloaded.current.value)
    }

    @Test
    fun `set null clears selection`() = runTest {
        val s = selection()
        s.set(ModelRef.Cloud(connId = "conn-1", modelId = "gpt-4o"))
        s.set(null)
        assertNull(s.current.value)
    }
}
