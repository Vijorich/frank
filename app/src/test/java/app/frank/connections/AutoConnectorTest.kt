package app.frank.connections

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AutoConnectorTest {

    private fun autoConnector(
        scope: kotlinx.coroutines.CoroutineScope,
        providers: List<String> = emptyList(),
        onRefresh: suspend (String) -> Unit = {},
    ) = AutoConnector(
        scope = scope,
        keyBackedProviderIds = { providers },
        refreshProvider = onRefresh,
    )

    @Test
    fun `runOnce triggers exactly one attempt per configured entry`() =
        runTest(UnconfinedTestDispatcher()) {
            val refreshed = mutableListOf<String>()
            autoConnector(
                backgroundScope,
                providers = listOf("p2", "p1"),
                onRefresh = { refreshed += it },
            ).runOnce()

            assertEquals(listOf("p1", "p2"), refreshed.sorted())
        }

    @Test
    fun `second runOnce is a no-op`() = runTest(UnconfinedTestDispatcher()) {
        var refreshCount = 0
        val ac = autoConnector(
            backgroundScope,
            providers = listOf("p1"),
            onRefresh = { refreshCount++ },
        )

        ac.runOnce()
        ac.runOnce()

        assertEquals(1, refreshCount)
    }

    @Test
    fun `empty configuration triggers nothing`() = runTest(UnconfinedTestDispatcher()) {
        var calls = 0
        autoConnector(
            backgroundScope,
            onRefresh = { calls++ },
        ).runOnce()

        assertEquals(0, calls)
    }

    @Test
    fun `one throwing entry does not block siblings`() = runTest(UnconfinedTestDispatcher()) {
        val refreshed = mutableListOf<String>()
        autoConnector(
            backgroundScope,
            providers = listOf("bad", "good"),
            onRefresh = { if (it == "bad") throw IllegalStateException("boom") else refreshed += it },
        ).runOnce()

        assertEquals(listOf("good"), refreshed)
    }

    @Test
    fun `throwing id lookup triggers nothing and does not crash`() =
        runTest(UnconfinedTestDispatcher()) {
            var calls = 0
            val connector = AutoConnector(
                scope = backgroundScope,
                keyBackedProviderIds = { throw IllegalStateException("datastore down") },
                refreshProvider = { calls++ },
            )
            connector.runOnce()

            assertEquals(0, calls)
            // A failed load must not look like "nothing configured": it is surfaced so a
            // persistently failing provider/DataStore load is visible instead of silent.
            assertTrue(connector.providerLoadFailed.value)
        }

    @Test
    fun `a successful provider load leaves the failure flag clear`() =
        runTest(UnconfinedTestDispatcher()) {
            val connector = autoConnector(backgroundScope, providers = listOf("p1"))
            connector.runOnce()

            assertFalse(connector.providerLoadFailed.value)
        }
}
