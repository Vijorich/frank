package app.frank.chat

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.context.ContextUsage
import app.frank.ui.FrankTheme
import app.frank.settings.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ContextWarningBannerTest {

    @get:Rule
    val rule = createComposeRule()

    private fun usageWithPercent(percent: Int?) = ContextUsage(
        personaTokens = 0,
        blockTokens = emptyMap(),
        userTokens = 0,
        assistantTokens = 0,
        toolResultTokens = 0,
        toolDefsTokens = 0,
        imageTokens = 0,
        total = (percent ?: 0) * 100,
        budget = if (percent == null) null else 10_000,
        percent = percent,
    )

    private fun show(percent: Int?, onAction: () -> Unit = {}) {
        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                ContextWarningBanner(usage = usageWithPercent(percent), onAction = onAction)
            }
        }
    }

    @Test
    fun `banner appears at or above the warning threshold`() {
        show(85)
        rule.onNodeWithTag("context-warning-banner").assertIsDisplayed()
        rule.onNodeWithTag("context-warning-action").assertIsDisplayed()
    }

    @Test
    fun `banner hidden below threshold`() {
        show(50)
        rule.onNodeWithTag("context-warning-banner").assertDoesNotExist()
    }

    @Test
    fun `banner hidden without a budget`() {
        show(null)
        rule.onNodeWithTag("context-warning-banner").assertDoesNotExist()
    }

    @Test
    fun `action click fires callback once`() {
        var calls = 0
        show(90, onAction = { calls++ })
        rule.onNodeWithTag("context-warning-action").performClick()
        assertEquals(1, calls)
    }
}
