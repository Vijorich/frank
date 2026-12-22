package app.frank.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ApplicationProvider
import app.frank.context.ContextSettings
import app.frank.nav.LocalTopLevelReselect
import app.frank.nutrition.TestRepos
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsScrollRegressionTest {

    @get:Rule
    val rule = createComposeRule()

    private fun assertSwipeScrolls(firstRowText: String) {
        rule.waitForIdle()
        val before = rule.onNodeWithText(firstRowText).fetchSemanticsNode().boundsInRoot.top
        rule.onRoot().performTouchInput { swipeUp() }
        rule.waitForIdle()
        val after = rule.onNodeWithText(firstRowText).fetchSemanticsNode().boundsInRoot.top
        assertTrue("touch swipe did not scroll ($firstRowText): $before -> $after", after < before)
    }

    @Test
    fun `diary data scrolls`() {
        val repo = TestRepos.nutrition()
        rule.setContent {
            DiaryDataScreen(deps = testDiaryDataDeps(nutritionRepo = repo))
        }
        assertSwipeScrolls("Timezone")
    }

    @Test
    fun `coach scrolls`() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        rule.setContent {
            CoachScreen(
                deps = coachScreenDeps(
                    ctx,
                    contextSettings = ContextSettings(ctx)
                )
            )
        }
        assertSwipeScrolls("Personas")
    }

    @Test
    fun `appearance scrolls`() {
        rule.setContent { AppearanceScreen() }
        assertSwipeScrolls("Theme")
    }

    @Test
    fun `settings root scrolls`() {
        rule.setContent { SettingsScreen() }
        assertSwipeScrolls("Appearance")
    }

    @Test
    fun `settings root reselect returns to the expanded top`() {
        val reselects = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        rule.setContent {
            CompositionLocalProvider(LocalTopLevelReselect provides reselects) {
                SettingsScreen()
            }
        }
        rule.waitForIdle()
        val initialTop = rule.onNodeWithText("Appearance")
            .fetchSemanticsNode().boundsInRoot.top

        rule.onRoot().performTouchInput { swipeUp() }
        rule.waitForIdle()
        val scrolledTop = rule.onNodeWithText("Appearance")
            .fetchSemanticsNode().boundsInRoot.top
        assertTrue("swipe must scroll the settings root ($initialTop -> $scrolledTop)", scrolledTop < initialTop)

        rule.runOnUiThread { reselects.tryEmit(Unit) }
        rule.waitForIdle()
        val restoredTop = rule.onNodeWithText("Appearance")
            .fetchSemanticsNode().boundsInRoot.top
        // A bare scroll-to-0 leaves the collapsing bar collapsed, which puts the
        // first row higher than the fully expanded top state; the reselect must
        // restore both the scroll and the bar.
        assertEquals(
            "reselect must land on the fully expanded top state",
            initialTop,
            restoredTop,
            1f,
        )
    }
}
