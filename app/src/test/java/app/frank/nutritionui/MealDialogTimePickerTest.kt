package app.frank.nutritionui

import android.content.Context
import android.provider.Settings
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.TestRepos
import app.frank.ui.AppTimePickerDialog
import app.frank.ui.FrankTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.ZoneOffset

/**
 * The time row is where a meal's timestamp comes from: the picker must write the
 * picked hour and minute back into the field, keep Save live, and a cancel must
 * leave an untouched draft clean.
 *
 * The field is the measurement dialogs' shared date/time group, so it follows the
 * system 12/24-hour setting exactly like the pick dial beside it (the fixture below
 * pins the system to 24-hour, so both read "HH:mm"). The picked hour and minute are
 * chosen away from the value the dialog opened with, because the picker header
 * repeats the current value under the same label.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h1000dp")
class MealDialogTimePickerTest {

    @get:Rule
    val rule = createComposeRule()

    @Before
    fun use24HourClock() {
        Settings.System.putString(
            ApplicationProvider.getApplicationContext<Context>().contentResolver,
            Settings.System.TIME_12_24,
            "24",
        )
    }

    private fun openDialog(repo: NutritionRepository = TestRepos.nutrition()) {
        rule.setContent {
            MealDialog(
                repo = repo,
                zone = ZoneOffset.UTC,
                date = "2026-09-10",
                existing = null,
                onDismiss = {},
            )
        }
        rule.waitForIdle()
    }

    /** The field renders its value with cleared semantics and exposes one
     *  "Time: <clock>" description (cd_selector_value) instead, so the test reads
     *  the display and converts it back. */
    private fun fieldDescription(): String =
        rule.onNodeWithTag("mealTimeField").fetchSemanticsNode().children
            .firstNotNullOf { node ->
                node.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()
            }

    /** "Time: 15:07" -> 15:07, and a 12-hour system would read "3:07 PM". */
    private fun fieldTime(): Pair<Int, Int> {
        val text = fieldDescription().substringAfter("Time: ")
        val isPm = text.contains("PM", ignoreCase = true)
        val parts = text.split(":")
        var hour = parts[0].trim().toInt()
        val minute = parts[1].takeWhile { it.isDigit() }.toInt()
        if (isPm && hour != 12) hour += 12
        if (!isPm && hour == 12) hour = 0
        return hour to minute
    }

    /** The field's displayed value under the fixture's 24-hour system setting:
     *  the same "HH:mm" the pick dial reads. */
    private fun display(pickedHour: Int, pickedMinute: Int): String =
        "%02d:%02d".format(pickedHour, pickedMinute)

    private fun bounds(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    @Test
    fun `picking an hour and minute writes them into the time field`() {
        val repo = TestRepos.nutrition()
        openDialog(repo)

        val (openedHour, openedMinute) = fieldTime()
        val pickedHour = if (openedHour == 15) 16 else 15
        val pickedMinute = if (openedMinute == 30) 35 else 30

        // Save is gated on the description, so type it before the bar can be live.
        rule.onNodeWithTag("mealDescription").performTextInput("Oatmeal")

        rule.onNodeWithTag("mealTimeField").performClick()
        // The header halves pick the dial's ring: minutes first, then the hour,
        // so each label is unambiguous while it is tapped.
        rule.onNodeWithContentDescription("Select minutes").performClick()
        rule.onNodeWithContentDescription("$pickedMinute minutes").performClick()
        rule.onNodeWithContentDescription("Select hour").performClick()
        rule.onNodeWithContentDescription("$pickedHour hours").performClick()
        rule.onNodeWithTag("mealTimePickerConfirm").performClick()
        rule.waitForIdle()

        rule.onNodeWithContentDescription("Time: ${display(pickedHour, pickedMinute)}")
            .assertExists()
        rule.onNodeWithTag("dirtySaveBar").assertIsDisplayed().assertIsEnabled()

        // The field is what the save reads: the logged timestamp carries the pick.
        rule.onNodeWithTag("dirtySaveBar").performClick()
        rule.waitUntil(timeoutMillis = 5_000) { repo.meals.value.size == 1 }
        assertEquals(
            "%02d:%02d".format(pickedHour, pickedMinute),
            repo.meals.value.single().loggedAtIso.substring(11, 16),
        )
    }

    @Test
    fun `the actions row switches the dial to text entry and back`() {
        openDialog()

        rule.onNodeWithTag("mealTimeField").performClick()
        rule.onNodeWithTag("timePickerDial").assertExists()
        rule.onNodeWithTag("timePickerInput").assertDoesNotExist()

        // M3 Expressive's own toggle: a keyboard glyph opens the two fields.
        rule.onNodeWithTag("timePickerModeToggle").assertExists().performClick()
        rule.onNodeWithTag("timePickerInput").assertExists()
        rule.onNodeWithTag("timePickerDial").assertDoesNotExist()

        // And the clock glyph brings the dial back.
        rule.onNodeWithTag("timePickerModeToggle").performClick()
        rule.onNodeWithTag("timePickerDial").assertExists()
        rule.onNodeWithTag("timePickerInput").assertDoesNotExist()

        rule.onNodeWithTag("mealTimePickerCancel").performClick()
    }

    @Test
    @Config(sdk = [34], qualifiers = "w640dp-h400dp")
    fun `a short window opens the picker in text-entry mode`() {
        val repo = TestRepos.nutrition()
        openDialog(repo)

        rule.onNodeWithTag("mealDescription").performTextInput("Oatmeal")
        rule.onNodeWithTag("mealTimeField").performClick()

        // The dial cannot fit above the actions here, so it is not offered at all.
        rule.onNodeWithTag("timePickerInput").assertExists()
        rule.onNodeWithTag("timePickerDial").assertDoesNotExist()
        rule.onNodeWithTag("timePickerModeToggle").assertDoesNotExist()

        // Hour is the selected field; two valid digits auto-advance to minutes.
        rule.onNodeWithContentDescription("for hour").performTextReplacement("09")
        rule.onNodeWithContentDescription("for minutes").performTextReplacement("42")
        rule.onNodeWithTag("mealTimePickerConfirm").assertIsEnabled().performClick()
        rule.waitForIdle()

        rule.onNodeWithContentDescription("Time: ${display(9, 42)}").assertExists()
        rule.onNodeWithTag("dirtySaveBar").assertIsEnabled()
    }

    @Test
    fun `the mode swap resizes smoothly without a layout jump or overshoot`() {
        openDialog()
        rule.onNodeWithTag("mealTimeField").performClick()
        rule.waitForIdle()
        val dialToggle = bounds("timePickerModeToggle").top

        rule.onNodeWithTag("timePickerModeToggle").performClick()
        rule.waitForIdle()
        val inputToggle = bounds("timePickerModeToggle").top

        rule.mainClock.autoAdvance = false
        try {
            // Input -> dial: the actions row must climb monotonically to the dial
            // position. M3's stock vibrant dialog layout flipped to its full-height
            // landscape layout when the animated content height crossed 200dp (the
            // toggle jumped past the resting position and back), and the shared
            // effects transform's spatial spring overshot the dial height.
            rule.onNodeWithTag("timePickerModeToggle").performClick()
            val up = mutableListOf<Float>()
            repeat(40) {
                rule.mainClock.advanceTimeByFrame()
                rule.waitForIdle()
                up.add(bounds("timePickerModeToggle").top)
            }
            assertEquals("the swap must settle at the dial position", dialToggle, up.last(), 0.5f)
            assertTrue(
                "the swap must animate through intermediate heights (samples=$up)",
                up.any { it > inputToggle + 1f && it < dialToggle - 1f },
            )
            assertTrue(
                "the actions row jumped or overshot mid-swap " +
                    "(input=$inputToggle dial=$dialToggle samples=$up)",
                up.all { it >= inputToggle - 0.5f && it <= dialToggle + 0.5f },
            )
            up.zipWithNext().forEach { (a, b) ->
                assertTrue("the actions row moved backwards mid-swap ($a -> $b, samples=$up)", b >= a - 0.5f)
            }

            // Dial -> input: the same in reverse.
            rule.onNodeWithTag("timePickerModeToggle").performClick()
            val down = mutableListOf<Float>()
            repeat(40) {
                rule.mainClock.advanceTimeByFrame()
                rule.waitForIdle()
                down.add(bounds("timePickerModeToggle").top)
            }
            assertEquals("the swap must settle at the input position", inputToggle, down.last(), 0.5f)
            assertTrue(
                "the actions row jumped or overshot mid-swap " +
                    "(input=$inputToggle dial=$dialToggle samples=$down)",
                down.all { it >= inputToggle - 0.5f && it <= dialToggle + 0.5f },
            )
            down.zipWithNext().forEach { (a, b) ->
                assertTrue("the actions row moved backwards mid-swap ($a -> $b, samples=$down)", b <= a + 0.5f)
            }
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `reduced motion snaps the mode swap`() {
        Settings.Global.putFloat(
            ApplicationProvider.getApplicationContext<Context>().contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            0f,
        )
        try {
            rule.setContent {
                FrankTheme {
                    AppTimePickerDialog(
                        title = "Time",
                        initialHour = 10,
                        initialMinute = 51,
                        onDismiss = {},
                        onConfirm = { _, _ -> },
                    )
                }
            }
            rule.waitForIdle()
            val dialToggle = bounds("timePickerModeToggle").top
            rule.mainClock.autoAdvance = false
            try {
                rule.onNodeWithTag("timePickerModeToggle").performClick()
                repeat(3) {
                    rule.mainClock.advanceTimeByFrame()
                    rule.waitForIdle()
                }
                val snapped = bounds("timePickerModeToggle").top
                assertTrue(
                    "reduced motion must move straight to the input position (dial=$dialToggle snapped=$snapped)",
                    snapped < dialToggle - 100f,
                )
                rule.mainClock.advanceTimeBy(500)
                rule.waitForIdle()
                assertEquals(
                    "reduced motion must not keep animating",
                    snapped,
                    bounds("timePickerModeToggle").top,
                    0.5f,
                )
            } finally {
                rule.mainClock.autoAdvance = true
            }
        } finally {
            Settings.Global.putFloat(
                ApplicationProvider.getApplicationContext<Context>().contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            )
        }
    }

    @Test
    fun `cancelling the picker leaves the draft untouched and the bar hidden`() {
        openDialog()
        val opened = fieldDescription()

        rule.onNodeWithTag("mealTimeField").performClick()
        rule.onNodeWithTag("mealTimePickerCancel").performClick()
        rule.waitForIdle()

        // Nothing was picked, so nothing is dirty: the time is still the
        // time-of-day default, not a value the dialog invented.
        rule.onNodeWithTag("dirtySaveBar").assertDoesNotExist()
        assertEquals(opened, fieldDescription())
    }
}
