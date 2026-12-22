package app.frank.healthconnect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The one-time deep import is armed only by a pass that could read at full depth.
 * A clamped pass (no history permission) must not latch it: the permission can be
 * granted later in Health Connect's own settings, and the next pass then earns the
 * year read instead of being capped at the rolling window forever.
 */
class HealthConnectBackfillPlanTest {

    @Test
    fun `a pass without the history permission reads the rolling window and keeps the backfill armed`() {
        val plan = backfillPlan(historyImported = false, historyGranted = false)

        assertEquals(HEALTH_CONNECT_SYNC_DAYS, plan.days)
        assertFalse(plan.latchBackfill)
    }

    @Test
    fun `the first pass with the history permission reads the year and latches`() {
        val plan = backfillPlan(historyImported = false, historyGranted = true)

        assertEquals(HEALTH_CONNECT_BACKFILL_DAYS, plan.days)
        assertTrue(plan.latchBackfill)
    }

    @Test
    fun `a latched backfill keeps every later pass on the maintenance window`() {
        val withoutHistory = backfillPlan(historyImported = true, historyGranted = false)
        val withHistory = backfillPlan(historyImported = true, historyGranted = true)

        assertEquals(HEALTH_CONNECT_SYNC_DAYS, withoutHistory.days)
        assertFalse(withoutHistory.latchBackfill)
        assertEquals(HEALTH_CONNECT_SYNC_DAYS, withHistory.days)
        assertFalse(withHistory.latchBackfill)
    }
}
