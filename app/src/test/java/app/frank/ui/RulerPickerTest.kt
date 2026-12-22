package app.frank.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.core.app.ApplicationProvider
import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RulerPickerTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `keyboard editing accepts a comma and snaps the value`() {
        val state = mutableStateOf(70.0)
        rule.setContent {
            RulerPicker(
                value = state.value,
                onValueChange = { state.value = it },
                step = 0.1,
                minValue = 20.0,
                maxValue = 500.0,
                tagPrefix = "ruler",
            )
        }
        rule.onNodeWithTag("ruler-value").performClick()
        rule.onNodeWithTag("ruler-value").performTextReplacement("72,5")
        rule.onNodeWithTag("ruler-value").performImeAction()

        rule.onNodeWithTag("ruler-value").assertTextEquals("72.5")
        assertEquals(72.5, state.value, 1e-9)
    }

    @Test
    fun `stepping while the keyboard is open keeps the draft and commits the step`() {
        val state = mutableStateOf(70.0)
        rule.setContent {
            RulerPicker(
                value = state.value,
                onValueChange = { state.value = it },
                step = 1.0,
                minValue = 20.0,
                maxValue = 100.0,
                tagPrefix = "ruler",
            )
        }
        rule.onNodeWithTag("ruler-value").performClick()

        rule.onNodeWithTag("ruler-plus").performClick()
        rule.waitForIdle()
        assertEquals(71.0, state.value, 1e-9)
        rule.onNodeWithTag("ruler-value").assertTextEquals("71")

        rule.onNodeWithTag("ruler-plus").performClick()
        rule.onNodeWithTag("ruler-minus").performClick()
        rule.waitForIdle()
        assertEquals(71.0, state.value, 1e-9)
        rule.onNodeWithTag("ruler-value").assertTextEquals("71")

        // Done must commit the stepped draft, not the value present before stepping.
        rule.onNodeWithTag("ruler-value").performImeAction()
        rule.onNodeWithTag("ruler-value").assertTextEquals("71")
        assertEquals(71.0, state.value, 1e-9)
    }

    @Test
    fun `a narrow readout keeps the minimum touch width`() {
        val state = mutableStateOf(5.0)
        rule.setContent {
            RulerPicker(
                value = state.value,
                onValueChange = { state.value = it },
                step = 1.0,
                minValue = 0.0,
                maxValue = 100.0,
                tagPrefix = "ruler",
            )
        }
        rule.onNodeWithTag("ruler-value").assertWidthIsAtLeast(48.dp)
    }

    @Test
    fun `boundary step controls disable when no step remains`() {
        val state = mutableStateOf(0.0)
        rule.setContent {
            RulerPicker(
                value = state.value,
                onValueChange = { state.value = it },
                step = 1.0,
                minValue = 0.0,
                maxValue = 10.0,
                tagPrefix = "ruler",
            )
        }
        rule.onNodeWithTag("ruler-minus").assertIsNotEnabled()
        rule.runOnIdle { state.value = 10.0 }
        rule.onNodeWithTag("ruler-plus").assertIsNotEnabled()
    }

    @Test
    fun `the ruler range exposes an accessible name`() {
        rule.setContent {
            RulerPicker(
                value = 70.0,
                onValueChange = {},
                step = 0.1,
                minValue = 20.0,
                maxValue = 500.0,
                tagPrefix = "ruler",
                contentDescription = "Weight",
            )
        }
        rule.onNodeWithContentDescription("Weight").assertExists()
    }

    @Test
    fun `the ruler announces the formatted readout, not the raw value`() {
        rule.setContent {
            RulerPicker(
                value = 70.0,
                onValueChange = {},
                step = 0.1,
                minValue = 20.0,
                maxValue = 500.0,
                tagPrefix = "ruler",
                contentDescription = "Weight",
                // The weight ruler's readout carries the unit and the padded precision.
                editValue = { v -> formatRulerValue(v, 0.1, java.util.Locale.US, pad = true) + " kg" },
            )
        }
        assertEquals(
            "70.0 kg",
            rule.onNodeWithTag("ruler-ruler").fetchSemanticsNode()
                .config[SemanticsProperties.StateDescription],
        )
    }

    @Test
    fun `keyboard editor keeps its accessible name and exposes the range error`() {
        val state = mutableStateOf(70.0)
        rule.setContent {
            RulerPicker(
                value = state.value,
                onValueChange = { state.value = it },
                step = 1.0,
                minValue = 20.0,
                maxValue = 100.0,
                tagPrefix = "ruler",
                contentDescription = "Weight",
            )
        }

        rule.onNodeWithTag("ruler-value").performClick()
        // The label is accessibility-only: nothing is rendered above the number.
        rule.onNodeWithTag("ruler-label", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithTag("ruler-value").assertTextEquals("70")
        assertEquals(
            listOf("Weight"),
            rule.onNodeWithTag("ruler-value").fetchSemanticsNode()
                .config[SemanticsProperties.ContentDescription],
        )

        rule.onNodeWithTag("ruler-value").performTextReplacement("200")
        rule.onNodeWithTag("ruler-value").performImeAction()
        rule.onNodeWithTag("ruler-error").assertExists()
        rule.onNodeWithContentDescription("Error").assertExists()
        assertTrue(
            rule.onNodeWithTag("ruler-value").fetchSemanticsNode()
                .config.contains(SemanticsProperties.Error),
        )
    }

    @Test
    fun `a valid drag clears the stale range error`() {
        val state = mutableStateOf(50.0)
        rule.setContent {
            RulerPicker(
                value = state.value,
                onValueChange = { state.value = it },
                step = 1.0,
                minValue = 20.0,
                maxValue = 100.0,
                tagPrefix = "ruler",
            )
        }
        rule.onNodeWithTag("ruler-value").performClick()
        rule.onNodeWithTag("ruler-value").performTextReplacement("200")
        rule.onNodeWithTag("ruler-value").performImeAction()
        rule.onNodeWithTag("ruler-error").assertExists()

        rule.onNodeWithTag("ruler-ruler").performTouchInput { swipeRight() }
        rule.waitForIdle()
        rule.onNodeWithTag("ruler-error").assertDoesNotExist()
        assertTrue(state.value < 50.0)
    }

    @Test
    fun `ruler drag direction mirrors in RTL`() {
        val state = mutableStateOf(50.0)
        rule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                RulerPicker(
                    value = state.value,
                    onValueChange = { state.value = it },
                    step = 1.0,
                    minValue = 20.0,
                    maxValue = 100.0,
                    tagPrefix = "ruler",
                )
            }
        }
        rule.onNodeWithTag("ruler-ruler").performTouchInput { swipeRight() }
        rule.waitForIdle()
        assertTrue(state.value > 50.0)
    }

    @Test
    fun `an invalid edit survives state restoration`() {
        val state = mutableStateOf(50.0)
        @Suppress("DEPRECATION")
        val tester = StateRestorationTester(rule)
        tester.setContent {
            RulerPicker(
                value = state.value,
                onValueChange = { state.value = it },
                step = 1.0,
                minValue = 20.0,
                maxValue = 100.0,
                tagPrefix = "ruler",
            )
        }
        rule.onNodeWithTag("ruler-value").performClick()
        rule.onNodeWithTag("ruler-value").performTextReplacement("200")
        rule.onNodeWithTag("ruler-value").performImeAction()
        rule.waitForIdle()

        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        rule.onNodeWithTag("ruler-value").assertTextEquals("200")
    }

    private fun setAnimatorScale(scale: Float) {
        Settings.Global.putFloat(
            ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            scale,
        )
    }

    /** Rendered pixels of the tick strip: the settle is a drawing change, so the
     *  only honest intermediate-frame evidence is the raster. */
    private fun rulerPixels(): IntArray {
        val bitmap = rule.onNodeWithTag("ruler-ruler").captureToImage().asAndroidBitmap()
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return pixels
    }

    /** Rendered pixels of the value plate: the readout roll is a drawing change
     *  too, so its intermediate frames get the same raster evidence. */
    private fun valuePixels(): IntArray {
        val bitmap = rule.onNodeWithTag("ruler-value").captureToImage().asAndroidBitmap()
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return pixels
    }

    private fun setRuler(value: Double): androidx.compose.runtime.MutableState<Double> {
        val state = mutableStateOf(value)
        rule.setContent {
            FrankTheme(mode = app.frank.settings.ThemeMode.LIGHT, useDynamicColor = false) {
                RulerPicker(
                    value = state.value,
                    onValueChange = { state.value = it },
                    step = 1.0,
                    minValue = 20.0,
                    maxValue = 100.0,
                    tagPrefix = "ruler",
                )
            }
        }
        rule.waitForIdle()
        return state
    }

    /** Drags a quarter of the ruler width (past the touch slop) with the finger
     *  still down, leaving a residual for the release settle. */
    private fun dragBy(fraction: Float) {
        rule.onNodeWithTag("ruler-ruler").performTouchInput {
            down(center)
            val travel = width * (0.25f + fraction * 0.1f)
            val steps = 4
            repeat(steps) {
                moveBy(Offset(-travel / steps, 0f))
                advanceEventTime(16)
            }
        }
        rule.waitForIdle()
    }

    private fun releaseDrag() {
        rule.onNodeWithTag("ruler-ruler").performTouchInput { up() }
    }

    @Test
    fun `release commits the value and settles the drawing afterwards`() {
        setAnimatorScale(1f)
        val state = setRuler(50.0)
        dragBy(0.6f)
        assertTrue("after the drag the value must already be committed (got ${state.value})", state.value > 50.0)
        rule.mainClock.autoAdvance = false
        try {
            releaseDrag()
            rule.mainClock.advanceTimeByFrame()
            assertTrue("the value commits on release, before the settle (got ${state.value})", state.value > 50.0)
            val release = rulerPixels()

            rule.mainClock.advanceTimeByFrame()
            rule.mainClock.advanceTimeByFrame()
            val mid = rulerPixels()
            rule.mainClock.advanceTimeBy(2_000)
            val settled = rulerPixels()

            assertFalse(
                "the release frame must not already be the snapped drawing",
                release.contentEquals(settled),
            )
            assertFalse(
                "the settle must pass through an intermediate drawing",
                mid.contentEquals(settled),
            )
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `reduced motion draws the snapped tick at release`() {
        setAnimatorScale(0f)
        try {
            val state = setRuler(50.0)
            dragBy(0.6f)
            rule.mainClock.autoAdvance = false
            try {
                releaseDrag()
                rule.mainClock.advanceTimeByFrame()
                rule.mainClock.advanceTimeByFrame()
                assertTrue("the released value must commit (got ${state.value})", state.value > 50.0)
                val release = rulerPixels()
                rule.mainClock.advanceTimeBy(2_000)
                assertTrue(
                    "reduced motion must land on the snapped drawing in the release frame",
                    release.contentEquals(rulerPixels()),
                )
            } finally {
                rule.mainClock.autoAdvance = true
            }
        } finally {
            setAnimatorScale(1f)
        }
    }

    @Test
    fun `a step commits the value and settles the drawing afterwards`() {
        setAnimatorScale(1f)
        val state = setRuler(50.0)
        rule.mainClock.autoAdvance = false
        try {
            rule.onNodeWithTag("ruler-plus").performClick()
            rule.mainClock.advanceTimeByFrame()
            assertEquals("the step commits with the tap, before the settle (got ${state.value})", 51.0, state.value, 1e-9)
            val tap = rulerPixels()

            rule.mainClock.advanceTimeByFrame()
            rule.mainClock.advanceTimeByFrame()
            val mid = rulerPixels()
            rule.mainClock.advanceTimeBy(2_000)
            val settled = rulerPixels()

            assertFalse(
                "the tap frame must not already be the stepped drawing",
                tap.contentEquals(settled),
            )
            assertFalse(
                "the settle must pass through an intermediate drawing",
                mid.contentEquals(settled),
            )
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `reduced motion draws the stepped tick in the tap frame`() {
        setAnimatorScale(0f)
        try {
            val state = setRuler(50.0)
            rule.mainClock.autoAdvance = false
            try {
                rule.onNodeWithTag("ruler-plus").performClick()
                rule.mainClock.advanceTimeByFrame()
                rule.mainClock.advanceTimeByFrame()
                assertEquals("the step must commit (got ${state.value})", 51.0, state.value, 1e-9)
                val tap = rulerPixels()
                rule.mainClock.advanceTimeBy(2_000)
                assertTrue(
                    "reduced motion must land on the stepped drawing in the tap frame",
                    tap.contentEquals(rulerPixels()),
                )
            } finally {
                rule.mainClock.autoAdvance = true
            }
        } finally {
            setAnimatorScale(1f)
        }
    }

    @Test
    fun `a typed value commits and settles the drawing afterwards`() {
        setAnimatorScale(1f)
        val state = setRuler(50.0)
        rule.onNodeWithTag("ruler-value").performClick()
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        try {
            rule.onNodeWithTag("ruler-value").performTextReplacement("61")
            rule.mainClock.advanceTimeByFrame()
            // Done is the user's commit: the typed parse lands synchronously here.
            rule.onNodeWithTag("ruler-value").performImeAction()
            rule.mainClock.advanceTimeByFrame()
            assertEquals(
                "the typed parse commits before the settle (got ${state.value})",
                61.0,
                state.value,
                1e-9,
            )
            val typed = rulerPixels()

            rule.mainClock.advanceTimeByFrame()
            rule.mainClock.advanceTimeByFrame()
            val mid = rulerPixels()
            rule.mainClock.advanceTimeBy(2_000)
            val settled = rulerPixels()

            assertFalse(
                "the typed frame must not already be the settled drawing",
                typed.contentEquals(settled),
            )
            assertFalse(
                "the settle must pass through an intermediate drawing",
                mid.contentEquals(settled),
            )
        } finally {
            rule.mainClock.autoAdvance = true
        }
        // Done already returned to the tap-to-type plate with the committed readout.
        assertEquals(61.0, state.value, 1e-9)
        rule.onNodeWithTag("ruler-value").assertTextEquals("61")
    }

    @Test
    fun `reduced motion draws the typed tick in the edit frame`() {
        setAnimatorScale(0f)
        try {
            val state = setRuler(50.0)
            rule.onNodeWithTag("ruler-value").performClick()
            rule.waitForIdle()
            rule.mainClock.autoAdvance = false
            try {
                rule.onNodeWithTag("ruler-value").performTextReplacement("61")
                rule.mainClock.advanceTimeByFrame()
                // Done is the user's commit: the typed parse lands synchronously here.
                rule.onNodeWithTag("ruler-value").performImeAction()
                rule.mainClock.advanceTimeByFrame()
                assertEquals("the typed parse must commit (got ${state.value})", 61.0, state.value, 1e-9)
                val typed = rulerPixels()
                rule.mainClock.advanceTimeBy(2_000)
                assertTrue(
                    "reduced motion must land on the typed drawing in the edit frame",
                    typed.contentEquals(rulerPixels()),
                )
            } finally {
                rule.mainClock.autoAdvance = true
            }
        } finally {
            setAnimatorScale(1f)
        }
    }

    @Test
    fun `a step rolls the readout while announcing the committed value`() {
        setAnimatorScale(1f)
        val state = setRuler(50.0)
        rule.mainClock.autoAdvance = false
        try {
            rule.onNodeWithTag("ruler-plus").performClick()
            rule.mainClock.advanceTimeByFrame()
            // Writes are never delayed: the plate announces the committed target
            // while its digits still roll toward it.
            assertEquals("the step commits with the tap (got ${state.value})", 51.0, state.value, 1e-9)
            rule.onNodeWithTag("ruler-value").assertTextEquals("51")

            rule.mainClock.advanceTimeByFrame()
            rule.mainClock.advanceTimeByFrame()
            val mid = valuePixels()
            rule.mainClock.advanceTimeBy(2_000)
            val settled = valuePixels()

            assertFalse(
                "the readout roll must pass through an intermediate drawing",
                mid.contentEquals(settled),
            )
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `reduced motion snaps the readout digits with the step`() {
        setAnimatorScale(0f)
        try {
            val state = setRuler(50.0)
            rule.mainClock.autoAdvance = false
            try {
                rule.onNodeWithTag("ruler-plus").performClick()
                rule.mainClock.advanceTimeByFrame()
                rule.mainClock.advanceTimeByFrame()
                assertEquals(51.0, state.value, 1e-9)
                val tap = valuePixels()
                rule.mainClock.advanceTimeBy(2_000)
                assertTrue(
                    "reduced motion must land on the stepped digits in the tap frame",
                    tap.contentEquals(valuePixels()),
                )
            } finally {
                rule.mainClock.autoAdvance = true
            }
        } finally {
            setAnimatorScale(1f)
        }
    }

    @Test
    fun `a drag rolls the readout progressively with the finger`() {
        setAnimatorScale(1f)
        val state = setRuler(50.0)
        // The helper leaves the finger down between ticks.
        dragBy(0.6f)
        val committed = state.value
        assertTrue("the drag must cross a tick (got $committed)", committed > 50.0)
        // Writes are never delayed: mid-interval the plate announces the crossed
        // tick while its digits sit between the pair the finger is on.
        rule.onNodeWithTag("ruler-value")
            .assertTextEquals(formatRulerValue(committed, 1.0, java.util.Locale.getDefault()))
        val mid = valuePixels()

        rule.mainClock.autoAdvance = false
        try {
            releaseDrag()
            rule.mainClock.advanceTimeBy(2_000)
            val settled = valuePixels()
            assertFalse(
                "the finger-down frame must not be the settled digits",
                mid.contentEquals(settled),
            )
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `a second drag after a release keeps committing values`() {
        setAnimatorScale(1f)
        val state = setRuler(50.0)
        rule.onNodeWithTag("ruler-ruler").performTouchInput { swipeLeft() }
        rule.waitForIdle()
        val afterFirst = state.value
        assertTrue("the first drag must commit (got $afterFirst)", afterFirst != 50.0)

        rule.onNodeWithTag("ruler-ruler").performTouchInput { swipeLeft() }
        rule.waitForIdle()
        assertTrue(
            "the second drag must commit from the displayed position " +
                "(first=$afterFirst second=${state.value})",
            state.value != afterFirst,
        )
    }
}
