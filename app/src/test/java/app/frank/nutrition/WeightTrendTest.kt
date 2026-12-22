package app.frank.nutrition

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/** The weight narrative's machine text: tool results read these lines. */
class WeightTrendTest {

    private fun entry(id: String, grams: Double, iso: String) =
        WeightEntry(id = id, weightG = grams, loggedAtIso = iso)

    @Test
    fun `a delta that rounds to zero prints no sign`() {
        val out = computeWeightTrend(
            entries = listOf(
                entry("a", 80_000.0, "2026-09-01T08:00:00Z"),
                entry("b", 79_960.0, "2026-09-08T08:00:00Z"),
            ),
            startDate = "2026-09-01",
            endDate = "2026-09-08",
            zone = ZoneId.of("UTC"),
            targetWeightG = null,
            unit = "kg",
        )
        // 40 g below the first day is 0.04 kg: it reads "0 kg", never "-0 kg".
        assertFalse(out, out.contains("-0 kg"))
        assertTrue(out, out.contains("0 kg"))
    }
}
