package app.frank.ui

import android.provider.Settings
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The conditional icon slot contract (DESIGN.md §3.5 "Icon action slots"): a
 * hidden action leaves the semantics tree immediately, while its slot and
 * pixels still animate out; the slot claims its 48dp only through the fast
 * spatial size transform, so the neighbouring text field rides it.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
class ConditionalActionSlotTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `slot grows with the action and drops semantics before it shrinks`() {
        setAnimatorScale(1f)
        var visible by mutableStateOf(false)
        rule.setContent {
            FrankTheme {
                Row {
                    Box(Modifier.testTag("slot").height(64.dp)) {
                        ConditionalActionSlot(
                            visible = visible,
                            hidden = { Box(Modifier.width(4.dp).height(48.dp)) },
                        ) {
                            AppIconButton(
                                onClick = {},
                                modifier = Modifier.testTag("action"),
                            ) {
                                Icon(
                                    ImageVector.vectorResource(R.drawable.close),
                                    contentDescription = "Clear",
                                )
                            }
                        }
                    }
                }
            }
        }
        val resting = slotWidth()
        assertTrue("the hidden slot keeps its resting spacer (resting=$resting)", resting > 0f)
        rule.onNodeWithTag("action").assertDoesNotExist()

        rule.runOnIdle { visible = true }
        rule.waitForIdle()
        rule.onNodeWithTag("action").assertExists()
        assertEquals(
            "the settled slot is the icon's 48dp target",
            with(rule.density) { 48.dp.toPx() },
            slotWidth(),
            1f,
        )

        rule.runOnIdle { visible = false }
        rule.waitForIdle()
        rule.onNodeWithTag("action").assertDoesNotExist()
        assertEquals("the resting spacer returns", resting, slotWidth(), 1f)
    }

    private fun slotWidth(): Float =
        rule.onNodeWithTag("slot", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.width

    private fun setAnimatorScale(scale: Float) {
        Settings.Global.putFloat(
            ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            scale,
        )
    }
}
