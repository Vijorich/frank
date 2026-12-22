package app.frank.nutritionui

import app.cash.turbine.test
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.dayKeyOrNull
import app.frank.nutrition.todayFlow
import app.frank.nutrition.todayInTz
import app.frank.nutrition.TestRepos
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId
import kotlin.time.Duration.Companion.hours

/**
 * The midnight-rollover test of `NutritionRepository.todayFlow`. The wall clock is hardcoded
 * (ZonedDateTime.now/LocalDate.now), so real midnight cannot be simulated here; what IS
 * pinned: the zone-boundary day-key logic, the seeded emission, that the day follows the
 * profile timezone across the date line, and that the wake-up loop keeps the value glued
 * to the wall-clock day.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class DiaryTodayFlowTest {

    private fun repo(timezone: String?): NutritionRepository =
        TestRepos.nutrition().apply {
            if (timezone != null) updateSettings { it.copy(timezone = timezone) }
        }

    @Test
    fun `the day key flips at the zone midnight, not the UTC midnight`() {
        // 23:30 UTC is still March 10 in UTC but already March 11 in Berlin (CET, +1)
        // and still March 10 in New York (EDT, -4).
        val lateUtc = "2026-03-10T23:30:00Z"
        assertEquals("2026-03-10", dayKeyOrNull(lateUtc, ZoneId.of("UTC")))
        assertEquals("2026-03-11", dayKeyOrNull(lateUtc, ZoneId.of("Europe/Berlin")))
        assertEquals("2026-03-10", dayKeyOrNull(lateUtc, ZoneId.of("America/New_York")))
        // Half an hour later every zone east of UTC-0:30 has rolled over.
        val pastUtcMidnight = "2026-03-11T00:30:00Z"
        assertEquals("2026-03-11", dayKeyOrNull(pastUtcMidnight, ZoneId.of("UTC")))
        assertEquals("2026-03-10", dayKeyOrNull(pastUtcMidnight, ZoneId.of("America/New_York")))
    }

    @Test
    fun `todayFlow seeds with today in the repo zone`() = runTest {
        val repo = repo("UTC")
        val flow = repo.todayFlow(backgroundScope)
        assertEquals(todayInTz(ZoneId.of("UTC")), flow.value)
        flow.test {
            assertEquals(todayInTz(ZoneId.of("UTC")), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `the seeded day follows the profile timezone across the date line`() = runTest {
        // UTC+14 and UTC-11 are 25 hours apart: their local dates can never coincide.
        val east = repo("Pacific/Kiritimati")
        val west = repo("Pacific/Midway")
        val eastToday = east.todayFlow(backgroundScope).value
        val westToday = west.todayFlow(backgroundScope).value
        assertEquals(todayInTz(ZoneId.of("Pacific/Kiritimati")), eastToday)
        assertEquals(todayInTz(ZoneId.of("Pacific/Midway")), westToday)
        assertNotEquals(eastToday, westToday)
    }

    @Test
    fun `an invalid stored timezone falls back to the system zone`() = runTest {
        val repo = repo("Not/AZone")
        assertEquals(todayInTz(ZoneId.systemDefault()), repo.todayFlow(backgroundScope).value)
    }

    @Test
    fun `the rollover loop keeps the value on the wall-clock day`() = runTest {
        val repo = repo("UTC")
        val flow = repo.todayFlow(backgroundScope)
        backgroundScope.launch { flow.collect {} }
        runCurrent()

        // Virtual time cannot move the hardcoded wall clock: the loop wakes past the
        // simulated midnight, recomputes, and must still mirror the real current day.
        advanceTimeBy(48.hours)
        runCurrent()
        assertEquals(todayInTz(ZoneId.of("UTC")), flow.value)
    }
}
