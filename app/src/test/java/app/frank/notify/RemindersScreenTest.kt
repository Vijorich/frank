package app.frank.notify

import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RemindersScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private fun freshStore(): ReminderSettingsStore {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        ReminderSettingsStore(context) { _, _ -> }.restore(ReminderSettings())
        return ReminderSettingsStore(context) { _, _ -> }
    }

    private fun setContent(store: ReminderSettingsStore) {
        compose.setContent {
            RemindersScreen(
                onBack = {},
                deps = RemindersScreenDeps(
                    MutableStateFlow(app.frank.nutrition.NutritionGoals(dailyWaterMl = 2000)),
                    // The water section is a tracking surface: keep it visible for
                    // these section tests.
                    MutableStateFlow(app.frank.nutrition.NutritionSettings(waterTrackingEnabled = true)),
                    store,
                ),
            )
        }
    }

    @Test
    fun `water smart toggle is hidden when water reminders are off and shown when enabled`() {
        val store = freshStore()
        setContent(store)
        compose.onNodeWithTag("waterSmartToggle").assertDoesNotExist()
        compose.onNodeWithTag("remindersWaterToggle").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("waterSmartToggle").assertExists()
        assertTrue(store.settings.value.waterSmartEnabled)
    }

    @Test
    fun `smart toggle replaces manual hours with wake and sleep rows`() {
        val store = freshStore()
        store.setWaterSmart(false, 8, 22)
        store.setWater(true, listOf(10, 14, 17))
        setContent(store)
        // Section headers push the water group below the fold: scroll or the tap
        // lands outside the window and silently no-ops.
        compose.onNodeWithTag("waterSmartToggle").performScrollTo().performClick()
        compose.waitForIdle()
        val s = store.settings.value
        assertTrue(s.waterSmartEnabled)
        assertTrue(s.waterEnabled)
        assertEquals(smartWaterHours(2000, 8, 22), s.waterHours)
    }

    @Test
    fun `disabling smart keeps water enabled with persisted hours`() {
        val store = freshStore()
        store.setWaterSmart(true, 8, 22)
        store.setWater(true, listOf(9, 13, 17, 21))
        setContent(store)
        compose.onNodeWithTag("waterSmartToggle").performScrollTo().performClick()
        compose.waitForIdle()
        val s = store.settings.value
        assertFalse(s.waterSmartEnabled)
        assertTrue(s.waterEnabled)
        assertEquals(listOf(9, 13, 17, 21), s.waterHours)
    }

    @Test
    fun `reminder toggles and rows carry stable tags`() {
        val store = freshStore()
        store.setMealEnabled(true)
        store.setEvening(true, 21, 15)
        store.setWeekly(true, 11)
        setContent(store)
        compose.onNodeWithTag("remindersMealToggle").assertExists()
        compose.onNodeWithTag("remindersMealTime0").assertExists()
        compose.onNodeWithTag("remindersMealTime1").assertExists()
        compose.onNodeWithTag("remindersMealTime2").assertExists()
        compose.onNodeWithTag("remindersAddSnackRow").assertExists()
        compose.onNodeWithTag("remindersWaterToggle").assertExists()
        compose.onNodeWithTag("remindersEveningToggle").assertIsOn()
        compose.onNodeWithTag("remindersEveningTimeRow").assertExists()
        compose.onNodeWithTag("remindersWeeklyToggle").assertIsOn()
        compose.onNodeWithTag("remindersWeeklyTimeRow").assertExists()
    }

    @Test
    fun `evening toggle cancel reverts toggle to off`() {
        val store = freshStore()
        setContent(store)
        // The row sits below the fold on Robolectric's screen (permission card +
        // exact-alarm banner + three rows push it past y=480): scroll it into view
        // or the tap lands outside the window and silently no-ops.
        compose.onNodeWithTag("remindersEveningToggle").performScrollTo().assertIsOff()
            .performClick()
        compose.waitForIdle()
        // While the picker is open the toggle previews ON…
        compose.onNodeWithTag("remindersEveningToggle").assertIsOn()
        compose.onNodeWithTag("reminderTimePickerCancel").performClick()
        compose.waitForIdle()
        // …but cancelling reverts it: nothing was ever persisted.
        compose.onNodeWithTag("remindersEveningToggle").assertIsOff()
        compose.onNodeWithTag("remindersEveningTimeRow").assertDoesNotExist()
        assertFalse(store.settings.value.eveningEnabled)
    }

    @Test
    fun `evening toggle confirm keeps the reminder on with chosen time`() {
        val store = freshStore()
        setContent(store)
        compose.onNodeWithTag("remindersEveningToggle").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("reminderTimePickerConfirm").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("remindersEveningToggle").assertIsOn()
        compose.onNodeWithTag("remindersEveningTimeRow").assertExists()
        val s = store.settings.value
        assertTrue(s.eveningEnabled)
        assertEquals(20, s.eveningHour)
        assertEquals(30, s.eveningMinute)
    }

    @Test
    fun `evening picker cancel from time row keeps enabled reminder`() {
        val store = freshStore()
        store.setEvening(true, 21, 15)
        setContent(store)
        compose.onNodeWithTag("remindersEveningTimeRow").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("reminderTimePickerCancel").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("remindersEveningToggle").assertIsOn()
        val s = store.settings.value
        assertTrue(s.eveningEnabled)
        assertEquals(21, s.eveningHour)
        assertEquals(15, s.eveningMinute)
    }

    @Test
    fun `evening prompt row opens its own editor`() {
        val store = freshStore()
        store.setEvening(true, 21, 15)
        setContent(store)
        compose.onNodeWithTag("remindersEveningPromptRow").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("remindersChatPromptField").performTextInput("Wrap up the day")
        compose.onNodeWithTag("remindersChatPromptSave").performClick()
        compose.waitForIdle()
        assertEquals("Wrap up the day", store.settings.value.eveningChatPrompt)
    }

    @Test
    fun `measurement toggle previews and confirm persists the check-in`() {
        val store = freshStore()
        setContent(store)
        compose.onNodeWithTag("remindersMeasurementToggle").performScrollTo().assertIsOff()
            .performClick()
        compose.waitForIdle()
        // While the picker is open the toggle previews ON…
        compose.onNodeWithTag("remindersMeasurementToggle").assertIsOn()
        compose.onNodeWithTag("reminderWeekdayField").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("reminderWeekday-1").performClick()
        compose.onNodeWithTag("reminderTimePickerConfirm").performClick()
        compose.waitForIdle()
        val s = store.settings.value
        assertTrue(s.measurementEnabled)
        assertEquals(1, s.measurementDayOfWeek)
    }

    @Test
    fun `one-shot add row and pause row carry stable tags`() {
        val store = freshStore()
        setContent(store)
        compose.onNodeWithTag("remindersOneShotAddRow").performScrollTo().assertExists()
        compose.onNodeWithTag("remindersPauseRow").performScrollTo().assertExists()
    }

    @Test
    fun `pause shows the resume banner and resume now clears it`() {
        val store = freshStore()
        val zone = java.time.ZoneId.systemDefault()
        store.setPausedUntil(java.time.LocalDate.now(zone).plusDays(3).toString())
        setContent(store)
        // While paused the row is replaced by the banner with its resume button.
        compose.onNodeWithTag("remindersPauseRow").assertDoesNotExist()
        compose.onNodeWithTag("remindersResumeNow").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(null, store.settings.value.pausedUntil)
        compose.onNodeWithTag("remindersPauseRow").performScrollTo().assertExists()
    }

    @Test
    fun `weekly toggle cancel reverts to off and confirm applies`() {
        val store = freshStore()
        setContent(store)
        compose.onNodeWithTag("remindersWeeklyToggle").performScrollTo().assertIsOff()
            .performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("remindersWeeklyToggle").assertIsOn()
        compose.onNodeWithTag("reminderTimePickerCancel").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("remindersWeeklyToggle").assertIsOff()
        assertFalse(store.settings.value.weeklyEnabled)

        compose.onNodeWithTag("remindersWeeklyToggle").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("reminderTimePickerConfirm").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("remindersWeeklyToggle").assertIsOn()
        assertTrue(store.settings.value.weeklyEnabled)
        assertEquals(19, store.settings.value.weeklyHour)
    }

    @Test
    fun `weekly picker saves the chosen weekday`() {
        val store = freshStore()
        setContent(store)
        compose.onNodeWithTag("remindersWeeklyToggle").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("reminderWeekdayField").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("reminderWeekday-5").performClick()
        compose.onNodeWithTag("reminderTimePickerConfirm").performClick()
        compose.waitForIdle()

        assertTrue(store.settings.value.weeklyEnabled)
        assertEquals(5, store.settings.value.weeklyDayOfWeek)
    }

    @Suppress("DEPRECATION") // StateRestorationTester has no v2 counterpart yet.
    @Test
    fun `prompt editor and draft survive state restoration`() {
        val deps = RemindersScreenDeps(
            MutableStateFlow(app.frank.nutrition.NutritionGoals(dailyWaterMl = 2000)),
            MutableStateFlow(app.frank.nutrition.NutritionSettings(waterTrackingEnabled = true)),
            freshStore(),
        )
        val tester = StateRestorationTester(compose)
        // The open dialog lives in the VM (the screen's one dialog slot), so the
        // screen itself drives this: what restoration must keep is the draft.
        tester.setContent { RemindersScreen(onBack = {}, deps = deps) }
        compose.onNodeWithTag("remindersChatPromptRow").performScrollTo().performClick()
        compose.onNodeWithTag("remindersChatPromptField").performTextInput("Ask about dinner")

        tester.emulateSavedInstanceStateRestore()

        compose.onNodeWithTag("remindersChatPromptField")
            .assertTextContains("Ask about dinner")
    }

    @Suppress("DEPRECATION") // StateRestorationTester has no v2 counterpart yet.
    @Test
    fun `weekday selection survives state restoration`() {
        var confirmedDay: Int? = null
        val tester = StateRestorationTester(compose)
        tester.setContent {
            RemindersContent(
                state = RemindersUiState(dialog = ReminderDialog.WeeklyTime),
                needsPermission = false,
                onRequestPermission = {},
                onConfirmWeekly = { _, day -> confirmedDay = day },
            )
        }
        compose.onNodeWithTag("reminderWeekdayField").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("reminderWeekday-5").performClick()

        tester.emulateSavedInstanceStateRestore()

        compose.onNodeWithTag("reminderWeekdayField").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("reminderWeekday-5").assertIsSelected()
        compose.onNodeWithTag("reminderTimePickerConfirm").performClick()
        assertEquals(5, confirmedDay)
    }

    private fun sampleTop(tag: String, frames: Int = 40): List<Float> {
        val tops = mutableListOf<Float>()
        repeat(frames) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            compose.onAllNodesWithTag(tag).fetchSemanticsNodes().firstOrNull()?.let {
                tops.add(it.boundsInRoot.top)
            }
        }
        return tops
    }

    @Test
    fun `ai features off hides the coach prompt row`() {
        val store = freshStore()
        val settings = store.settings.value
        compose.setContent {
            RemindersContent(
                state = RemindersUiState(settings = settings),
                needsPermission = false,
                onRequestPermission = {},
                aiFeaturesEnabled = false,
            )
        }
        compose.waitForIdle()
        compose.onNodeWithTag("remindersChatPromptRow").assertDoesNotExist()
    }

    @Test
    fun `restored coach prompt dialog dismisses when ai features are off`() {
        var dismissed = false
        compose.setContent {
            RemindersContent(
                state = RemindersUiState(dialog = ReminderDialog.ChatPrompt),
                needsPermission = false,
                onRequestPermission = {},
                aiFeaturesEnabled = false,
                onDismissDialog = { dismissed = true },
            )
        }
        compose.waitForIdle()
        assertTrue(dismissed)
        compose.onNodeWithTag("remindersChatPromptField").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w360dp-h960dp")
    fun `meal toggle pushes the water group down through an intermediate animation frame`() {
        val store = freshStore()
        setContent(store)
        compose.waitForIdle()
        compose.onNodeWithTag("remindersWaterToggle").performScrollTo()
        val initialTop = compose.onNodeWithTag("remindersWaterToggle")
            .fetchSemanticsNode().boundsInRoot.top

        compose.mainClock.autoAdvance = false
        val tops = try {
            compose.onNodeWithTag("remindersMealToggle").performClick()
            sampleTop("remindersWaterToggle")
        } finally {
            compose.mainClock.autoAdvance = true
        }

        val settled = tops.last()
        assertTrue(
            "the water group must move down (initial=$initialTop settled=$settled)",
            settled > initialTop + 1f,
        )
        assertTrue(
            "the push must pass through an intermediate frame (samples=$tops)",
            tops.any { it > initialTop + 0.5f && it < settled - 0.5f },
        )
        assertTrue(store.settings.value.mealEnabled)
        compose.onNodeWithTag("remindersMealTime0").assertExists()
    }
}
