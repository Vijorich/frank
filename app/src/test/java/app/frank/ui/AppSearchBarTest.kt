package app.frank.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
class AppSearchBarTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `the editable field keeps a 48dp touch target`() {
        rule.setContent {
            FrankTheme {
                AppSearchBar(
                    state = rememberTextFieldState(),
                    hint = "Search chats",
                    clearDescription = "Clear search",
                    testTag = "searchField",
                )
            }
        }
        rule.onNodeWithTag("searchField").assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun `search purpose remains the accessible label after typing`() {
        rule.setContent {
            FrankTheme {
                AppSearchBar(
                    state = rememberTextFieldState(),
                    hint = "Search chats",
                    clearDescription = "Clear search",
                )
            }
        }

        rule.onNodeWithContentDescription("Search chats").performTextInput("milk")
        rule.onNodeWithContentDescription("Search chats").assertExists()
    }

    @Test
    fun `clear action appears in place and clears the query`() {
        val state = TextFieldState()
        rule.setContent {
            FrankTheme {
                AppSearchBar(
                    state = state,
                    hint = "Search chats",
                    clearDescription = "Clear search",
                    testTag = "searchField",
                )
            }
        }
        rule.onNodeWithContentDescription("Clear search").assertDoesNotExist()

        rule.onNodeWithTag("searchField").performTextInput("milk")
        rule.onNodeWithContentDescription("Clear search").assertIsDisplayed()

        rule.onNodeWithContentDescription("Clear search").performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Clear search").assertDoesNotExist()
        assertEquals("", state.text.toString())
    }

    @Test
    fun `focus expands through intermediate margins and collapses when cleared`() {
        setAnimatorScale(1f)
        lateinit var focusManager: FocusManager
        rule.setContent {
            focusManager = LocalFocusManager.current
            FrankTheme {
                AppSearchBar(
                    state = rememberTextFieldState(),
                    hint = "Search chats",
                    clearDescription = "Clear search",
                    testTag = "searchField",
                )
            }
        }
        val field = rule.onNodeWithTag("searchField")
        val resting = fieldWidth()
        rule.mainClock.autoAdvance = false
        try {
            field.performClick()
            rule.mainClock.advanceTimeByFrame()
            field.assertIsFocused()
            rule.mainClock.advanceTimeBy(48)
            val intermediate = fieldWidth()

            rule.runOnIdle { focusManager.clearFocus() }
            rule.mainClock.advanceTimeBy(2_000)
            val collapsed = fieldWidth()

            field.performClick()
            rule.mainClock.advanceTimeBy(2_000)
            val expanded = fieldWidth()

            assertTrue(
                "focus must pass through an intermediate width " +
                    "(resting=$resting, intermediate=$intermediate, expanded=$expanded)",
                intermediate > resting && intermediate < expanded,
            )
            assertEquals("collapse must return to the resting width", resting, collapsed, 0.5f)
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `reduced motion snaps the focus margin in both directions`() {
        setAnimatorScale(0f)
        try {
            lateinit var focusManager: FocusManager
            rule.setContent {
                focusManager = LocalFocusManager.current
                FrankTheme {
                    AppSearchBar(
                        state = rememberTextFieldState(),
                        hint = "Search chats",
                        clearDescription = "Clear search",
                        testTag = "searchField",
                    )
                }
            }
            val field = rule.onNodeWithTag("searchField")
            val resting = fieldWidth()
            rule.mainClock.autoAdvance = false
            try {
                field.performClick()
                rule.mainClock.advanceTimeByFrame()
                rule.mainClock.advanceTimeByFrame()
                val expanded = fieldWidth()
                assertTrue("focused width must exceed resting width", expanded > resting)
                rule.mainClock.advanceTimeBy(48)
                assertEquals("no intermediate expansion frame", expanded, fieldWidth(), 0.5f)

                rule.runOnIdle { focusManager.clearFocus() }
                rule.mainClock.advanceTimeByFrame()
                rule.mainClock.advanceTimeByFrame()
                assertEquals("collapse must snap", resting, fieldWidth(), 0.5f)
            } finally {
                rule.mainClock.autoAdvance = true
            }
        } finally {
            setAnimatorScale(1f)
        }
    }

    @Test
    fun `the ime search key runs the provided action`() {
        var fired = false
        rule.setContent {
            FrankTheme {
                AppSearchBar(
                    state = rememberTextFieldState(),
                    hint = "Search chats",
                    clearDescription = "Clear search",
                    testTag = "searchField",
                    onKeyboardAction = { fired = true },
                )
            }
        }
        rule.onNodeWithTag("searchField").performTextInput("milk")
        rule.onNodeWithTag("searchField").performImeAction()
        assertTrue(fired)
    }

    private fun fieldWidth(): Float =
        rule.onNodeWithTag("searchField").fetchSemanticsNode().boundsInRoot.width

    private fun setAnimatorScale(scale: Float) {
        Settings.Global.putFloat(
            ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            scale,
        )
    }
}
