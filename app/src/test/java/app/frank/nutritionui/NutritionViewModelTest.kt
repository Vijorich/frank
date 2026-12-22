package app.frank.nutritionui

import app.frank.todayNoonIso

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.cash.turbine.test
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.health.ActivityLevel
import app.frank.health.GoalDirection
import app.frank.health.HealthProfileRepository
import app.frank.health.Sex
import app.frank.household.HouseholdRepository
import app.frank.household.MealSlot
import app.frank.household.MenuPlanSlotStatus
import app.frank.nutrition.GoalLimit
import app.frank.nutrition.GoalsAdvice
import app.frank.nutrition.Meal
import app.frank.nutrition.MealItemInput
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.diaryDayKey
import app.frank.nutrition.todayInTz
import app.frank.nutrition.TestRepos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.file.Files
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class NutritionViewModelTest {

    private val main = UnconfinedTestDispatcher()
    private val viewModels = ViewModelStore()
    private var vmCount = 0

    @Before
    fun setUp() {
        Dispatchers.setMain(main)
    }

    @After
    fun tearDown() {
        // Cancel every viewModelScope before Main is replaced: a live job touching
        // Main during reset/setMain is the Robolectric Dispatchers.Main race.
        viewModels.clear()
        Dispatchers.resetMain()
    }

    private fun nutritionRepo(): NutritionRepository =
        // Water dialog/deep-link tests are tracking surfaces: keep them on.
        TestRepos.nutrition()
            .apply { updateSettings { it.copy(waterTrackingEnabled = true) } }

    private fun householdRepo(): HouseholdRepository {
        val dir = Files.createTempDirectory("nutrition-vm").toFile()
        return HouseholdRepository(
            TestStores.household(TestDb.forDir(dir)),
            zone = { ZoneId.of("UTC") })
    }

    private fun meal(
        repo: NutritionRepository,
        description: String = "Овсянка",
    ): Meal {
        val fields = NutritionRepository.MealFields(
            description = description,
            mealType = "breakfast",
            calories = 350.0,
            proteinG = 12.0,
            carbsG = 50.0,
            fatG = 8.0,
            fiberG = null,
            sugarG = null,
            caffeineMg = null,
            notes = null,
        )
        return repo.logMeal(
            fields,
            todayNoonIso(),
            idempotencyKey = "vm-$description"
        ).meal
    }

    private fun vm(
        repo: NutritionRepository = nutritionRepo(),
        household: HouseholdRepository? = null,
        profileRepo: HealthProfileRepository? = null,
        initialDate: String? = null,
        openAction: String? = null,
        handle: SavedStateHandle = SavedStateHandle(
            mapOf(
                NutritionViewModel.KEY_DATE to initialDate,
                NutritionViewModel.KEY_OPEN_ACTION to openAction,
            ).filterValues { it != null },
        ),
    ): NutritionViewModel {
        val deps = NutritionScreenDeps(repo, household, profileRepo)
        return ViewModelProvider(
            viewModels,
            viewModelFactory { initializer { NutritionViewModel(deps, handle) } },
        )["nutritionVm${vmCount++}", NutritionViewModel::class.java]
    }

    private fun profileRepo(): HealthProfileRepository =
        HealthProfileRepository(TestStores.health(TestDb.inMemory())).apply {
            update {
                it.copy(
                    heightCm = 175f,
                    birthDateIso = LocalDate.now().minusYears(30).toString(),
                    sex = Sex.MALE,
                    activityLevel = ActivityLevel.SEDENTARY,
                    goalDirection = GoalDirection.LOSE,
                )
            }
        }

    /** Goals whose anchor date is [weeksAgo]: the first write stamps today, the
     *  second moves the stamp back (SettingsOps only re-stamps on a target change). */
    private fun anchoredGoals(repo: NutritionRepository, weeksAgo: Long, kcal: Double) {
        val setDay = LocalDate.now(repo.zone()).minusWeeks(weeksAgo)
        repo.setGoals {
            it.copy(
                dailyCalories = kcal,
                dailyProteinG = 150.0,
                dailyFatG = 70.0,
                dailyCarbsG = 100.0,
                weeklyWeightChangeKg = -0.5,
                targetWeightG = 80_000.0,
            )
        }
        repo.setGoals { it.copy(targetSetDateIso = setDay.toString()) }
    }

    @Test
    fun `a stale goal surfaces recalibration advice and applying it refreshes the targets`() =
        runTest {
            val repo = nutritionRepo()
            val profile = profileRepo()
            val setDay = LocalDate.now(repo.zone()).minusWeeks(4)
            repo.logWeight(90_000.0, setDay.atTime(8, 0).atZone(repo.zone()).toInstant().toString())
            repo.logWeight(84_000.0, todayNoonIso())
            anchoredGoals(repo, weeksAgo = 4, kcal = 1800.0)
            repo.setGoals { it.copy(hardCeilings = listOf(GoalLimit.CALORIES)) }

            val vm = vm(repo = repo, profileRepo = profile)
            vm.state.test {
                assertTrue(awaitItem().advisor is GoalsAdvice.Recalibrate)
                cancelAndIgnoreRemainingEvents()
            }

            vm.applyAdvice()
            val goals = repo.goals.value
            assertEquals(LocalDate.now(repo.zone()).toString(), goals.targetSetDateIso)
            // Protein re-derived for the new 84 kg body at 1.8 g/kg in a deficit.
            assertEquals(151.0, goals.dailyProteinG!!, 0.0)
            assertEquals(-0.5, goals.weeklyWeightChangeKg!!, 0.0)
            assertEquals(listOf(GoalLimit.CALORIES), goals.hardCeilings)
            vm.state.test {
                assertNull(awaitItem().advisor)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `dismissing advice mutes it until the anchor moves`() = runTest {
        val repo = nutritionRepo()
        val setDay = LocalDate.now(repo.zone()).minusWeeks(4)
        repo.logWeight(90_000.0, setDay.atTime(8, 0).atZone(repo.zone()).toInstant().toString())
        repo.logWeight(84_000.0, todayNoonIso())
        anchoredGoals(repo, weeksAgo = 4, kcal = 1800.0)

        val vm = vm(repo = repo, profileRepo = profileRepo())
        vm.state.test {
            assertTrue(awaitItem().advisor is GoalsAdvice.Recalibrate)
            cancelAndIgnoreRemainingEvents()
        }
        vm.dismissAdvice()
        assertEquals("recalibrate:$setDay", repo.settings.value.advisorMutedSignature)
        vm.state.test {
            assertNull(awaitItem().advisor)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a flat trend with adherent intake offers a calorie nudge`() = runTest {
        val repo = nutritionRepo()
        val zone = repo.zone()
        val threeWeeksAgo = LocalDate.now(zone).minusWeeks(3)
        repo.logWeight(84_000.0, threeWeeksAgo.atTime(8, 0).atZone(zone).toInstant().toString())
        repo.logWeight(84_000.0, todayNoonIso())
        for (day in 0 until 14) {
            val at =
                LocalDate.now(zone).minusDays(day.toLong()).atTime(13, 0).atZone(zone).toInstant()
            repo.logMeal(
                NutritionRepository.MealFields(
                    description = "lunch $day",
                    mealType = "lunch",
                    calories = 1950.0,
                    proteinG = null,
                    carbsG = null,
                    fatG = null,
                    fiberG = null,
                    sugarG = null,
                    caffeineMg = null,
                    notes = null,
                ),
                at.toString(),
                idempotencyKey = "plateau-$day",
            )
        }
        anchoredGoals(repo, weeksAgo = 4, kcal = 2000.0)

        val vm = vm(repo = repo, profileRepo = profileRepo())
        vm.state.test {
            val advice = awaitItem().advisor
            assertTrue(advice is GoalsAdvice.Plateau)
            assertEquals(-125, (advice as GoalsAdvice.Plateau).suggestedKcalDelta)
            cancelAndIgnoreRemainingEvents()
        }

        vm.applyAdvice()
        val goals = repo.goals.value
        assertEquals(1875.0, goals.dailyCalories!!, 0.0)
        // Carbs absorb the delta: (1875 - 150x4 - 70x9) / 4.
        assertEquals(161.25, goals.dailyCarbsG!!, 0.001)
        assertEquals(LocalDate.now(zone).toString(), goals.targetSetDateIso)
    }

    @Test
    fun `a plateau nudge never pushes carbs under the RDA`() = runTest {
        val repo = nutritionRepo()
        val zone = repo.zone()
        val setDay = LocalDate.now(zone).minusWeeks(4)
        repo.logWeight(
            84_000.0,
            LocalDate.now(zone).minusWeeks(3).atTime(8, 0).atZone(zone).toInstant().toString()
        )
        repo.logWeight(84_000.0, todayNoonIso())
        for (day in 0 until 14) {
            val at =
                LocalDate.now(zone).minusDays(day.toLong()).atTime(13, 0).atZone(zone).toInstant()
            repo.logMeal(
                NutritionRepository.MealFields(
                    description = "lunch $day",
                    mealType = "lunch",
                    calories = 1450.0,
                    proteinG = null,
                    carbsG = null,
                    fatG = null,
                    fiberG = null,
                    sugarG = null,
                    caffeineMg = null,
                    notes = null,
                ),
                at.toString(),
                idempotencyKey = "tight-$day",
            )
        }
        // 150 g protein + 40 g fat + 135 g carbs == 1500 kcal: a -125 kcal nudge
        // would drop carbs to 104 g, under the 130 g RDA, so it must be blocked.
        repo.setGoals {
            it.copy(
                dailyCalories = 1500.0,
                dailyProteinG = 150.0,
                dailyFatG = 40.0,
                dailyCarbsG = 135.0,
                weeklyWeightChangeKg = -0.5,
                targetWeightG = 80_000.0,
            )
        }
        repo.setGoals { it.copy(targetSetDateIso = setDay.toString()) }

        val vm = vm(repo = repo, profileRepo = profileRepo())
        vm.state.test {
            assertTrue(awaitItem().advisor is GoalsAdvice.Plateau)
            cancelAndIgnoreRemainingEvents()
        }
        vm.applyAdvice()
        assertEquals(1500.0, repo.goals.value.dailyCalories!!, 0.0)
        assertEquals(135.0, repo.goals.value.dailyCarbsG!!, 0.001)
    }

    @Test
    fun `initial state shows today with an empty diary`() = runTest {
        val vm = vm()
        vm.state.test {
            val state = awaitItem()
            assertEquals(todayInTz(state.zone), state.date)
            assertTrue(state.dayMeals.isEmpty())
            assertEquals(0, state.waterMl)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `water reminder deep link opens the water dialog`() = runTest {
        val vm = vm(openAction = app.frank.nav.NutritionOpenAction.WATER)
        vm.state.test {
            assertTrue(awaitItem().dialogs.addingWater)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `meal reminder deep link opens the meal dialog`() = runTest {
        val vm = vm(openAction = app.frank.nav.NutritionOpenAction.MEAL)
        vm.state.test {
            assertTrue(awaitItem().dialogs.addingMeal)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `initialDate from navigation pins the selected date`() = runTest {
        val vm = vm(initialDate = "2030-01-02")
        vm.state.test {
            assertEquals("2030-01-02", awaitItem().date)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `setDate pins the date`() = runTest {
        val vm = vm()
        vm.state.test {
            awaitItem()
            vm.setDate("2030-01-02")
            assertEquals("2030-01-02", awaitItem().date)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a calendar-invalid deep-link date falls back to today`() = runTest {
        // "2026-02-30" fits the widget payload's date shape but no such day exists;
        // LocalDate.parse behind the day navigation and the picker would crash.
        val vm = vm(initialDate = "2026-02-30")
        vm.state.test {
            val state = awaitItem()
            assertEquals(todayInTz(state.zone), state.date)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `setDate with a calendar-invalid date falls back to today`() = runTest {
        val vm = vm()
        vm.state.test {
            awaitItem()
            // A different valid day first: the invalid one resolves back to today, and a
            // StateFlow does not re-emit a value equal to the current one.
            vm.setDate("2026-02-27")
            assertEquals("2026-02-27", awaitItem().date)
            vm.setDate("2026-02-30")
            val state = awaitItem()
            assertEquals(todayInTz(state.zone), state.date)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `dialog flags round-trip through the state`() = runTest {
        val vm = vm()
        vm.state.test {
            awaitItem()
            vm.setAddingMeal(true)
            assertTrue(awaitItem().dialogs.addingMeal)
            vm.setAddingMeal(false)
            assertTrue(awaitItem().dialogs.addingMeal.not())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `deleteMeal removes the meal and undo restores it with the same id`() = runTest {
        val repo = nutritionRepo()
        val target = meal(repo)
        val vm = vm(repo)
        vm.effects.test {
            vm.deleteMeal(target)
            val effect = awaitItem() as NutritionEffect.MealDeleted
            assertEquals(target.id, effect.meal.id)
            assertTrue(repo.meals.value.none { it.id == target.id })
            vm.undoDeleteMeal(effect.meal)
            assertTrue(repo.meals.value.any { it.id == target.id })
        }
    }

    @Test
    fun `a manual save offers undo through a MealLogged effect`() = runTest {
        val repo = nutritionRepo()
        val target = meal(repo)
        val vm = vm(repo)

        vm.effects.test {
            vm.onManualMealSaved(NutritionRepository.LoggedMeal(target, deduplicated = false))
            assertTrue(awaitItem() is NutritionEffect.MealLogged)
            cancelAndIgnoreRemainingEvents()
        }

        // A deduplicated write was already logged before this save: undoing it
        // would delete the pre-existing meal, so no undo is offered.
        vm.effects.test {
            vm.onManualMealSaved(NutritionRepository.LoggedMeal(target, deduplicated = true))
            expectNoEvents()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `duplicateMeal preserves parent macros over item sums and undo removes only the copy`() = runTest {
        val repo = nutritionRepo()
        val zone = repo.zone()
        val yesterday = LocalDate.now(zone).minusDays(1)
            .atTime(9, 0).atZone(zone).toInstant().toString()
        val logged = repo.logMeal(
            NutritionRepository.MealFields(
                description = "Chicken and rice",
                mealType = "lunch",
                calories = null,
                proteinG = null,
                carbsG = null,
                fatG = null,
                fiberG = null,
                sugarG = null,
                caffeineMg = null,
                notes = "extra sauce",
                items = listOf(
                    MealItemInput(
                        name = "Chicken",
                        grams = 150.0,
                        calories = 250.0,
                        proteinG = 46.0,
                        carbsG = 0.0,
                        fatG = 5.0,
                        fiberG = 0.0,
                        sugarG = 0.0,
                        caffeineMg = 0.0,
                        sodiumMg = 110.0,
                        saturatedFatG = 1.5,
                        addedSugarG = 0.0,
                    ),
                    MealItemInput(
                        name = "Rice",
                        grams = 200.0,
                        calories = 260.0,
                        proteinG = 5.0,
                        carbsG = 56.0,
                        fatG = 0.6,
                        fiberG = 1.2,
                        sugarG = 0.2,
                        caffeineMg = 0.0,
                        sodiumMg = 2.0,
                        saturatedFatG = 0.1,
                        addedSugarG = 0.0,
                    ),
                ),
            ),
            yesterday,
            idempotencyKey = "orig",
        ).meal
        // The meal dialog's macro edits and coach updates can leave the parent totals
        // diverging from the item sums; the duplicate must reproduce the stored parent.
        val original = repo.updateMeal(logged.id) {
            it.copy(
                calories = 612.0,
                proteinG = 40.0,
                carbsG = 60.0,
                fatG = 12.0,
                fiberG = 7.0,
                sugarG = 5.0,
                caffeineMg = 15.0,
                sodiumMg = 700.0,
                saturatedFatG = 2.5,
                addedSugarG = 1.5,
            )
        }!!
        val originalItems = repo.mealItemsFor(original.id)
        assertEquals(510.0, originalItems.sumOf { it.calories ?: 0.0 }, 0.0)
        assertEquals(612.0, original.calories!!, 0.0)
        val before = Instant.now()
        val vm = vm(repo)

        vm.effects.test {
            vm.duplicateMeal(original)
            val effect = awaitItem() as NutritionEffect.MealLogged
            val after = Instant.now()
            val copy = effect.meal

            assertNotEquals(original.id, copy.id)
            assertEquals("Chicken and rice", copy.description)
            assertEquals("lunch", copy.mealType)
            assertEquals("extra sauce", copy.notes)
            // Parent macros are preserved verbatim, not recomputed from the item rows.
            assertEquals(612.0, copy.calories!!, 0.0)
            assertEquals(40.0, copy.proteinG!!, 0.0)
            assertEquals(60.0, copy.carbsG!!, 0.0)
            assertEquals(12.0, copy.fatG!!, 0.0)
            assertEquals(7.0, copy.fiberG!!, 0.0)
            assertEquals(5.0, copy.sugarG!!, 0.0)
            assertEquals(15.0, copy.caffeineMg!!, 0.0)
            assertEquals(700.0, copy.sodiumMg!!, 0.0)
            assertEquals(2.5, copy.saturatedFatG!!, 0.0)
            assertEquals(1.5, copy.addedSugarG!!, 0.0)
            assertEquals(todayInTz(zone), copy.diaryDayKey(zone))
            val loggedAt = Instant.parse(copy.loggedAtIso)
            assertFalse(loggedAt.isBefore(before))
            assertFalse(loggedAt.isAfter(after))

            // Item rows are copied with all fields and sortIndex, under fresh ids.
            val copyItems = repo.mealItemsFor(copy.id)
            assertEquals(originalItems.size, copyItems.size)
            assertEquals(
                originalItems.map { it.copy(id = "", mealId = "") },
                copyItems.map { it.copy(id = "", mealId = "") },
            )
            assertTrue(copyItems.none { item -> originalItems.any { it.id == item.id } })
            assertEquals(original, repo.meals.value.single { it.id == original.id })
            assertEquals(originalItems, repo.mealItemsFor(original.id))

            // The existing MealLogged undo path deletes the new copy only.
            vm.deleteMeal(copy)
            awaitItem()
            assertTrue(repo.meals.value.none { it.id == copy.id })
            assertEquals(original, repo.meals.value.single())
            assertEquals(originalItems, repo.mealItemsFor(original.id))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `duplicateMeal copies a meal with no item rows`() = runTest {
        val repo = nutritionRepo()
        val original = repo.logMeal(
            NutritionRepository.MealFields(
                description = "Oatmeal",
                mealType = "breakfast",
                calories = 350.0,
                proteinG = 12.0,
                carbsG = 50.0,
                fatG = 8.0,
                fiberG = 6.0,
                sugarG = 4.0,
                caffeineMg = 0.0,
                sodiumMg = 120.0,
                notes = "with berries",
            ),
            todayNoonIso(),
            idempotencyKey = "orig-no-items",
        ).meal
        assertTrue(repo.mealItemsFor(original.id).isEmpty())
        val vm = vm(repo)

        vm.effects.test {
            vm.duplicateMeal(original)
            val copy = (awaitItem() as NutritionEffect.MealLogged).meal

            assertNotEquals(original.id, copy.id)
            assertNotEquals(original.idempotencyKey, copy.idempotencyKey)
            assertEquals(
                original.copy(
                    id = copy.id,
                    loggedAtIso = copy.loggedAtIso,
                    idempotencyKey = copy.idempotencyKey,
                ),
                copy,
            )
            assertTrue(repo.mealItemsFor(copy.id).isEmpty())
            assertEquals(original, repo.meals.value.single { it.id == original.id })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `duplicateMeal failure emits a failure effect and leaves the original untouched`() = runTest {
        val repo = nutritionRepo()
        val original = meal(repo)
        val vm = vm(repo)
        repo.deleteMeal(original.id)

        vm.effects.test {
            vm.duplicateMeal(original)
            assertEquals(NutritionEffect.MealDuplicateFailed, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
        assertTrue(repo.meals.value.isEmpty())
    }

    @Test
    fun `applyAdvice emits the prior goals and undo restores them`() = runTest {
        val repo = nutritionRepo()
        val setDay = LocalDate.now(repo.zone()).minusWeeks(4)
        repo.logWeight(90_000.0, setDay.atTime(8, 0).atZone(repo.zone()).toInstant().toString())
        repo.logWeight(84_000.0, todayNoonIso())
        anchoredGoals(repo, weeksAgo = 4, kcal = 1800.0)

        val vm = vm(repo = repo, profileRepo = profileRepo())
        vm.state.test {
            assertTrue(awaitItem().advisor is GoalsAdvice.Recalibrate)
            cancelAndIgnoreRemainingEvents()
        }

        vm.effects.test {
            val prior = repo.goals.value
            vm.applyAdvice()
            val effect = awaitItem() as NutritionEffect.GoalsUpdated
            assertEquals(prior, effect.prior)
            // The write landed: the recalibration changed the protein target.
            assertNotEquals(prior.dailyProteinG, repo.goals.value.dailyProteinG)
            vm.undoApplyAdvice(effect.prior)
            assertEquals(prior, repo.goals.value)
        }
    }

    @Test
    fun `ghost log emits an undo effect`() = runTest {
        val repo = nutritionRepo()
        val household = householdRepo()
        val today = todayInTz(repo.zone())
        household.setPlanSlot(today, MealSlot.SNACK, productName = "Йогурт")
        val slotBefore = household.planFor(today).first()

        val vm = vm(repo, household)
        vm.logGhost(slotBefore.id, "Йогурт", 1, null)

        val loggedMeal = repo.meals.value.single()
        vm.effects.test {
            val effect = awaitItem() as NutritionEffect.GhostLogged
            assertEquals("Йогурт", effect.mealDescription)
            assertEquals(slotBefore.id, effect.undo.slotId)
            assertEquals(loggedMeal.id, effect.undo.mealId)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `undoGhostLog deletes the meal and restores the slot`() = runTest {
        val repo = nutritionRepo()
        val household = householdRepo()
        val today = todayInTz(repo.zone())
        household.setPlanSlot(today, MealSlot.SNACK, productName = "Йогурт")
        val slotBefore = household.planFor(today).first()

        val vm = vm(repo, household)
        vm.logGhost(slotBefore.id, "Йогурт", 1, null)

        val effect =
            vm.effects.first { it is NutritionEffect.GhostLogged } as NutritionEffect.GhostLogged
        vm.undoGhostLog(effect.undo)

        assertTrue(repo.meals.value.isEmpty())
        val restored = household.planFor(today).first()
        assertEquals(MenuPlanSlotStatus.PLANNED, restored.status)
        assertEquals(slotBefore.id, restored.id)
        org.junit.Assert.assertNotNull(restored.productId)
    }

    @Test
    fun `open water dialog survives recreation and dismissal clears the saved flag`() = runTest {
        val repo = nutritionRepo()
        val handle = SavedStateHandle()
        vm(repo, handle = handle).setAddingWater(true)

        vm(repo, handle = handle).state.test {
            assertTrue(awaitItem().dialogs.addingWater)
            cancelAndIgnoreRemainingEvents()
        }

        vm(repo, handle = handle).setAddingWater(false)
        vm(repo, handle = handle).state.test {
            assertFalse(awaitItem().dialogs.addingWater)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `open meal dialogs survive a VM recreation through the saved state`() = runTest {
        val repo = nutritionRepo()
        val logged = meal(repo)

        val editHandle = SavedStateHandle()
        vm(repo, handle = editHandle).editMeal(logged)
        vm(repo, handle = editHandle).state.test {
            assertEquals(logged.id, awaitItem().dialogs.editingMeal?.id)
            cancelAndIgnoreRemainingEvents()
        }

        val addHandle = SavedStateHandle()
        vm(repo, handle = addHandle).setAddingMeal(true)
        vm(repo, handle = addHandle).state.test {
            assertTrue(awaitItem().dialogs.addingMeal)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
