package app.frank.nutrition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class TzTest {

    private val ny = ZoneId.of("America/New_York")


    @Test
    fun `bare date anchors to local noon`() {
        val parsed = parseLoggedAt("2026-08-22", ny).getOrThrow()
        assertTrue(parsed.fromBareDate)
        assertEquals("2026-08-22", parsed.localDate)
        assertEquals(OffsetDateTime.parse("2026-08-22T12:00:00-04:00").toInstant(), parsed.instant)
    }

    @Test
    fun `bare date on a DST transition day still buckets into its calendar date`() {
        val parsed = parseLoggedAt("2026-03-08", ny).getOrThrow()
        assertEquals("2026-03-08", dateInTz(parsed.instant, ny))
        val parsedFall = parseLoggedAt("2026-11-01", ny).getOrThrow()
        assertEquals("2026-11-01", dateInTz(parsedFall.instant, ny))
    }

    @Test
    fun `local datetime in normal conditions maps to its wall clock`() {
        val parsed = parseLoggedAt("2026-07-01T10:30", ny).getOrThrow()
        assertEquals(OffsetDateTime.parse("2026-07-01T10:30-04:00").toInstant(), parsed.instant)
        assertEquals("2026-07-01", parsed.localDate)
    }

    @Test
    fun `gap resolves to the later instant`() {
        val parsed = parseLoggedAt("2026-03-08T02:30", ny).getOrThrow()
        val expected = java.time.LocalDateTime.of(2026, 3, 8, 2, 30).atZone(ny).toInstant()
        assertEquals(expected, parsed.instant)
        assertEquals(ZoneOffset.ofHours(-4), parsed.instant.atZone(ny).offset)
        assertEquals(3, hourInTz(parsed.instant, ny))
    }

    @Test
    fun `overlap resolves to the earlier instant`() {
        val parsed = parseLoggedAt("2026-11-01T01:30", ny).getOrThrow()
        val expected = java.time.LocalDateTime.of(2026, 11, 1, 1, 30).atZone(ny).toInstant()
        assertEquals(expected, parsed.instant)
        assertEquals(ZoneOffset.ofHours(-4), parsed.instant.atZone(ny).offset)
    }

    @Test
    fun `explicit offset wins over the profile zone`() {
        val parsed = parseLoggedAt("2026-07-01T10:30+05:30", ny).getOrThrow()
        assertEquals(Instant.parse("2026-07-01T05:00:00Z"), parsed.instant)
        assertNull(parsed.localDate)
    }

    @Test
    fun `zone with half-hour offset applies to offsetless input`() {
        val kolkata = ZoneId.of("Asia/Kolkata")
        val parsed = parseLoggedAt("2026-07-01T10:30", kolkata).getOrThrow()
        assertEquals(OffsetDateTime.parse("2026-07-01T10:30+05:30").toInstant(), parsed.instant)
    }

    @Test
    fun `write rejects instants beyond tolerance`() {
        val nowMs = OffsetDateTime.parse("2026-08-22T12:00:00-04:00").toInstant().toEpochMilli()
        val late = "2026-08-22T12:10"
        val ex = runCatching { resolveWriteLoggedAt(late, ny, nowMs = nowMs) }.exceptionOrNull()
        assertTrue("expected future rejection", ex is IllegalArgumentException)

        val withinTolerance = resolveWriteLoggedAt("2026-08-22T12:03", ny, nowMs = nowMs)
        assertTrue(!withinTolerance.fromBareDate)
    }

    @Test
    fun `write rejects bare dates from tomorrow but accepts today`() {
        val nowInstant = OffsetDateTime.parse("2026-08-22T23:30:00-04:00").toInstant()
        val ex = runCatching {
            resolveWriteLoggedAt(
                "2026-08-23",
                ny,
                nowMs = nowInstant.toEpochMilli()
            )
        }.exceptionOrNull()
        assertTrue("expected future rejection", ex is IllegalArgumentException)

        val today = resolveWriteLoggedAt("2026-08-22", ny, nowMs = nowInstant.toEpochMilli())
        assertEquals("2026-08-22", today.localDate)
    }

    @Test
    fun `invalid inputs map to distinct failures`() {
        assertEquals(LoggedAtFailure.MISSING, failureOf(null))
        assertEquals(LoggedAtFailure.BARE_DATE_NOT_A_CALENDAR_DATE, failureOf("2026-02-30"))
        assertEquals(LoggedAtFailure.LOCAL_TIME_DOES_NOT_EXIST, failureOf("2026-08-22T25:00"))
        assertEquals(
            LoggedAtFailure.OFFSET_DATE_NOT_A_CALENDAR_DATE,
            failureOf("2026-02-30T10:00+00:00")
        )
        assertEquals(LoggedAtFailure.UNRECOGNIZED_FORMAT, failureOf("yesterday"))
    }

    private fun failureOf(raw: String?): LoggedAtFailure =
        (parseLoggedAt(raw, ny).exceptionOrNull() as LoggedAtException).failure

    @Test
    fun `dayKeyOrNull resolves the diary day and skips corrupt input`() {
        assertEquals("2026-07-01", dayKeyOrNull("2026-06-30T21:30:00Z", ZoneId.of("Europe/Kiev")))
        assertEquals("2026-06-30", dayKeyOrNull("2026-06-30T21:30:00Z", ny))
        assertNull(dayKeyOrNull("not-a-timestamp", ny))
        assertNull(dayKeyOrNull("2026-06-30", ny))
        assertNull(dayKeyOrNull(null, ny))
    }
}
