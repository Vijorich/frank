package app.frank.healthconnect

import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.metadata.Metadata
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant
import java.time.ZoneOffset

/** Sleep-session folding: platform stage ints, overlapping origins and the
 *  no-stages envelope fallback. */
@RunWith(RobolectricTestRunner::class)
class HealthConnectSleepReadTest {

    private val t0 = Instant.parse("2026-12-01T22:00:00Z")

    private fun at(minutes: Long): Instant = t0.plusSeconds(minutes * 60)

    private fun stage(start: Long, end: Long, type: Int) =
        SleepSessionRecord.Stage(at(start), at(end), type)

    private fun session(
        start: Long,
        end: Long,
        stages: List<SleepSessionRecord.Stage> = emptyList(),
    ) = SleepSessionRecord(
        startTime = at(start),
        startZoneOffset = ZoneOffset.UTC,
        endTime = at(end),
        endZoneOffset = ZoneOffset.UTC,
        metadata = Metadata.manualEntry(),
        title = null,
        notes = null,
        stages = stages,
    )

    @Test
    fun `granular stages sum only the asleep platform stage values`() {
        // Contract values: UNKNOWN=0, AWAKE=1, SLEEPING=2, OUT_OF_BED=3,
        // LIGHT=4, DEEP=5, REM=6, AWAKE_IN_BED=7.
        val record = session(
            0, 480,
            listOf(
                stage(0, 60, 1),    // awake
                stage(60, 180, 4),  // light 120
                stage(180, 240, 5), // deep 60
                stage(240, 300, 6), // rem 60
                stage(300, 360, 2), // sleeping 60
                stage(360, 420, 3), // out of bed
                stage(420, 480, 7), // awake in bed
            ),
        )
        assertEquals(300L, mergedSleepMinutes(listOf(record)))
    }

    @Test
    fun `overlapping duplicate sessions from two origins count once`() {
        // Two origins each record the same 12-hour night: the old sum hit the
        // 24-hour cap; the union is the real 12 hours.
        val a = session(0, 720, listOf(stage(0, 720, 2)))
        val b = session(0, 720, listOf(stage(0, 720, 2)))
        assertEquals(720L, mergedSleepMinutes(listOf(a, b)))
    }

    @Test
    fun `partially overlapping sessions merge their union`() {
        val a = session(0, 480, listOf(stage(0, 480, 2)))
        val b = session(60, 540, listOf(stage(60, 540, 2)))
        assertEquals(540L, mergedSleepMinutes(listOf(a, b)))
    }

    @Test
    fun `sessions without asleep stages subtract awake time from the envelope`() {
        val record = session(
            0, 720,
            listOf(
                stage(300, 360, 1), // awake 60
                stage(600, 630, 3), // out of bed 30
                stage(630, 660, 7), // awake in bed 30
            ),
        )
        assertEquals(600L, mergedSleepMinutes(listOf(record)))
    }

    @Test
    fun `unknown stages never count as sleep`() {
        val allUnknown = session(0, 480, listOf(stage(0, 480, 0)))
        assertEquals(0L, mergedSleepMinutes(listOf(allUnknown)))
        val mixed = session(
            0, 480,
            listOf(
                stage(0, 60, 0),   // unknown
                stage(60, 480, 4), // light 420
            ),
        )
        assertEquals(420L, mergedSleepMinutes(listOf(mixed)))
    }

    @Test
    fun `a single session is capped at one day and empty input is zero`() {
        val record = session(0, 2_000, listOf(stage(0, 2_000, 2)))
        assertEquals(1_440L, mergedSleepMinutes(listOf(record)))
        assertEquals(0L, mergedSleepMinutes(emptyList()))
    }
}
