package app.frank.healthconnect

import app.frank.nutrition.MeasurementEntry
import app.frank.nutrition.MetricKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** The 7-day latest-per-day rule behind the Health Connect parameter rows, exercised
 *  without rendering the screen. */
class MeasurementWindowTest {

    private val zone: ZoneId = ZoneId.of("UTC")
    private val today = "2026-09-08"

    private fun day(offsetDays: Long): String =
        LocalDate.parse(today).minusDays(offsetDays).toString()

    private fun iso(offsetDays: Long, time: String): String = "${day(offsetDays)}T${time}Z"

    private fun entry(
        metric: MetricKind,
        value: Double,
        loggedAtIso: String,
    ) = MeasurementEntry(
        id = "m-$metric-$loggedAtIso",
        metric = metric,
        value = value,
        loggedAtIso = loggedAtIso,
    )

    private fun weight(value: Double, offsetDays: Long, time: String = "12:00:00") =
        entry(MetricKind.WEIGHT, value, iso(offsetDays, time))

    @Test
    fun `a day with several readings counts once, as its latest reading`() {
        val facts = measurementWindowFacts(
            listOf(
                weight(80_000.0, 0, "08:00:00"),
                weight(81_000.0, 0, "13:00:00"),
                weight(82_500.0, 0, "21:00:00"),
            ),
            MetricKind.WEIGHT,
            today,
            zone,
        )

        assertEquals(82_500.0, facts.todayValue!!, 0.0)
        assertEquals(82_500.0, facts.average!!, 0.0)
    }

    @Test
    fun `the average covers only the days that have a reading`() {
        val facts = measurementWindowFacts(
            listOf(
                weight(80_000.0, 0),
                weight(82_000.0, 2),
            ),
            MetricKind.WEIGHT,
            today,
            zone,
        )

        assertEquals(81_000.0, facts.average!!, 0.0)
    }

    @Test
    fun `a reading eight days back is outside the window`() {
        val facts = measurementWindowFacts(
            listOf(
                weight(90_000.0, 8),
                weight(80_000.0, 2),
                weight(84_000.0, 5),
            ),
            MetricKind.WEIGHT,
            today,
            zone,
        )

        assertNull(facts.todayValue)
        assertEquals(82_000.0, facts.average!!, 0.0)
    }

    @Test
    fun `another metric kind is ignored`() {
        val facts = measurementWindowFacts(
            listOf(
                weight(80_000.0, 0),
                entry(MetricKind.STEPS, 9_000.0, iso(0, "12:00:00")),
            ),
            MetricKind.WEIGHT,
            today,
            zone,
        )

        assertEquals(80_000.0, facts.todayValue!!, 0.0)
        assertEquals(80_000.0, facts.average!!, 0.0)
    }

    @Test
    fun `a one-day window keeps only today`() {
        val facts = measurementWindowFacts(
            listOf(
                weight(80_000.0, 0),
                weight(79_000.0, 1),
            ),
            MetricKind.WEIGHT,
            today,
            zone,
            days = 1,
        )

        assertEquals(80_000.0, facts.todayValue!!, 0.0)
        assertEquals(80_000.0, facts.average!!, 0.0)
    }
}
