package app.frank.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.provider.Settings
import app.frank.R
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
class ButtonMotionTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `loading swaps preserve button geometry and the existing label`() {
        setAnimatorScale(1f)
        var loading by mutableStateOf(false)
        rule.setContent {
            FrankTheme {
                Column {
                    AppTextButton(onClick = { loading = !loading }) { Text("Toggle loading") }
                    AppButton(
                        onClick = {},
                        loading = loading,
                        leadingIcon = ImageVector.vectorResource(R.drawable.add),
                        modifier = Modifier.testTag("button"),
                    ) { Text("Save") }
                    AppTextButton(
                        onClick = {},
                        loading = loading,
                        modifier = Modifier.testTag("textButton"),
                    ) { Text("Retry") }
                }
            }
        }
        val buttonHeight = height("button")
        val textButtonHeight = height("textButton")
        val saveLeft = rule.onNodeWithText("Save").fetchSemanticsNode().boundsInRoot.left
        // The iconless Retry has no leading slot at all, so its label must keep
        // the same left edge through the loading swap.
        val retryLeft = rule.onNodeWithText("Retry").fetchSemanticsNode().boundsInRoot.left
        progressNodes().assertCountEquals(0)

        rule.mainClock.autoAdvance = false
        try {
            rule.onNodeWithText("Toggle loading").performClick()
            rule.mainClock.advanceTimeByFrame()
            rule.mainClock.advanceTimeBy(48)
            rule.waitForIdle()
            // Only the icon button swaps in a spinner: the iconless text button
            // renders no leading slot at all.
            progressNodes().assertCountEquals(1)
            assertEquals(buttonHeight, height("button"), 0.5f)
            assertEquals(textButtonHeight, height("textButton"), 0.5f)
            assertEquals(
                "the label must not shift when the leading icon changes",
                saveLeft,
                rule.onNodeWithText("Save").fetchSemanticsNode().boundsInRoot.left,
                0.5f,
            )
            assertEquals(
                "an iconless button's label must not shift while loading",
                retryLeft,
                rule.onNodeWithText("Retry").fetchSemanticsNode().boundsInRoot.left,
                0.5f,
            )

            rule.mainClock.advanceTimeBy(2_000)
            rule.onNodeWithText("Toggle loading").performClick()
            rule.mainClock.advanceTimeBy(2_000)
            rule.waitForIdle()
            progressNodes().assertCountEquals(0)
            assertEquals(buttonHeight, height("button"), 0.5f)
            assertEquals(textButtonHeight, height("textButton"), 0.5f)
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    private fun progressNodes() = rule.onAllNodes(
        SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo),
        useUnmergedTree = true,
    )

    private fun height(tag: String): Float =
        rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.height

    private fun setAnimatorScale(scale: Float) {
        Settings.Global.putFloat(
            ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            scale,
        )
    }
}
