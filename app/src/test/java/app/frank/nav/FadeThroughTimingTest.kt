package app.frank.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the navigation timing contract: tab travel, the non-peer fade split,
 * hierarchy distances and the two easing curves, evaluated numerically from the
 * same segment constants production uses. Plain JVM.
 */
class FadeThroughTimingTest {

    @Test
    fun `non-peer fade split encodes MDC's 0_35 threshold over 450 ms`() {
        val total = NavMotionSpec.DURATION_MS
        assertEquals(450, total)
        assertEquals(0.35f, NavMotionSpec.FADE_THROUGH_THRESHOLD)
        // 0.35 * 450 = 157.5, rounded to 158; the incoming fade takes the rest.
        assertEquals(
            Math.round(NavMotionSpec.FADE_THROUGH_THRESHOLD * total),
            NavMotionSpec.FADE_THROUGH_OUT_MS,
        )
        assertEquals(total - NavMotionSpec.FADE_THROUGH_OUT_MS, NavMotionSpec.FADE_THROUGH_IN_MS)
        assertEquals(
            NavMotionSpec.FADE_THROUGH_THRESHOLD,
            NavMotionSpec.FADE_THROUGH_OUT_MS.toFloat() / total,
            0.005f,
        )
    }

    @Test
    fun `directional tab travel uses half the surface and a one hundred ninety ms fade`() {
        assertEquals(380, NavMotionSpec.TAB_SWITCH_DURATION_MS)
        assertEquals(190, NavMotionSpec.TAB_SWITCH_FADE_MS)
        assertEquals(0.5f, NavMotionSpec.TAB_SWITCH_SLIDE_FRACTION)
        assertEquals(
            NavMotionSpec.TAB_SWITCH_DURATION_MS / 2,
            NavMotionSpec.TAB_SWITCH_FADE_MS,
        )
    }

    @Test
    fun `timed hierarchy uses half and quarter width with an immediate fade`() {
        assertEquals(0.5f, NavMotionSpec.FORWARD_ENTER_FRACTION)
        assertEquals(0.25f, NavMotionSpec.FORWARD_EXIT_FRACTION)
        assertEquals(225, NavMotionSpec.HIERARCHICAL_FADE_MS)
        assertEquals(NavMotionSpec.DURATION_MS / 2, NavMotionSpec.HIERARCHICAL_FADE_MS)
        assertTrue(NavMotionSpec.HIERARCHICAL_FADE_MS < NavMotionSpec.DURATION_MS)
    }

    @Test
    fun `shared element follows the active scene curve`() {
        assertEquals(NavEmphasizedEasing, navSharedElementEasing(predictiveBack = false))
        assertEquals(BackGestureEasing, navSharedElementEasing(predictiveBack = true))
    }

    @Test
    fun `emphasized curve hits its anchors with a slow start and early settle`() {
        val e = Bezier(EmphasizedSegments)
        assertEquals(0f, e.at(0f), 1e-4f)
        assertEquals(1f, e.at(1f), 1e-4f)
        // The first segment ends exactly at (1/6, 0.4): a strong anchor from the
        // spec's own path data.
        assertEquals(0.4f, e.at(1f / 6f), 1e-3f)
        var last = -1f
        for (i in 0..20) {
            val y = e.at(i / 20f)
            assertTrue("emphasized must be monotone", y >= last - 1e-4f)
            assertTrue(y in -0.001f..1.001f)
            last = y
        }
        // The shape the spec promises: a flat start, a fast middle (0.4 of the
        // distance covered by 1/6 of the timeline), then a soft landing that is
        // nearly settled by halfway. The last point is why the 158/292 fade split
        // reads as out-then-in rather than a cross-fade.
        assertTrue("slow start", e.at(0.05f) < 0.05f)
        assertTrue("fast middle", e.at(1f / 6f) > 1f / 6f)
        assertTrue("early settle", e.at(0.5f) > 0.9f)
    }

    @Test
    fun `production easings evaluate the same curves`() {
        // PiecewiseCubicEasing is the production evaluator: pin its values against
        // the independent bezier solver above at the anchor points that matter.
        val e = Bezier(EmphasizedSegments)
        for (x in listOf(0.05f, 1f / 6f, 0.35f, 0.5f, 0.75f, 1f)) {
            assertEquals("emphasized at $x", e.at(x), NavEmphasizedEasing.transform(x), 0.01f)
        }
        val b = Bezier(BackGestureSegments)
        for (x in listOf(0.1f, 0.3f, 0.5f, 0.7f, 0.9f)) {
            assertEquals("back gesture at $x", b.at(x), BackGestureEasing.transform(x), 0.01f)
        }
        assertEquals(0f, NavEmphasizedEasing.transform(0f), 1e-5f)
        assertEquals(1f, NavEmphasizedEasing.transform(1f), 1e-5f)
        assertEquals(0f, BackGestureEasing.transform(0f), 1e-5f)
        assertEquals(1f, BackGestureEasing.transform(1f), 1e-5f)
    }

    @Test
    fun `back gesture curve is monotone and front-loaded`() {
        val b = Bezier(BackGestureSegments)
        assertEquals(0f, b.at(0f), 1e-4f)
        assertEquals(1f, b.at(1f), 1e-4f)
        var last = -1f
        for (i in 0..20) {
            val y = b.at(i / 20f)
            assertTrue("back gesture must be monotone", y >= last - 1e-4f)
            last = y
        }
        // cubic-bezier(0.1, 0.1, 0, 1): preview motion moves early, settles late.
        assertTrue(b.at(0.5f) > 0.85f)
    }

    /** Piecewise-cubic evaluator: bisection-solves the parameter for a target x. */
    private class Bezier(segments: List<CubicSegment>) {
        private data class Point(val x: Float, val y: Float)

        private val curves = run {
            val list = ArrayList<List<Point>>(segments.size)
            var start = Point(0f, 0f)
            for (s in segments) {
                list.add(
                    listOf(
                        start,
                        Point(s.controlX1, s.controlY1),
                        Point(s.controlX2, s.controlY2),
                        Point(s.endX, s.endY),
                    )
                )
                start = Point(s.endX, s.endY)
            }
            list
        }

        fun at(x: Float): Float {
            val curve = curves.firstOrNull { c -> c[0].x - 1e-5f <= x && x <= c[3].x + 1e-5f }
                ?: curves.last()
            var lo = 0f
            var hi = 1f
            var t = 0.5f
            repeat(40) {
                if (bezier(curve, t).x < x) lo = t else hi = t
                t = (lo + hi) / 2f
            }
            return bezier(curve, t).y
        }

        private fun bezier(c: List<Point>, t: Float): Point {
            fun axis(pick: (Point) -> Float): Float {
                val u = 1 - t
                return u * u * u * pick(c[0]) +
                    3 * u * u * t * pick(c[1]) +
                    3 * u * t * t * pick(c[2]) +
                    t * t * t * pick(c[3])
            }
            return Point(axis { it.x }, axis { it.y })
        }
    }
}
