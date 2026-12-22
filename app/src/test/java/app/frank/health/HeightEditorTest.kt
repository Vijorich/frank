package app.frank.health

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class HeightEditorTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `metric ruler dialog shows a bare number and steps by one on Done`() {
        val state = mutableStateOf<Float?>(175f)
        rule.setContent {
            HeightEditor(
                value = state.value,
                lengthUnit = "cm",
                onChange = { state.value = it },
                label = "Height",
            )
        }

        rule.onNodeWithTag("height-trigger").performClick()
        rule.onNodeWithTag("height-value").assertTextEquals("175")
        rule.onNodeWithTag("height-unit").assertDoesNotExist()
        rule.onNodeWithTag("height-plus").performClick()
        assertEquals(175f, state.value)
        rule.onNodeWithText("Done").performClick()
        // The trigger is the merged read-only node; the value rides its "Height: …" label.
        rule.onNodeWithContentDescription("176 cm", substring = true).assertExists()
        assertEquals(176f, state.value)
        rule.onNodeWithTag("height-value").assertDoesNotExist()
    }

    @Test
    fun `imperial ruler shows feet and inches and steps by whole inches on Done`() {
        val state = mutableStateOf<Float?>(175f)
        rule.setContent {
            HeightEditor(
                value = state.value,
                lengthUnit = "in",
                onChange = { state.value = it },
                label = "Height",
            )
        }

        rule.onNodeWithTag("height-trigger").performClick()
        rule.onNodeWithTag("height-value").assertTextEquals("5'9")
        rule.onNodeWithTag("height-unit").assertDoesNotExist()
        rule.onNodeWithTag("height-minus").performClick()
        assertEquals(175f, state.value)
        rule.onNodeWithText("Done").performClick()
        assertEquals(172.72f, state.value)
        rule.onNodeWithTag("height-value").assertDoesNotExist()
    }

    @Test
    fun `keyboard edit accepts the feet-and-inches form and snaps it on Done`() {
        val state = mutableStateOf<Float?>(175f)
        rule.setContent {
            HeightEditor(
                value = state.value,
                lengthUnit = "in",
                onChange = { state.value = it },
                label = "Height",
            )
        }

        rule.onNodeWithTag("height-trigger").performClick()
        rule.onNodeWithTag("height-value").performClick()
        rule.onNodeWithTag("height-value").performTextReplacement("5'9\"")
        rule.onNodeWithTag("height-value").performImeAction()
        rule.onNodeWithText("Done").performClick()

        assertEquals(69.0 * 2.54, state.value!!.toDouble(), 1e-5)
        rule.onNodeWithTag("height-value").assertDoesNotExist()
    }

    @Test
    fun `typed value applies on the dialog Done without the keyboard action`() {
        val state = mutableStateOf<Float?>(175f)
        rule.setContent {
            HeightEditor(
                value = state.value,
                lengthUnit = "cm",
                onChange = { state.value = it },
                label = "Height",
            )
        }

        rule.onNodeWithTag("height-trigger").performClick()
        rule.onNodeWithTag("height-value").performClick()
        rule.onNodeWithTag("height-value").performTextReplacement("180")
        rule.onNodeWithText("Done").performClick()

        assertEquals(180f, state.value)
        rule.onNodeWithContentDescription("180 cm", substring = true).assertExists()
    }

    @Suppress("DEPRECATION") // StateRestorationTester has no v2 counterpart yet.
    @Test
    fun `open ruler and pending height survive state restoration`() {
        val state = mutableStateOf<Float?>(175f)
        val tester = StateRestorationTester(rule)
        tester.setContent {
            HeightEditor(
                value = state.value,
                lengthUnit = "cm",
                onChange = { state.value = it },
                label = "Height",
            )
        }
        rule.onNodeWithTag("height-trigger").performClick()
        rule.onNodeWithTag("height-plus").performClick()
        rule.onNodeWithTag("height-value").assertTextEquals("176")

        tester.emulateSavedInstanceStateRestore()

        rule.onNodeWithTag("height-value").assertTextEquals("176")
        assertEquals(175f, state.value)
        rule.onNodeWithText("Done").performClick()
        assertEquals(176f, state.value)
    }

    @Test
    fun `missing height starts at the fallback grip without writing it`() {
        val state = mutableStateOf<Float?>(null)
        rule.setContent {
            HeightEditor(
                value = state.value,
                lengthUnit = "cm",
                onChange = { state.value = it },
                label = "Height",
            )
        }
        rule.waitForIdle()

        rule.onNodeWithTag("height-trigger").performClick()
        rule.onNodeWithTag("height-value").assertTextEquals("170")
        rule.onNodeWithTag("height-unit").assertDoesNotExist()
        assertNull(state.value)
    }

    @Test
    fun `cancel discards the pending ruler value`() {
        val state = mutableStateOf<Float?>(175f)
        rule.setContent {
            HeightEditor(
                value = state.value,
                lengthUnit = "cm",
                onChange = { state.value = it },
                label = "Height",
            )
        }

        rule.onNodeWithTag("height-trigger").performClick()
        rule.onNodeWithTag("height-value").assertTextEquals("175")
        rule.onNodeWithTag("height-unit").assertDoesNotExist()
        rule.onNodeWithTag("height-plus").performClick()
        rule.onNodeWithText("Cancel").performClick()

        assertEquals(175f, state.value)
        rule.onNodeWithContentDescription("175 cm", substring = true).assertExists()
    }
}
