package app.frank.nutritionui

import app.frank.nutrition.WeightEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToLong

/**
 * Every record must survive onto the chart as its own dot: same-day entries spread
 * across their day (in log order) instead of collapsing into the day's single trend
 * value, and the fractional x stays within Vico's 4-decimal precision.
 */
class ChartRecordsTest {

    private val zone = ZoneId.of("UTC")
    private val day = LocalDate.of(2026, 7, 1).toEpochDay().toDouble()

    @Test
    fun `same-day records spread across their day in log order`() {
        val entries = listOf(
            WeightEntry("a", 70_000.0, "2026-07-01T10:00:30.500Z"),
            WeightEntry("b", 71_000.0, "2026-07-01T08:00:00Z"),
            WeightEntry("c", 72_000.0, "2026-07-01T18:00:00Z"),
        )

        val records = chartRecords(entries, zone, { it.loggedAtIso }, { it.weightG })

        // Log order 08:00 < 10:00 < 18:00, evenly spread over the day's width.
        assertEquals(listOf(day + 0.25, day + 0.5, day + 0.75), records.map { it.x })
        assertEquals(listOf(71_000.0, 70_000.0, 72_000.0), records.map { it.y })
    }

    @Test
    fun `records on different days each sit inside their own day`() {
        val entries = listOf(
            WeightEntry("old", 70_000.0, "2026-07-01T09:00:00Z"),
            WeightEntry("new", 70_500.0, "2026-07-03T09:00:00Z"),
        )

        val records = chartRecords(entries, zone, { it.loggedAtIso }, { it.weightG })

        assertEquals(day + 0.5, records[0].x, 0.0)
        assertEquals(day + 2.5, records[1].x, 0.0)
    }

    @Test
    fun `the fractional x stays within Vico's four-decimal precision`() {
        val entries = (0..7).map { index ->
            WeightEntry(
                "e$index",
                70_000.0 + index,
                String.format("2026-07-01T%02d:00:00Z", 8 + index)
            )
        }

        val records = chartRecords(entries, zone, { it.loggedAtIso }, { it.weightG })

        records.forEach { record ->
            val scaled = record.x * 10_000.0
            assertEquals(scaled, scaled.roundToLong().toDouble(), 1e-3)
            assertTrue(record.x > day && record.x < day + 1)
        }
    }

    @Test
    fun `unparsable stamps are dropped instead of crashing the chart`() {
        val entries = listOf(
            WeightEntry("ok", 70_000.0, "2026-07-01T09:00:00Z"),
            WeightEntry("bad", 71_000.0, "not-a-timestamp"),
        )

        val records = chartRecords(entries, zone, { it.loggedAtIso }, { it.weightG })

        assertEquals(1, records.size)
        assertEquals(70_000.0, records.single().y, 0.0)
    }
}
