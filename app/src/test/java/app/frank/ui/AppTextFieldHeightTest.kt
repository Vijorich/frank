package app.frank.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * A labeled Material text field must not change height when the label animates up on focus, and
 * — more importantly — it must not move a single pixel of the surrounding layout while the label
 * animates: Material sizes the field from the label's animated line box (see [PinnedLineHeightText]
 * and [stableHeightWhileLabelAnimates]).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
class AppTextFieldHeightTest {

    @get:Rule
    val rule = createComposeRule()

    private fun setFieldInColumn(content: @Composable (Modifier, TextFieldState) -> Unit) {
        rule.setContent {
            FrankTheme {
                val focusManager = LocalFocusManager.current
                Column(Modifier.fillMaxWidth()) {
                    // Wrapped so the tag measures the field's own box, not the merged semantics
                    // of its internals (which may overflow the pinned box by a pixel).
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .testTag("f")
                    ) {
                        content(Modifier.fillMaxWidth(), rememberTextFieldState())
                    }
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(40.dp)
                            .testTag("sib")
                    )
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(40.dp)
                            .testTag("outside")
                            .clickable { focusManager.clearFocus() },
                    )
                }
            }
        }
    }

    /**
     * Samples the field and its following sibling every frame while the label animation runs and
     * asserts that neither the field's box nor the sibling's position changes.
     */
    private fun assertNothingMoves(
        name: String,
        content: @Composable (Modifier, TextFieldState) -> Unit
    ) {
        setFieldInColumn(content)
        rule.mainClock.autoAdvance = false
        rule.waitForIdle()

        fun field() = rule.onNodeWithTag("f").fetchSemanticsNode().boundsInRoot
        fun siblingTop() = rule.onNodeWithTag("sib").fetchSemanticsNode().boundsInRoot.top
        fun assertLayoutUnchanged(frame: String, top: Float, height: Float, sibling: Float) {
            val f = field()
            assertEquals("$name field top moved $frame", top, f.top, 0f)
            assertEquals("$name field height changed $frame", height, f.height, 0f)
            assertEquals("$name sibling moved $frame", sibling, siblingTop(), 0f)
        }

        var top = field().top
        var height = field().height
        var sibling = siblingTop()

        rule.onNodeWithTag("f").performClick()
        repeat(60) { frame ->
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
            assertLayoutUnchanged("on focus #$frame", top, height, sibling)
        }

        top = field().top
        height = field().height
        sibling = siblingTop()
        rule.onNodeWithTag("outside").performClick()
        repeat(60) { frame ->
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
            assertLayoutUnchanged("on blur #$frame", top, height, sibling)
        }
    }

    private fun assertStableHeight(
        name: String,
        content: @Composable (Modifier, TextFieldState) -> Unit
    ) {
        setFieldInColumn(content)
        rule.waitForIdle()
        val before = rule.onNodeWithTag("f").fetchSemanticsNode().size.height
        rule.onNodeWithTag("f").performClick()
        rule.mainClock.advanceTimeBy(5_000)
        rule.waitForIdle()
        val after = rule.onNodeWithTag("f").fetchSemanticsNode().size.height
        assertEquals("$name height changed on focus", before, after)
    }

    @Test
    fun `single line field keeps its height on focus`() =
        assertStableHeight("single") { m, s ->
            AppTextField(
                s,
                modifier = m,
                label = "Label",
                singleLine = true
            )
        }

    @Test
    fun `multi line field keeps its height on focus`() =
        assertStableHeight("multi") { m, s -> AppTextField(s, modifier = m, label = "Label") }

    @Test
    fun `field with supporting text keeps its height on focus`() =
        assertStableHeight("supporting") { m, s ->
            AppTextField(
                s,
                modifier = m,
                label = "Label",
                singleLine = true,
                supportingText = "Help"
            )
        }

    @Test
    fun `field with placeholder and trailing icon keeps its height on focus`() =
        assertStableHeight("decorated") { m, s ->
            AppTextField(
                state = s,
                modifier = m,
                label = "Label",
                placeholder = "Hint",
                singleLine = true,
                trailingIcon = { Text("X") },
            )
        }

    @Test
    fun `secure field keeps its height on focus`() =
        assertStableHeight("secure") { m, s ->
            AppSecureTextField(
                s,
                obfuscated = true,
                modifier = m,
                label = "Key"
            )
        }

    @Test
    fun `single line field moves nothing while the label animates`() =
        assertNothingMoves("single") { m, s ->
            AppTextField(
                s,
                modifier = m,
                label = "Label",
                singleLine = true
            )
        }

    @Test
    fun `multi line field moves nothing while the label animates`() =
        assertNothingMoves("multi") { m, s -> AppTextField(s, modifier = m, label = "Label") }

    @Test
    fun `field with supporting text moves nothing while the label animates`() =
        assertNothingMoves("supporting") { m, s ->
            AppTextField(
                s,
                modifier = m,
                label = "Label",
                singleLine = true,
                supportingText = "Help"
            )
        }

    @Test
    fun `field with placeholder and trailing icon moves nothing while the label animates`() =
        assertNothingMoves("decorated") { m, s ->
            AppTextField(
                state = s,
                modifier = m,
                label = "Label",
                placeholder = "Hint",
                singleLine = true,
                trailingIcon = { Text("X") },
            )
        }

    @Test
    fun `secure field moves nothing while the label animates`() =
        assertNothingMoves("secure") { m, s ->
            AppSecureTextField(s, obfuscated = true, modifier = m, label = "Key")
        }

    @Test
    fun `supporting text is collapsed until visible`() {
        var invalid by mutableStateOf(false)
        rule.setContent {
            FrankTheme {
                Column(Modifier.fillMaxWidth()) {
                    Box(Modifier.fillMaxWidth().testTag("f")) {
                        AppTextField(
                            state = rememberTextFieldState("bad"),
                            modifier = Modifier.fillMaxWidth(),
                            label = "Label",
                            singleLine = true,
                            isError = invalid,
                            supportingText = if (invalid) "Invalid value" else null,
                        )
                    }
                    Box(Modifier.fillMaxWidth().testTag("plain")) {
                        AppTextField(
                            state = rememberTextFieldState("good"),
                            modifier = Modifier.fillMaxWidth(),
                            label = "Label",
                            singleLine = true,
                        )
                    }
                    Box(Modifier.fillMaxWidth().height(40.dp).testTag("sib"))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(40.dp)
                            .testTag("toggle")
                            .clickable { invalid = true },
                    )
                }
            }
        }
        rule.waitForIdle()
        val fieldBefore = rule.onNodeWithTag("f").fetchSemanticsNode().boundsInRoot
        val plain = rule.onNodeWithTag("plain").fetchSemanticsNode().boundsInRoot
        val siblingBefore = rule.onNodeWithTag("sib").fetchSemanticsNode().boundsInRoot
        assertEquals("valid field reserved a blank supporting slot", plain.height, fieldBefore.height, 0f)

        rule.onNodeWithTag("toggle").performClick()
        // Let the field's label-animation height pin settle before comparing natural heights.
        rule.mainClock.advanceTimeBy(500)
        rule.waitForIdle()

        val fieldAfter = rule.onNodeWithTag("f").fetchSemanticsNode().boundsInRoot
        val siblingAfter = rule.onNodeWithTag("sib").fetchSemanticsNode().boundsInRoot
        assertTrue(
            "visible error did not get its natural height: before=$fieldBefore after=$fieldAfter",
            fieldAfter.height > fieldBefore.height,
        )
        assertEquals(
            "sibling did not move by the added supporting height",
            fieldAfter.height - fieldBefore.height,
            siblingAfter.top - siblingBefore.top,
            0f,
        )
    }
}
