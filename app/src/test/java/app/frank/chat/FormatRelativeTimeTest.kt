package app.frank.chat

import android.content.res.Resources
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@RunWith(RobolectricTestRunner::class)
class FormatRelativeTimeTest {

    private lateinit var res: Resources
    private val zone: ZoneId = ZoneId.systemDefault()

    @Before
    fun setUp() {
        res = ApplicationProvider.getApplicationContext<android.app.Application>().resources
    }

    private fun at(hour: Int, minute: Int, second: Int): Long =
        LocalDate.now(zone).atTime(hour, minute, second).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun `relative time buckets`() {
        data class Case(val from: Long, val to: Long, val expected: String)
        val cases = listOf(
            Case(at(12, 0, 0), at(12, 0, 0), "Just now"),
            Case(at(12, 0, 0), at(12, 0, 59), "Just now"),
            Case(at(12, 0, 0), at(12, 1, 0), "1 min"),
            Case(at(12, 0, 0), at(12, 59, 0), "59 min"),
            Case(at(12, 0, 0), at(13, 0, 0), "1 h"),
            Case(at(1, 0, 0), at(11, 0, 0), "10 h"),
        )
        cases.forEach { (from, to, expected) ->
            assertEquals("$from -> $to", expected, formatRelativeTime(from, to, res))
        }

        val yesterday = LocalDate.now(zone).minusDays(1).atTime(23, 30)
            .atZone(zone).toInstant().toEpochMilli()
        val afterMidnight = LocalDate.now(zone).atTime(0, 30)
            .atZone(zone).toInstant().toEpochMilli()
        assertEquals("Yesterday", formatRelativeTime(yesterday, afterMidnight, res))

        val future = at(12, 0, 0)
        assertEquals("Just now", formatRelativeTime(future + 5_000L, future, res))
    }

    @Test
    fun `two days ago falls back to the configured date format`() {
        val now = LocalDate.of(2026, 6, 10).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val ts = now - 2L * 86_400_000L
        val expected = "08.06.2026"
        assertEquals(expected, formatRelativeTime(ts, now, res, dateFormat = "dd.MM.yyyy"))
    }

    @Test
    fun `with no setting the date falls back to the locale`() {
        val now = LocalDate.of(2026, 6, 10).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val ts = now - 2L * 86_400_000L
        // The fallback must route through NutritionFormats' system formatter — the
        // locale's SHORT date, zero-padded (June 8 has single-digit day and month,
        // so a regression to the raw unpadded formatter fails here).
        val expected = app.frank.nutrition.NutritionFormats.formatDate(
            Instant.ofEpochMilli(ts).atZone(zone).toLocalDate().toString(),
            null,
            res.configuration.locales[0],
        )
        assertEquals(expected, formatRelativeTime(ts, now, res, dateFormat = null))
    }

    @Test
    fun `dst boundary does not drift days`() {
        val now = System.currentTimeMillis()
        val ts = Instant.ofEpochMilli(now).atZone(zone).minusDays(1).toInstant().toEpochMilli()
        assertEquals("Yesterday", formatRelativeTime(ts, now, res))
    }

    @Test
    fun `new-years-eve reads as yesterday on january first`() {
        val nye = LocalDate.of(2025, 12, 31).atTime(23, 0).atZone(zone).toInstant().toEpochMilli()
        val jan1 = LocalDate.of(2026, 1, 1).atTime(0, 30).atZone(zone).toInstant().toEpochMilli()
        assertEquals("Yesterday", formatRelativeTime(nye, jan1, res))
    }
}
