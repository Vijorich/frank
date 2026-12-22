package app.frank.nutritionui

import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import app.frank.db.TestDb
import app.frank.db.TestStores
import app.frank.health.HealthProfileRepository
import app.frank.nutrition.GoalLimit
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.TestRepos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Turbine coverage for [GoalsEditorViewModel]. The form widgets mutate the
 * [app.frank.goals.GoalForm] snapshot state directly, so tests push
 * [Snapshot.sendApplyNotifications] after an edit, mirroring a frame in the UI.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class GoalsEditorViewModelTest {

    private val main = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(main)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun repos(
        nutritionFault: (() -> Unit)? = null,
        profileFault: (() -> Unit)? = null,
    ): Pair<NutritionRepository, HealthProfileRepository> =
        TestRepos.nutrition(faultInjector = nutritionFault) to
            HealthProfileRepository(TestStores.health(TestDb.inMemory(), faultInjector = profileFault))

    private fun vm(
        repo: NutritionRepository,
        profile: HealthProfileRepository,
        handle: SavedStateHandle = SavedStateHandle(),
    ) = GoalsEditorViewModel(repo, profile, handle)

    @Test
    fun `seeding an empty form does not make it dirty`() = runTest {
        val (repo, profile) = repos()
        val vm = vm(repo, profile)
        vm.state.test {
            val s = awaitItem()
            assertFalse(s.dirty)
            assertTrue(s.saveEnabled)
            assertFalse(s.discardOpen)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `editing a field marks the state dirty and invalid input disables save`() = runTest {
        val (repo, profile) = repos()
        repo.setGoals { it.copy(dailyCalories = 1800.0) }
        val vm = vm(repo, profile)
        vm.state.test {
            assertFalse(awaitItem().dirty)
            vm.form.calories = "2000"
            Snapshot.sendApplyNotifications()
            val dirty = awaitItem()
            assertTrue(dirty.dirty)
            assertTrue(dirty.saveEnabled)

            vm.form.calories = "not-a-number"
            Snapshot.sendApplyNotifications()
            val invalid = awaitItem()
            assertTrue(invalid.dirty)
            assertFalse(invalid.saveEnabled)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `save persists the goals, clears dirty and emits navigate back`() = runTest {
        val (repo, profile) = repos()
        repo.setGoals { it.copy(dailyCalories = 1800.0) }
        val vm = vm(repo, profile)
        vm.form.calories = "2100"
        Snapshot.sendApplyNotifications()

        vm.effects.test {
            vm.save()
            assertEquals(GoalsEditorEffect.NavigateBack, awaitItem())
        }
        assertEquals(2100.0, repo.goals.value.dailyCalories!!, 0.0)
        vm.state.test {
            assertFalse(awaitItem().dirty)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `save checks both writers and retry flushes both before navigating`() = runTest {
        val armed = AtomicBoolean(false)
        val (repo, profile) = repos(
            nutritionFault = { if (armed.get()) throw IOException("nutrition write failed") },
            profileFault = { if (armed.get()) throw IOException("profile write failed") },
        )
        repo.setGoals { it.copy(dailyCalories = 1800.0) }
        val vm = vm(repo, profile)
        vm.form.calories = "2100"
        Snapshot.sendApplyNotifications()
        armed.set(true)
        vm.form.updateProfile { it.copy(heightCm = 180f) }

        vm.save()
        vm.state.test {
            var current = awaitItem()
            while (!current.writeFailed) current = awaitItem()
            cancelAndIgnoreRemainingEvents()
        }
        assertTrue(repo.lastWriteFailed.value)
        assertTrue(profile.lastWriteFailed.value)
        vm.effects.test { expectNoEvents() }

        armed.set(false)
        vm.effects.test {
            vm.save()
            assertEquals(GoalsEditorEffect.NavigateBack, awaitItem())
        }
        assertFalse(repo.lastWriteFailed.value)
        assertFalse(profile.lastWriteFailed.value)
        assertFalse(vm.state.value.writeFailed)
    }

    @Test
    fun `leaving a dirty form asks to discard and confirming navigates back`() = runTest {
        val (repo, profile) = repos()
        repo.setGoals { it.copy(dailyCalories = 1800.0) }
        val vm = vm(repo, profile)
        vm.form.calories = "2000"
        Snapshot.sendApplyNotifications()

        vm.state.test {
            assertTrue(awaitItem().dirty)
            vm.requestLeave()
            assertTrue(awaitItem().discardOpen)
            vm.dismissDiscard()
            assertFalse(awaitItem().discardOpen)
            cancelAndIgnoreRemainingEvents()
        }

        vm.effects.test {
            vm.requestLeave()
            vm.confirmDiscard()
            assertEquals(GoalsEditorEffect.NavigateBack, awaitItem())
        }
        assertFalse(vm.state.value.discardOpen)
        // A re-entered entry must not show the discarded edit as live/dirty.
        assertEquals("1800", vm.form.calories)
        assertFalse(vm.state.value.dirty)
    }

    @Test
    fun `leaving a clean form navigates back without a dialog`() = runTest {
        val (repo, profile) = repos()
        repo.setGoals { it.copy(dailyCalories = 1800.0) }
        val vm = vm(repo, profile)
        vm.effects.test {
            vm.requestLeave()
            assertEquals(GoalsEditorEffect.NavigateBack, awaitItem())
        }
        assertFalse(vm.state.value.discardOpen)
    }

    @Test
    fun `discard after VM recreation restores the opening profile baseline`() = runTest {
        val (repo, profile) = repos()
        profile.update { it.copy(heightCm = 170f) }
        val handle = SavedStateHandle()
        val first = vm(repo, profile, handle)
        first.form.updateProfile { it.copy(heightCm = 182f) }
        Snapshot.sendApplyNotifications()
        assertEquals(182f, profile.profile.value.heightCm)

        val restored = vm(repo, profile, handle)
        restored.confirmDiscard()
        assertEquals(170f, profile.profile.value.heightCm)
    }

    @Test
    fun `the draft survives a VM recreation through the saved state handle`() = runTest {
        val (repo, profile) = repos()
        repo.setGoals { it.copy(dailyCalories = 1800.0) }
        val handle = SavedStateHandle()
        val first = vm(repo, profile, handle)
        first.form.calories = "2222"
        first.form.water = "3000"
        first.form.sodium = "1500"
        first.form.calorieFloorKcal = 1672.0
        first.form.effectivePaceKg = -0.388
        first.form.hardCeilings = setOf(GoalLimit.CALORIES, GoalLimit.SODIUM)
        Snapshot.sendApplyNotifications()

        val second = vm(repo, profile, handle)
        assertEquals(setOf(GoalLimit.CALORIES, GoalLimit.SODIUM), second.form.hardCeilings)
        assertEquals("2222", second.form.calories)
        assertEquals("3000", second.form.water)
        assertEquals("1500", second.form.sodium)
        assertEquals(1672.0, second.form.calorieFloorKcal!!, 0.0)
        assertEquals(-0.388, second.form.effectivePaceKg!!, 1e-6)
        Snapshot.sendApplyNotifications()
        assertTrue(second.state.value.dirty)
    }
}
