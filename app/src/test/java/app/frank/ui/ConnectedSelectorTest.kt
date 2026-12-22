package app.frank.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.collections.immutable.toImmutableList
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ConnectedSelectorTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `tagFor lands on the option nodes`() {
        var selected by mutableStateOf("aa")
        rule.setContent {
            FrankTheme {
                ConnectedSelector(
                    options = listOf("aa" to "aa", "bb" to "bb").toImmutableList(),
                    selected = selected,
                    onSelect = { selected = it },
                    tagFor = { "opt_$it" },
                )
            }
        }
        rule.onNodeWithTag("opt_bb").performClick()
        rule.onNodeWithText("bb").assertIsSelected()
    }

    @Test
    fun `enabledFor disables an option without removing it from the group`() {
        var selected by mutableStateOf("aa")
        rule.setContent {
            FrankTheme {
                ConnectedSelector(
                    options = listOf("aa" to "aa", "bb" to "bb").toImmutableList(),
                    selected = selected,
                    onSelect = { selected = it },
                    tagFor = { "opt_$it" },
                    enabledFor = { it != "bb" },
                )
            }
        }
        rule.onNodeWithTag("opt_bb").assertIsNotEnabled()
        rule.onNodeWithText("bb").assertIsNotSelected()
        rule.onNodeWithTag("opt_aa").assertIsEnabled()
    }
}
