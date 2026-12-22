package app.frank.notify

import android.content.Context
import android.os.Bundle
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import app.frank.awaitUntil
import app.frank.nutrition.NutritionGoals
import app.frank.nutrition.NutritionSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Turbine coverage for [RemindersViewModel] (screen tests only before). The
 * store is built with a no-op change callback so no real reminders get
 * scheduled on the Robolectric AlarmManager.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class RemindersViewModelTest {

    private val main = UnconfinedTestDispatcher()
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        Dispatchers.setMain(main)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }


    private fun deps() = RemindersScreenDeps(
        goals = MutableStateFlow(NutritionGoals(dailyWaterMl = 2000)),
        nutritionSettings = MutableStateFlow(
            // The water setters are tracking surfaces: keep them under test.
            NutritionSettings(waterTrackingEnabled = true)
        ),
        reminderStore = ReminderSettingsStore(ctx) { _, _ -> },
    )

    private fun vm(savedState: SavedStateHandle = SavedStateHandle()) =
        RemindersViewModel(deps(), savedState)

    /**
     * The saved state a process death hands the next ViewModel: only the encoded
     * value crosses, through a real Bundle, so a value that is not Bundle-safe
     * fails this too.
     */
    private fun restoredHandle(from: SavedStateHandle): SavedStateHandle {
        val raw = from.get<String>(RemindersViewModel.KEY_DIALOG)
        val bundle = Bundle().apply { putString(RemindersViewModel.KEY_DIALOG, raw) }
        val stored = bundle.getString(RemindersViewModel.KEY_DIALOG)
        val saved: Map<String, Any?> = if (stored == null) {
            emptyMap()
        } else {
            mapOf(RemindersViewModel.KEY_DIALOG to stored)
        }
        return SavedStateHandle(saved)
    }

    @Test
    fun `meal editing and snack management update store and close dialogs`() = runTest {
        val vm = vm()
        vm.state.test {
            awaitUntil { it.dailyWaterMl == 2000 }
            vm.setMealEnabled(true)
            awaitUntil { it.settings.mealEnabled }
            vm.open(ReminderDialog.MealTime(0, 9, 30))
            awaitUntil { (it.dialog as? ReminderDialog.MealTime)?.index == 0 }
            vm.confirmMealTime(9, 45)
            // confirm emits the store change before dismissing the dialog — wait for both.
            awaitUntil {
                it.settings.mealTimes[0].hour == 9 && it.settings.mealTimes[0].minute == 45 &&
                    it.dialog == null
            }
            vm.open(ReminderDialog.AddSnack)
            vm.confirmAddSnack(16, 0)
            val withSnack = awaitUntil {
                it.settings.mealTimes.any { m -> m.isSnack && m.hour == 16 } && it.dialog == null
            }
            vm.deleteSnack(withSnack.settings.mealTimes.lastIndex)
            awaitUntil { it.settings.mealTimes.none { m -> m.isSnack } }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `snack delete emits undo effect and undo restores the reminder`() = runTest {
        val vm = vm()
        vm.state.test {
            awaitUntil { it.dailyWaterMl == 2000 }
            vm.setMealEnabled(true)
            vm.confirmAddSnack(16, 0)
            val added = awaitUntil { it.settings.mealTimes.any { m -> m.isSnack } }
            val index = added.settings.mealTimes.indexOfLast { it.isSnack }
            lateinit var effect: RemindersEffect.SnackDeleted
            vm.effects.test {
                vm.deleteSnack(index)
                effect = awaitItem() as RemindersEffect.SnackDeleted
                assertEquals(index, effect.index)
            }
            awaitUntil { it.settings.mealTimes.none { m -> m.isSnack } }
            vm.undoDeleteSnack(effect.index, effect.reminder)
            awaitUntil { it.settings.mealTimes.getOrNull(index) == effect.reminder }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `water weekly and evening round trips`() = runTest {
        val vm = vm()
        vm.state.test {
            awaitUntil { it.settings.waterHours == listOf(10, 14, 17, 20) }
            vm.toggleWaterHour(10)
            awaitUntil { it.settings.waterHours == listOf(14, 17, 20) }
            vm.weeklyToggled(true)
            awaitUntil { it.dialog == ReminderDialog.WeeklyTime }
            vm.confirmWeekly(21, 5)
            val weekly = awaitUntil {
                it.settings.weeklyEnabled && it.settings.weeklyHour == 21 && it.dialog == null
            }
            vm.eveningToggled(true)
            awaitUntil { it.dialog == ReminderDialog.EveningTime }
            vm.confirmEvening(21, 15)
            awaitUntil {
                it.settings.eveningEnabled && it.settings.eveningHour == 21 && it.settings.eveningMinute == 15 &&
                    it.dialog == null
            }
        }
    }

    /** F-23: enabling happens only on picker confirm — cancelling the picker opened
     *  by the toggle leaves the store untouched (the screen reverts its preview). */
    @Test
    fun `picker cancel after toggle on never enables the reminder`() = runTest {
        val vm = vm()
        vm.state.test {
            awaitUntil { it.settings.waterHours == listOf(10, 14, 17, 20) }
            vm.eveningToggled(true)
            awaitUntil { it.dialog == ReminderDialog.EveningTime }
            vm.dismiss()
            awaitUntil { it.dialog == null }
            assertFalse(vm.state.value.settings.eveningEnabled)

            vm.weeklyToggled(true)
            awaitUntil { it.dialog == ReminderDialog.WeeklyTime }
            vm.dismiss()
            awaitUntil { it.dialog == null }
            assertFalse(vm.state.value.settings.weeklyEnabled)

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `measurement, evening prompt, one-shot and pause round trips`() = runTest {
        val vm = vm()
        vm.state.test {
            awaitUntil { it.dailyWaterMl == 2000 }
            val zone = java.time.ZoneId.systemDefault()

            // Measurement previews ON while the picker is open, persists on confirm.
            vm.measurementToggled(true)
            awaitUntil { it.dialog == ReminderDialog.MeasurementTime }
            vm.confirmMeasurement(8, 15, 2)
            val confirmed = awaitUntil { it.dialog == null && it.settings.measurementEnabled }
            assertEquals(8, confirmed.settings.measurementHour)
            assertEquals(15, confirmed.settings.measurementMinute)
            assertEquals(2, confirmed.settings.measurementDayOfWeek)

            vm.setEveningPrompt("Wrap up")
            awaitUntil { it.settings.eveningChatPrompt == "Wrap up" }

            val date = java.time.LocalDate.now(zone).plusDays(1).toString()
            vm.confirmAddOneShot(date, 9, 30, "  Take vitamins  ")
            val withOneShot = awaitUntil { it.settings.oneShots.isNotEmpty() }
            assertEquals("Take vitamins", withOneShot.settings.oneShots.single().message)
            vm.deleteOneShot(withOneShot.settings.oneShots.single().id)
            awaitUntil { it.settings.oneShots.isEmpty() }

            vm.confirmPause(java.time.LocalDate.now(zone).plusDays(2).toString())
            awaitUntil { it.settings.pausedUntil != null }
            vm.resumeNow()
            awaitUntil { it.settings.pausedUntil == null }

            // Toggle-off keeps the time but disarms the check-in.
            vm.measurementToggled(false)
            awaitUntil { !it.settings.measurementEnabled }

            cancelAndIgnoreRemainingEvents()
        }
    }

    /** The four dialogs that used to sit in the screen's `rememberSaveable` flags
     *  must still survive process death, now through the ViewModel's saved state. */
    @Test
    fun `screen-owned dialogs survive process death`() = runTest {
        val screenDeps = deps()
        val variants = listOf(
            ReminderDialog.ChatPrompt,
            ReminderDialog.EveningPrompt,
            ReminderDialog.AddOneShot,
            ReminderDialog.Pause,
        )
        for (dialog in variants) {
            val handle = SavedStateHandle()
            RemindersViewModel(screenDeps, handle).open(dialog)

            val restored = RemindersViewModel(screenDeps, restoredHandle(handle))
            assertEquals(dialog, restored.state.value.dialog)
        }
    }

    @Test
    fun `a dialog payload survives process death`() = runTest {
        val screenDeps = deps()
        val variants = listOf(
            ReminderDialog.MealTime(index = 2, hour = 9, minute = 30),
            ReminderDialog.WaterHour(index = 1, hour = 14),
            // Adding a slot carries no index: the empty field must round trip.
            ReminderDialog.WaterHour(index = null, hour = 20),
        )
        for (dialog in variants) {
            val handle = SavedStateHandle()
            RemindersViewModel(screenDeps, handle).open(dialog)

            val restored = RemindersViewModel(screenDeps, restoredHandle(handle))
            assertEquals(dialog, restored.state.value.dialog)
        }
    }

    @Test
    fun `every dialog variant survives the saved-state round trip`() = runTest {
        val screenDeps = deps()
        val variants = listOf(
            ReminderDialog.AddSnack,
            ReminderDialog.EveningTime,
            ReminderDialog.WeeklyTime,
            ReminderDialog.MeasurementTime,
            ReminderDialog.WaterWake,
            ReminderDialog.WaterSleep,
            ReminderDialog.ChatPrompt,
            ReminderDialog.EveningPrompt,
            ReminderDialog.AddOneShot,
            ReminderDialog.Pause,
            ReminderDialog.MealTime(index = 0, hour = 8, minute = 0),
            ReminderDialog.WaterHour(index = 1, hour = 14),
        )
        for (dialog in variants) {
            val handle = SavedStateHandle()
            RemindersViewModel(screenDeps, handle).open(dialog)

            assertEquals(
                dialog,
                RemindersViewModel(screenDeps, restoredHandle(handle)).state.value.dialog,
            )
        }
    }

    @Test
    fun `dismissing clears the persisted dialog`() = runTest {
        val screenDeps = deps()
        val handle = SavedStateHandle()
        val vm = RemindersViewModel(screenDeps, handle)

        vm.open(ReminderDialog.Pause)
        vm.dismiss()

        assertNull(handle.get<String>(RemindersViewModel.KEY_DIALOG))
        assertNull(RemindersViewModel(screenDeps, restoredHandle(handle)).state.value.dialog)
    }

    @Test
    fun `an unreadable saved dialog restores no dialog`() = runTest {
        val screenDeps = deps()
        assertNull(ReminderDialogCodec.decode(null))
        assertNull(ReminderDialogCodec.decode("v2:chat_prompt"))
        assertNull(ReminderDialogCodec.decode("v1:no_such_dialog"))
        assertNull(ReminderDialogCodec.decode("v1:meal_time:0:9"))
        assertNull(ReminderDialogCodec.decode("v1:water_hour:first:9"))
        assertEquals(ReminderDialog.AddSnack, ReminderDialogCodec.decode("v1:add_snack"))

        val handle = SavedStateHandle(mapOf(RemindersViewModel.KEY_DIALOG to "v1:no_such_dialog"))
        assertNull(RemindersViewModel(screenDeps, handle).state.value.dialog)
    }
}
