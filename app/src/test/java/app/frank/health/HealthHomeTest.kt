package app.frank.health

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Pure derivation tests for the Health hub's greeting. */
class HealthHomeTest {

    @Test
    fun `greeting periods cover the specified hour boundaries`() {
        assertEquals(GreetingPeriod.EVENING, greetingPeriodAt(0))
        assertEquals(GreetingPeriod.EVENING, greetingPeriodAt(4))
        assertEquals(GreetingPeriod.MORNING, greetingPeriodAt(5))
        assertEquals(GreetingPeriod.MORNING, greetingPeriodAt(11))
        assertEquals(GreetingPeriod.AFTERNOON, greetingPeriodAt(12))
        assertEquals(GreetingPeriod.AFTERNOON, greetingPeriodAt(16))
        assertEquals(GreetingPeriod.EVENING, greetingPeriodAt(17))
        assertEquals(GreetingPeriod.EVENING, greetingPeriodAt(23))
    }

    @Test
    fun `greeting period is computed in the diary zone`() {
        val instant = Instant.parse("2026-06-01T10:00:00Z")
        assertEquals(GreetingPeriod.MORNING, greetingPeriodAt(instant, ZoneId.of("UTC")))
        assertEquals(GreetingPeriod.AFTERNOON, greetingPeriodAt(instant, ZoneId.of("Europe/Moscow")))
        assertEquals(GreetingPeriod.EVENING, greetingPeriodAt(instant, ZoneId.of("Asia/Vladivostok")))
    }

    @Test
    fun `next greeting boundary lands on the period change in the diary zone`() {
        val utc = ZoneId.of("UTC")
        assertEquals(
            30_000L,
            millisUntilNextGreetingBoundary(Instant.parse("2026-06-01T04:59:30Z"), utc),
        )
        assertEquals(
            60_000L,
            millisUntilNextGreetingBoundary(Instant.parse("2026-06-01T11:59:00Z"), utc),
        )
        assertEquals(
            60_000L,
            millisUntilNextGreetingBoundary(Instant.parse("2026-06-01T16:59:00Z"), utc),
        )
        assertEquals(
            12 * 60 * 60 * 1000L,
            millisUntilNextGreetingBoundary(Instant.parse("2026-06-01T17:00:00Z"), utc),
        )
        assertEquals(
            2 * 60 * 60 * 1000L,
            millisUntilNextGreetingBoundary(Instant.parse("2026-06-01T03:00:00Z"), utc),
        )

        val vladivostok = ZoneId.of("Asia/Vladivostok")
        // 10:00Z is 20:00 local, so the next boundary is 05:00 local the next day.
        assertEquals(
            9 * 60 * 60 * 1000L,
            millisUntilNextGreetingBoundary(
                Instant.parse("2026-06-01T10:00:00Z"),
                vladivostok,
            ),
        )

        // Europe/Berlin springs forward at 02:00 local on 2026-03-29: 01:30 CET
        // is 00:30Z, and the next 05:00 boundary is CEST (+2), two and a half hours later.
        assertEquals(
            (2 * 60 + 30) * 60 * 1000L,
            millisUntilNextGreetingBoundary(
                Instant.parse("2026-03-29T00:30:00Z"),
                ZoneId.of("Europe/Berlin"),
            ),
        )
    }

    @Test
    fun `blank profile names produce no greeting name`() {
        assertNull(greetingNameOrNull(""))
        assertNull(greetingNameOrNull("   "))
        assertEquals("Alex", greetingNameOrNull("  Alex  "))
    }
}
