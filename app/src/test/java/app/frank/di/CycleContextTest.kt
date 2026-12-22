package app.frank.di

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CycleContextTest {

    @Test
    fun `male gate hides stored cycle data and readiness failures fail open`() {
        var allowed = false
        val gated = gatedCycleContext(
            periodStarts = { listOf("2026-08-01") },
            flowLog = { listOf("2026-08-01|medium") },
            allowed = { allowed },
        )
        assertTrue(gated.periodStarts().isEmpty())
        assertTrue(gated.flowLog().isEmpty())

        allowed = true
        assertEquals(listOf("2026-08-01"), gated.periodStarts())
        assertEquals(listOf("2026-08-01|medium"), gated.flowLog())

        val notReady = gatedCycleContext(
            periodStarts = { listOf("2026-08-01") },
            flowLog = { listOf("2026-08-01|medium") },
            allowed = { error("profile store not ready") },
        )
        assertEquals(listOf("2026-08-01"), notReady.periodStarts())
        assertEquals(listOf("2026-08-01|medium"), notReady.flowLog())
    }
}
