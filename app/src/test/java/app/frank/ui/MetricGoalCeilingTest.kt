package app.frank.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Only an exceeded *ceiling* goal may wear the error tint. Minimums (protein, carbs,
 * fat, fiber, water) turned red the moment the user cleared them before this rule was
 * pinned; goal drift is a third case handled as `tertiary` elsewhere.
 */
class MetricGoalCeilingTest {

    @Test
    fun `exceeded ceiling is a problem`() {
        assertTrue(excessIsProblem(progress = 1.2f, ceiling = true))
        assertTrue(excessIsProblem(progress = 1.0001f, ceiling = true))
    }

    @Test
    fun `met minimum target is not a problem`() {
        assertFalse(excessIsProblem(progress = 1.2f, ceiling = false))
        assertFalse(excessIsProblem(progress = 2f, ceiling = false))
    }

    @Test
    fun `under any goal is not a problem`() {
        assertFalse(excessIsProblem(progress = 0.99f, ceiling = true))
        assertFalse(excessIsProblem(progress = 0.99f, ceiling = false))
    }
}
