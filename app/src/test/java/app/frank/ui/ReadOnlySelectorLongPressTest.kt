package app.frank.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
class ReadOnlySelectorLongPressTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `long press invokes the menu action exactly once`() {
        var clicks = 0
        var longClicks = 0
        rule.setContent {
            FrankTheme {
                ReadOnlySelectorField(
                    value = "Lunch",
                    label = "Meal",
                    onClick = { clicks++ },
                    onLongClick = { longClicks++ },
                    modifier = Modifier.testTag("selector"),
                )
            }
        }

        rule.onNodeWithTag("selector").performTouchInput { longClick() }
        rule.waitForIdle()
        assertEquals(0, clicks)
        assertEquals(1, longClicks)
    }
}
