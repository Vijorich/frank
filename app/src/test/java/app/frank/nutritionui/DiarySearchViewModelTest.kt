package app.frank.nutritionui

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.NutritionRepository.MealFields
import app.frank.nutrition.TestRepos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DiarySearchViewModelTest {

    private val main = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(main)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun repo(): NutritionRepository =
        TestRepos.nutrition()

    private fun repoWithMeals(): NutritionRepository = repo().apply {
        // Relative to the real clock: the "period" filter counts matches over the last
        // N days of now, so fixed dates go stale (and were bombed once the calendar moved).
        logMeal(
            MealFields("Овсянка", "breakfast", 350.0, 12.0, 50.0, 8.0, null, null, null, null),
            Instant.now().minusSeconds(40L * 24 * 3600).toString(),
            idempotencyKey = "s1",
        )
        logMeal(
            MealFields("Кофе", "snack", 5.0, 0.0, 0.0, 0.0, null, null, 90.0, null),
            Instant.now().minusSeconds(3600).toString(),
            idempotencyKey = "s2",
        )
    }

    @Test
    fun `query narrows results and updates total`() = runTest {
        val vm = DiarySearchViewModel(
            DiarySearchScreenDeps(repoWithMeals()),
            SavedStateHandle(emptyMap())
        )
        vm.state.test {
            awaitItem()
            vm.setQuery("кофе")
            val state = awaitItem()
            assertEquals("кофе", state.query)
            assertEquals(1, state.hits.size)
            assertEquals("Кофе", state.hits.single().meal.description)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `meal type filter narrows results`() = runTest {
        val vm = DiarySearchViewModel(
            DiarySearchScreenDeps(repoWithMeals()),
            SavedStateHandle(emptyMap())
        )
        vm.state.test {
            awaitItem()
            vm.setMealType("snack")
            assertEquals("Кофе", awaitItem().hits.single().meal.description)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `period filter counts matches over the window`() = runTest {
        val vm = DiarySearchViewModel(
            DiarySearchScreenDeps(repoWithMeals()),
            SavedStateHandle(emptyMap())
        )
        vm.state.test {
            awaitItem()
            vm.setPeriod(1)
            val state = awaitItem()
            assertEquals(1, state.period)
            assertEquals(1, state.total)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
