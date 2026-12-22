package app.frank.health

import app.frank.todayNoonIso

import app.cash.turbine.test
import app.frank.awaitUntil
import androidx.test.core.app.ApplicationProvider
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.TestRepos
import app.frank.settings.UiPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * Turbine coverage for the health ViewModels (screen tests only before).
 * The `health today totals follow meal edits` case pins the combine-with-`meals` fix: the snapshot
 * read must re-run on every meals change instead of going stale.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class HealthViewModelsTest {

    private val main = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(main)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }


    private fun uiPrefs(): UiPrefs =
        UiPrefs(ApplicationProvider.getApplicationContext())

    private fun mealFields(description: String, kcal: Double?) = NutritionRepository.MealFields(
        description = description,
        mealType = "breakfast",
        calories = kcal,
        proteinG = null,
        carbsG = null,
        fatG = null,
        fiberG = null,
        sugarG = null,
        caffeineMg = null,
        notes = null,
    )

    @Test
    fun `health today totals follow meal edits`() = runTest {
        val nutrition = TestRepos.nutrition()
        val vm = HealthViewModel(
            HealthScreenDeps(
                HealthProfileRepository(TestStores.health(TestDb.inMemory())),
                nutrition,
                uiPrefs(),
            ),
        )
        val today = LocalDate.now(nutrition.zone()).toString()
        vm.state.test {
            awaitUntil { it.todayTotals.calories == 0.0 }
            nutrition.logMeal(mealFields("Овсянка", 520.0), todayNoonIso(), "k1")
            awaitUntil { it.todayTotals.calories == 520.0 }
            nutrition.updateMeal(nutrition.mealsOn(today).single().id) { it.copy(calories = 300.0) }
            awaitUntil { it.todayTotals.calories == 300.0 }
        }
    }

    @Test
    fun `health today water follows water edits`() = runTest {
        val nutrition = TestRepos.nutrition()
        val vm = HealthViewModel(
            HealthScreenDeps(
                HealthProfileRepository(TestStores.health(TestDb.inMemory())),
                nutrition,
                uiPrefs(),
            ),
        )
        vm.state.test {
            awaitUntil { it.todayWaterMl == 0 }
            nutrition.logWater(500, todayNoonIso(), "w1")
            awaitUntil { it.todayWaterMl == 500 }
        }
    }

    @Test
    fun `profile detail logs weight and updates profile name`() = runTest {
        val nutrition = TestRepos.nutrition()
        val health = HealthProfileRepository(TestStores.health(TestDb.inMemory()))
        val vm = ProfileDetailViewModel(ProfileDetailScreenDeps(health, nutrition, uiPrefs()))
        vm.state.test {
            awaitUntil { it.currentWeightKg == null }
            nutrition.logWeight(82_500.0, todayNoonIso(), "w1")
            awaitUntil { it.currentWeightKg == 82.5f }
            vm.updateProfile { it.copy(name = "Виктор") }
            awaitUntil { it.profile.name == "Виктор" }
        }
    }
}
