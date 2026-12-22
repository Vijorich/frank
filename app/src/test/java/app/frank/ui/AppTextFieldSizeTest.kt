package app.frank.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
class AppTextFieldSizeTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `multiline variant reserves at least its 96dp minimum`() {
        rule.setContent {
            FrankTheme {
                Column {
                    AppTextField(
                        state = rememberTextFieldState(),
                        label = "Notes",
                        size = AppTextFieldSize.Multiline,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("multiline"),
                    )
                }
            }
        }
        val height = rule.onNodeWithTag("multiline").fetchSemanticsNode().boundsInRoot.height
        assertTrue("height was $height", height >= 96f)
    }

    @Test
    fun `standard variant keeps the M3 56dp minimum`() {
        rule.setContent {
            FrankTheme {
                AppTextField(
                    state = rememberTextFieldState(),
                    label = "Label",
                    size = AppTextFieldSize.Standard,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("standard"),
                )
            }
        }
        val height = rule.onNodeWithTag("standard").fetchSemanticsNode().boundsInRoot.height
        assertTrue("height was $height", height >= 56f)
    }
}
