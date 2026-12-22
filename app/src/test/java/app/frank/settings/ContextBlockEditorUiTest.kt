package app.frank.settings

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextRange
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.context.ContextBlock
import app.frank.context.ContextSettings
import app.frank.context.ContextTemplates
import app.frank.context.PromptVariables
import app.frank.ui.FrankTheme
import app.frank.settings.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ContextBlockEditorUiTest {

    @get:Rule
    val rule = createComposeRule()

    private fun contextSettings(): ContextSettings =
        ContextSettings(ApplicationProvider.getApplicationContext<Context>()).apply {
            replaceAll(app.frank.context.ContextSettingsSnapshot())
        }

    private fun hostSettings(contextSettings: ContextSettings) {
        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                CoachScreen(
                    deps = coachScreenDeps(
                        ApplicationProvider.getApplicationContext(),
                        contextSettings = contextSettings,
                    ),
                )
            }
        }
        rule.waitForIdle()
    }

    private fun hostDialog(
        block: ContextBlock = ContextBlock.SYSTEM_DATA,
        enabled: Boolean = true,
        template: String = "Date: {{DATE}}",
        vars: PromptVariables = PromptVariables(date = "2026-08-28", timezone = "Europe/Moscow"),
        onSave: (String, Boolean) -> Unit = { _, _ -> },
        onDismiss: () -> Unit = {},
    ) {
        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                ContextBlockEditorDialog(
                    block = block,
                    enabled = enabled,
                    template = template,
                    vars = vars,
                    defaultTemplate = ContextTemplates.defaultFor(block),
                    onSave = onSave,
                    onDismiss = onDismiss,
                )
            }
        }
        rule.waitForIdle()
    }

    @Test
    fun `coach section shows all four block rows`() {
        hostSettings(contextSettings())
        rule.onNodeWithText("System data").assertExists()
        rule.onNodeWithText("Health profile").assertExists()
        rule.onNodeWithTag("contextMemoryRow").assertExists()
        rule.onNodeWithText("Weekly summary").assertExists()
    }

    @Test
    fun `row tap opens the editor`() {
        hostSettings(contextSettings())
        rule.onNodeWithText("Health profile").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("contextBlockEditor").assertExists()
    }

    @Test
    fun `switch toggles the flag without opening the editor`() {
        val settings = contextSettings()
        hostSettings(settings)
        rule.onNodeWithTag("contextSystemDataRow").onChildren().filterToOne(isToggleable())
            .performScrollTo().performClick()
        rule.waitForIdle()
        assertFalse(settings.systemDataContextEnabled.value)
        rule.onNodeWithTag("contextBlockEditor").assertDoesNotExist()
    }

    @Test
    fun `editor toggle is staged and saved with the template`() {
        val settings = contextSettings()
        hostSettings(settings)
        rule.onNodeWithText("System data").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("contextBlockToggle").performClick()
        rule.waitForIdle()
        // Closing without saving must not change the stored flag.
        assertTrue(settings.systemDataContextEnabled.value)
        rule.onNodeWithTag("contextBlockSave").performClick()
        rule.waitForIdle()
        assertFalse(settings.systemDataContextEnabled.value)
    }

    @Test
    fun `variables button lists only the block variables`() {
        hostDialog(block = ContextBlock.SYSTEM_DATA)
        rule.onNodeWithTag("contextBlockVariables").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("varInsert_DATE").assertExists()
        rule.onNodeWithTag("varInsert_TIMEZONE").assertExists()
        rule.onNodeWithTag("varInsert_LOCALE").assertExists()
        rule.onNodeWithTag("varInsert_WIDGETS_STATUS").assertExists()
        rule.onNodeWithTag("varInsert_USERNAME").assertDoesNotExist()
    }

    @Test
    fun `weekly variables are filtered to the weekly block`() {
        hostDialog(block = ContextBlock.WEEKLY)
        rule.onNodeWithTag("contextBlockVariables").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("varInsert_WEEKLY_SNAPSHOT").assertExists()
        rule.onNodeWithTag("varInsert_WIDGETS_STATUS").assertDoesNotExist()
        rule.onNodeWithTag("varInsert_DATE").assertDoesNotExist()
    }

    @Test
    fun `variable tap inserts the token into the field`() {
        hostDialog(block = ContextBlock.SYSTEM_DATA, template = "Hello")
        rule.onNodeWithTag("contextBlockVariables").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("varInsert_DATE").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("contextBlockField").assert(hasText("Hello{{DATE}}"))
    }

    @Test
    fun `variable tap inserts at the exact cursor position`() {
        hostDialog(block = ContextBlock.SYSTEM_DATA, template = "Hello world")
        rule.onNodeWithTag("contextBlockField").performTextInputSelection(TextRange(5))
        rule.onNodeWithTag("contextBlockVariables").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("varInsert_DATE").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("contextBlockField").assert(hasText("Hello{{DATE}} world"))
    }

    @Test
    fun `eye shows the resolved preview`() {
        hostDialog(
            block = ContextBlock.SYSTEM_DATA,
            template = "Date: {{DATE}}\nZone: {{TIMEZONE}}",
            vars = PromptVariables(date = "2026-08-28", timezone = "Europe/Moscow"),
        )
        rule.onNodeWithTag("contextBlockEye").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("contextBlockPreview").assertExists()
        rule.onNodeWithText("Date: 2026-08-28", substring = true).assertExists()
        rule.onNodeWithText("Zone: Europe/Moscow", substring = true).assertExists()
        rule.onNodeWithTag("contextBlockField").assertDoesNotExist()
    }

    @Test
    fun `preview mode hides edit actions but keeps save`() {
        hostDialog()
        rule.onNodeWithTag("contextBlockEye").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("contextBlockVariables").assertDoesNotExist()
        rule.onNodeWithTag("contextBlockReset").assertDoesNotExist()
        rule.onNodeWithTag("contextBlockSave").assertExists()
    }

    @Test
    fun `reset restores the default template`() {
        hostDialog(block = ContextBlock.SYSTEM_DATA, template = "Custom")
        rule.onNodeWithTag("contextBlockReset").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("contextBlockField").assert(hasText(ContextTemplates.SYSTEM_DATA))
    }

    @Test
    fun `save reports the edited text and enabled state`() {
        val saved = mutableListOf<Pair<String, Boolean>>()
        hostDialog(template = "Base", onSave = { text, enabled -> saved += text to enabled })
        rule.onNodeWithTag("contextBlockField").performTextReplacement("Edited {{LOCALE}}")
        rule.onNodeWithTag("contextBlockSave").performClick()
        rule.waitForIdle()
        assertEquals(listOf("Edited {{LOCALE}}" to true), saved)
    }

    @Test
    fun `save persists the template to context settings`() {
        val settings = contextSettings()
        hostSettings(settings)
        rule.onNodeWithText("System data").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("contextBlockField").performTextReplacement("Today is {{DATE}}")
        rule.onNodeWithTag("contextBlockSave").performClick()
        rule.waitForIdle()
        assertEquals("Today is {{DATE}}", settings.systemDataTemplate.value)
        rule.onNodeWithTag("contextBlockEditor").assertDoesNotExist()
    }

    @Test
    fun `closing a dirty editor asks before discarding`() {
        var dismissed = 0
        hostDialog(template = "Base", onDismiss = { dismissed++ })
        rule.onNodeWithTag("contextBlockField").performTextReplacement("Edited")
        rule.onNodeWithContentDescription("Close").performClick()
        rule.waitForIdle()

        rule.onNodeWithText("Discard changes?").assertExists()
        assertEquals(0, dismissed)

        rule.onNodeWithTag("contextDiscardConfirm").performClick()
        rule.waitForIdle()
        assertEquals(1, dismissed)
    }

    @Test
    fun `closing a clean editor dismisses without a prompt`() {
        var dismissed = 0
        hostDialog(template = "Base", onDismiss = { dismissed++ })
        rule.onNodeWithContentDescription("Close").performClick()
        rule.waitForIdle()

        assertEquals(1, dismissed)
        rule.onNodeWithText("Discard changes?").assertDoesNotExist()
    }

    @Test
    fun `editor caps pasted templates at the shared maximum`() {
        val saved = mutableListOf<String>()
        hostDialog(template = "Base", onSave = { text, _ -> saved += text })
        rule.onNodeWithTag("contextBlockField")
            .performTextReplacement("x".repeat(ContextTemplates.MAX_TEMPLATE_LENGTH + 120))
        rule.onNodeWithTag("contextBlockSave").performClick()
        rule.waitForIdle()
        assertEquals(listOf(ContextTemplates.MAX_TEMPLATE_LENGTH), saved.map { it.length })
    }

    @Test
    fun `editor toggle reports the flip only on save`() {
        val saves = mutableListOf<Pair<String, Boolean>>()
        hostDialog(
            enabled = true,
            template = "Base",
            onSave = { text, enabled -> saves += text to enabled },
        )
        rule.onNodeWithTag("contextBlockToggle").performClick()
        rule.waitForIdle()
        assertEquals(emptyList<Pair<String, Boolean>>(), saves)
        rule.onNodeWithTag("contextBlockSave").performClick()
        rule.waitForIdle()
        assertEquals(listOf("Base" to false), saves)
    }

    @Suppress("DEPRECATION") // StateRestorationTester has no v2 counterpart yet.
    @Test
    fun `an editor draft is scoped to its block`() {
        var block by mutableStateOf(ContextBlock.PROFILE)
        val tester = StateRestorationTester(rule)
        tester.setContent {
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                key(block) {
                    ContextBlockEditorDialog(
                        block = block,
                        enabled = true,
                        template = ContextTemplates.defaultFor(block),
                        vars = PromptVariables(),
                        defaultTemplate = ContextTemplates.defaultFor(block),
                        onSave = { _, _ -> },
                        onDismiss = {},
                    )
                }
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag("contextBlockField").performTextReplacement("Draft profile")
        rule.waitForIdle()
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()

        // A different block must seed from its own template, not consume the draft.
        rule.runOnIdle { block = ContextBlock.MEMORY }
        rule.waitForIdle()
        rule.onNodeWithTag("contextBlockField")
            .assert(hasText(ContextTemplates.defaultFor(ContextBlock.MEMORY)))
    }
}
