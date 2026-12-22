package app.frank.ui

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.settings.ThemeMode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
@OptIn(ExperimentalMaterial3Api::class)
class AdaptiveHostsTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `expanded sheet uses the floating surface`() {
        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                CompositionLocalProvider(LocalWidthClass provides WidthClass.EXPANDED) {
                    AppAdaptiveSheet(onDismissRequest = {}) {
                        Text("Sheet body")
                    }
                }
            }
        }

        rule.onNodeWithTag("adaptive-sheet-floating").assertExists()
        rule.onNodeWithText("Sheet body").assertExists()
    }

    @Test
    fun `compact editor stays fullscreen and medium editor floats`() {
        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                CompositionLocalProvider(LocalWidthClass provides WidthClass.COMPACT) {
                    AppAdaptiveEditorDialog(onDismissRequest = {}, title = "Compact editor") {
                        Text("Compact body")
                    }
                }
            }
        }
        rule.onNodeWithTag("adaptive-editor-floating").assertDoesNotExist()
        rule.onNodeWithText("Compact body").assertExists()
    }

    @Test
    fun `medium editor uses the bounded floating dialog`() {
        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                CompositionLocalProvider(LocalWidthClass provides WidthClass.MEDIUM) {
                    AppAdaptiveEditorDialog(onDismissRequest = {}, title = "Medium editor") {
                        Text("Medium body")
                    }
                }
            }
        }
        rule.onNodeWithTag("adaptive-editor-floating").assertExists()
        rule.onNodeWithText("Medium body").assertExists()
    }
}
