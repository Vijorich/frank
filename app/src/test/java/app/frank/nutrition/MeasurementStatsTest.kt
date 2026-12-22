package app.frank.nutrition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class MeasurementStatsTest {

    private val zone: ZoneId = ZoneId.of("Europe/Kiev")

    private fun day(offset: Long): Long = LocalDate.of(2026, 1, 1).plusDays(offset).toEpochDay()

    private fun entry(dayFrom20260101: Long, canonicalMm: Double): MeasurementEntry =
        MeasurementEntry(
            id = "m$dayFrom20260101-$canonicalMm",
            metric = MetricKind.WAIST,
            value = canonicalMm,
            loggedAtIso = LocalDate.of(2026, 1, 1).plusDays(dayFrom20260101)
                .atTime(12, 0).atZone(zone).toInstant().toString(),
        )

    private fun points(entries: List<MeasurementEntry>): List<DailyValue> =
        entries.groupBy { dayKeyOrNull(it.loggedAtIso, zone)!! }
            .mapValues { (_, rows) -> rows.map { it.value }.average() }
            .map { (date, value) -> DailyValue(LocalDate.parse(date).toEpochDay(), value) }
            .sortedBy { it.day }

    @Test
    fun `deltas compare the smoothed trend across the window`() {
        val values = points(listOf(entry(0, 820.0), entry(10, 800.0)))
        val summary = MeasurementStats.summary(
            points = values, strength = TrendSmoothStrength.NONE,
            todayEpochDay = day(10), latest = entry(10, 800.0), zone = zone,
        )
        assertEquals(-14.0, summary.deltaWeek!!, 1e-6)
        assertNull(summary.deltaMonth)
        assertNull(summary.deltaYear)
    }

    @Test
    fun `a stale journal ends the delta window at the last measurement`() {
        val values = points(listOf(entry(0, 820.0), entry(10, 800.0)))
        val summary = MeasurementStats.summary(
            points = values, strength = TrendSmoothStrength.NONE,
            todayEpochDay = day(20), latest = entry(10, 800.0), zone = zone,
        )
        assertEquals(-14.0, summary.deltaWeek!!, 1e-6)
    }

    @Test
    fun `summary is null-safe on empty data`() {
        val summary = MeasurementStats.summary(
            points = emptyList(), strength = TrendSmoothStrength.MEDIUM,
            todayEpochDay = day(20), latest = null, zone = zone,
        )
        assertNull(summary.latest)
        assertNull(summary.latestDay)
        assertNull(summary.deltaWeek)
        assertNull(summary.deltaMonth)
        assertNull(summary.deltaYear)
        assertNull(summary.min)
        assertNull(summary.max)
        assertNull(summary.median)
        assertEquals(0, summary.currentStreak)
        assertEquals(0, summary.bestStreak)
    }

    @Test
    fun `min and max carry their day and median averages the two middles`() {
        val values =
            points(listOf(entry(0, 820.0), entry(1, 800.0), entry(2, 830.0), entry(3, 810.0)))
        val summary = MeasurementStats.summary(
            points = values, strength = TrendSmoothStrength.NONE,
            todayEpochDay = day(3), latest = entry(3, 810.0), zone = zone,
        )
        assertEquals(800.0, summary.min!!.value, 1e-9)
        assertEquals(day(1), summary.min.day)
        assertEquals(830.0, summary.max!!.value, 1e-9)
        assertEquals(day(2), summary.max.day)
        assertEquals(815.0, summary.median!!, 1e-9)
    }

    @Test
    fun `latest comes from the newest entry with its day`() {
        val latest = entry(7, 790.0)
        val values = points(listOf(entry(0, 820.0), entry(7, 790.0)))
        val summary = MeasurementStats.summary(
            points = values, strength = TrendSmoothStrength.NONE,
            todayEpochDay = day(7), latest = latest, zone = zone,
        )
        assertEquals(790.0, summary.latest!!, 1e-9)
        assertEquals(day(7), summary.latestDay)
    }

    @Test
    fun `streaks follow the shared kernel and tolerate an unlogged today`() {
        val values = points(listOf(entry(5, 820.0), entry(6, 815.0), entry(7, 810.0)))
        val summary = MeasurementStats.summary(
            points = values, strength = TrendSmoothStrength.NONE,
            todayEpochDay = day(8), latest = entry(7, 810.0), zone = zone,
        )
        assertEquals(3, summary.currentStreak)
        assertEquals(3, summary.bestStreak)
    }

    @Test
    fun `long journals fill the month and year windows`() {
        val values = (0L..370L).map { DailyValue(it, 820.0 - it) }
        val summary = MeasurementStats.summary(
            points = values, strength = TrendSmoothStrength.NONE,
            todayEpochDay = 370, latest = null, zone = zone,
        )
        assertEquals(-30.0, summary.deltaMonth!!, 1e-9)
        assertEquals(-365.0, summary.deltaYear!!, 1e-9)
    }

    @Test
    fun `a single reading shows a zero streak and no deltas`() {
        val values = points(listOf(entry(3, 820.0)))
        val summary = MeasurementStats.summary(
            points = values, strength = TrendSmoothStrength.NONE,
            todayEpochDay = day(3), latest = entry(3, 820.0), zone = zone,
        )
        assertEquals(820.0, summary.latest!!, 1e-9)
        assertNull(summary.deltaWeek)
        assertEquals(1, summary.currentStreak)
        assertEquals(1, summary.bestStreak)
    }
}
