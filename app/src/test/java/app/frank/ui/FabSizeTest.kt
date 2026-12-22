package app.frank.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import app.frank.R
import app.frank.settings.ThemeMode
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The one FAB scales with the window class: small on compact, medium when there is room. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h800dp-mdpi", sdk = [34])
class FabSizeTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `compact fab is small and wide fab is medium`() {
        var widthClass by mutableStateOf(WidthClass.COMPACT)
        rule.setContent {
            CompositionLocalProvider(LocalWidthClass provides widthClass) {
                FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                    AppFab(
                        label = "Add meal",
                        icon = ImageVector.vectorResource(R.drawable.add),
                        onClick = {},
                        modifier = Modifier.testTag("fab"),
                    )
                }
            }
        }

        val compactHeight = rule.onNodeWithTag("fab").fetchSemanticsNode().boundsInRoot.height
        widthClass = WidthClass.MEDIUM
        rule.waitForIdle()
        val mediumHeight = rule.onNodeWithTag("fab").fetchSemanticsNode().boundsInRoot.height

        assertTrue(
            "compact FAB should stay at the small 56dp size, was $compactHeight",
            compactHeight <= 57f,
        )
        assertTrue(
            "medium FAB should be larger than compact, compact=$compactHeight medium=$mediumHeight",
            mediumHeight > compactHeight,
        )
    }
}
