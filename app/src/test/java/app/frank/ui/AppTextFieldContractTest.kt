package app.frank.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
class AppTextFieldContractTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `error text and character limit are exposed as field semantics`() {
        val message = "Use three characters or fewer"
        var trailingClicked = false
        rule.setContent {
            FrankTheme {
                AppTextField(
                    state = rememberTextFieldState("four"),
                    label = "Label",
                    isError = true,
                    supportingText = message,
                    characterLimit = 3,
                    trailingIcon = {
                        Text("g", Modifier.clickable { trailingClicked = true })
                    },
                    modifier = Modifier.testTag("field"),
                )
            }
        }

        val config = rule.onNodeWithTag("field").fetchSemanticsNode().config
        assertEquals(message, config[SemanticsProperties.Error])
        assertEquals(3, config[SemanticsProperties.MaxTextLength])
        rule.onNodeWithContentDescription("Error", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("g").assertIsDisplayed().performClick()
        assertTrue("error icon displaced the trailing action", trailingClicked)
    }

    @Test
    fun `character counter keeps helper text and updates with the field`() {
        rule.setContent {
            FrankTheme {
                AppTextField(
                    state = rememberTextFieldState("abc"),
                    label = "Label",
                    supportingText = "Helper",
                    characterLimit = 8,
                    modifier = Modifier.testTag("field"),
                )
            }
        }

        rule.onNodeWithText("Helper").assertExists()
        rule.onNodeWithContentDescription("Character count: 3 of 8", useUnmergedTree = true)
            .assertExists()
        rule.onNodeWithTag("field").performTextReplacement("abcd")
        rule.onNodeWithContentDescription("Character count: 4 of 8", useUnmergedTree = true)
            .assertExists()
    }

    @Test
    fun `helper and counter stay visible without overlap at 200 percent text`() {
        rule.setContent {
            FrankTheme {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                    AppTextField(
                        state = rememberTextFieldState("abc"),
                        label = "Label",
                        supportingText = "Supporting text that wraps",
                        characterLimit = 8,
                        modifier = Modifier.testTag("field"),
                    )
                }
            }
        }

        val rootWidth = rule.onRoot().fetchSemanticsNode().boundsInRoot.width
        val helper = rule.onNodeWithText("Supporting text that wraps", useUnmergedTree = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val counter = rule.onNodeWithContentDescription(
            "Character count: 3 of 8",
            useUnmergedTree = true,
        ).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("counter escaped the field", counter.right <= rootWidth + 0.5f)
        assertTrue("counter overlaps helper text", helper.right <= counter.left + 0.5f)
    }

    @Test
    fun `visible secrets switch the IME to visible password mode`() {
        val base = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next)

        assertEquals(KeyboardType.Password, secureKeyboardOptions(true, base).keyboardType)
        val visible = secureKeyboardOptions(false, base)
        assertEquals(KeyboardType.PasswordVisible, visible.keyboardType)
        assertEquals(ImeAction.Next, visible.imeAction)
        assertEquals(false, visible.autoCorrectEnabled)
    }
}
