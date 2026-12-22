package app.frank.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiFeaturesSwitchEffectsTest {

    @Test
    fun `turning ai off cancels runs and turning it on refreshes providers`() {
        var cancelled = 0
        val refreshed = mutableListOf<String>()
        val apply = { enabled: Boolean ->
            applyAiFeaturesSwitchEffects(
                enabled = enabled,
                providerIds = listOf("p1", "p2"),
                cancelRuns = { cancelled++ },
                refresh = { refreshed += it },
            )
        }

        apply(false)
        assertEquals(1, cancelled)
        assertTrue(refreshed.isEmpty())

        apply(true)
        assertEquals(1, cancelled)
        assertEquals(listOf("p1", "p2"), refreshed)
    }
}
