package app.frank.nutritionui

import app.cash.turbine.test
import androidx.lifecycle.viewModelScope
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.health.HealthProfileRepository
import app.frank.nutrition.MetricKind
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.todayInTz
import app.frank.nutrition.TestRepos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * The analytics window always ends today. A future-dated first entry (legacy data —
 * the measurement pickers now refuse future dates) used to start the window after its
 * own end, which built an empty bucket list and crashed the sections reading
 * buckets.first()/last().
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class AnalyticsViewModelTest {

    private val main = UnconfinedTestDispatcher()
    private val vms = mutableListOf<AnalyticsViewModel>()

    @Before
    fun setUp() {
        Dispatchers.setMain(main)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun vmRunTest(
        block: suspend kotlinx.coroutines.test.TestScope.() -> Unit,
    ): kotlinx.coroutines.test.TestResult =
        kotlinx.coroutines.test.runTest {
            try {
                block()
            } finally {
                vms.forEach { it.viewModelScope.cancel() }
                vms.clear()
            }
        }

    private fun nutritionRepo(): NutritionRepository =
        TestRepos.nutrition()

    private fun profileRepo(): HealthProfileRepository =
        HealthProfileRepository(TestStores.health(TestDb.inMemory()))

    private fun logCalories(repo: NutritionRepository, calories: Double?, loggedAtIso: String) {
        repo.logMeal(
            NutritionRepository.MealFields(
                description = "Meal $loggedAtIso",
                mealType = "lunch",
                calories = calories,
                proteinG = null,
                carbsG = null,
                fatG = null,
                fiberG = null,
                sugarG = null,
                caffeineMg = null,
                notes = null,
            ),
            loggedAtIso,
            idempotencyKey = loggedAtIso,
        )
    }

    @Test
    fun `correlations ignore buckets without recorded calories`() = vmRunTest {
        val repo = nutritionRepo()
        val zone = repo.zone()
        val today = LocalDate.now(zone)
        for (day in 0 until 14) {
            val iso = today.minusDays(day.toLong()).atTime(12, 0).atZone(zone).toInstant().toString()
            logCalories(repo, if (day == 0) null else 2000.0 + day * 10, iso)
            repo.logMeasurement(MetricKind.SLEEP_MINUTES, 400.0 + day * 5, iso)
        }

        val vm = AnalyticsViewModel(repo, profileRepo()).also { vms += it }
        vm.state.test {
            assertTrue(awaitItem().correlations.isEmpty())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `correlations keep explicit zero calories but skip missing days`() = vmRunTest {
        val repo = nutritionRepo()
        val zone = repo.zone()
        val today = LocalDate.now(zone)
        for (day in 0 until 15) {
            val iso = today.minusDays(day.toLong()).atTime(12, 0).atZone(zone).toInstant().toString()
            val calories = when (day) {
                0 -> null
                1 -> 0.0
                else -> 2000.0 + day * 10
            }
            logCalories(repo, calories, iso)
            repo.logMeasurement(MetricKind.SLEEP_MINUTES, 400.0 + day * 5, iso)
        }

        val vm = AnalyticsViewModel(repo, profileRepo()).also { vms += it }
        vm.state.test {
            val correlation = awaitItem().correlations.single()
            assertEquals(MetricKind.SLEEP_MINUTES, correlation.metric)
            assertEquals(14, correlation.days)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a future-dated first entry clamps the window to today`() = vmRunTest {
        val repo = nutritionRepo()
        val zone = repo.zone()
        val today = LocalDate.now(zone)
        // The gate is meal records: two meals make the window real before the
        // rogue future-dated weight tries to stretch it past its own end.
        // Distinct instants: the log key is the ISO timestamp, two meals at one
        // instant dedup into a single record.
        logCalories(repo, 1800.0, today.atTime(12, 0).atZone(zone).toInstant().toString())
        logCalories(repo, 400.0, today.atTime(18, 0).atZone(zone).toInstant().toString())
        repo.logWeight(75_000.0, today.plusDays(5).atTime(8, 0).atZone(zone).toInstant().toString())

        val vm = AnalyticsViewModel(repo, profileRepo()).also { vms += it }

        vm.state.test {
            val state = awaitItem()
            assertTrue(state.hasAnyData)
            assertEquals(todayInTz(zone), state.startDate)
            assertEquals(listOf(today.toString()), state.buckets.map { it.date })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `body records alone never open the analytics body`() = vmRunTest {
        val repo = nutritionRepo()
        repo.logWeight(75_000.0, todayNoonIso(repo))
        repo.logMeasurement(MetricKind.SLEEP_MINUTES, 420.0, todayNoonIso(repo))

        val vm = AnalyticsViewModel(repo, profileRepo()).also { vms += it }

        vm.state.test {
            assertFalse(awaitItem().hasAnyData)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `two meals open the analytics body`() = vmRunTest {
        val repo = nutritionRepo()
        val zone = repo.zone()
        val today = LocalDate.now(zone)
        // Distinct instants: the log key is the ISO timestamp.
        logCalories(repo, 1800.0, today.atTime(12, 0).atZone(zone).toInstant().toString())
        logCalories(repo, 400.0, today.atTime(18, 0).atZone(zone).toInstant().toString())

        val vm = AnalyticsViewModel(repo, profileRepo()).also { vms += it }

        vm.state.test {
            assertTrue(awaitItem().hasAnyData)
            cancelAndIgnoreRemainingEvents()
        }
    }

    private fun todayNoonIso(repo: NutritionRepository): String =
        LocalDate.now(repo.zone()).atTime(12, 0).atZone(repo.zone()).toInstant().toString()
}
