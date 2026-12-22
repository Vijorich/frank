package app.frank.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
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
class ChipGroupTest {

    @get:Rule
    val rule = createComposeRule()

    private fun roleOf(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    @Test
    fun `single choice exposes radio selection semantics`() {
        rule.setContent {
            ChipGroup(
                options = listOf("aa", "bb").toImmutableList(),
                selected = "aa",
                optionLabel = { it },
                onSelect = {},
            )
        }
        rule.onNodeWithText("aa").assertIsSelected().assert(roleOf(Role.RadioButton))
        rule.onNodeWithText("bb").assertIsNotSelected().assert(roleOf(Role.RadioButton))
    }

    @Test
    fun `tapping an unselected option selects it, retapping the selected one never deselects`() {
        val picked = mutableListOf<String>()
        rule.setContent {
            ChipGroup(
                options = listOf("aa", "bb").toImmutableList(),
                selected = "aa",
                optionLabel = { it },
                onSelect = picked::add,
            )
        }
        rule.onNodeWithText("bb").performClick()
        rule.onNodeWithText("aa").performClick()
        assertEquals(listOf("bb"), picked)
    }

    @Test
    fun `a lone option renders standalone and a lone group still selects`() {
        val picked = mutableListOf<String>()
        rule.setContent {
            ChipGroup(
                options = listOf("only").toImmutableList(),
                selected = null,
                optionLabel = { it },
                onSelect = picked::add,
            )
        }
        rule.onNodeWithText("only").performClick()
        assertEquals(listOf("only"), picked)
    }

}
