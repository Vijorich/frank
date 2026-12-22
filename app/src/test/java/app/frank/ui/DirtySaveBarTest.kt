package app.frank.ui

import android.provider.Settings
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.settings.ThemeMode
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * DESIGN.md §3.5 dirty-save-bar contract: the bar rises from the bottom edge and
 * leaves the same way, the scroll tail follows it on the same token, and reduced
 * motion swaps both in place.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp")
class DirtySaveBarTest {

    @get:Rule
    val rule = createComposeRule()

    private fun setAnimatorScale(scale: Float) {
        Settings.Global.putFloat(
            ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            scale,
        )
    }

    /** Per-frame reading of a tag's height; null while the node is absent. */
    private fun sampleHeight(tag: String, frames: Int = 40): List<Float?> {
        val heights = mutableListOf<Float?>()
        repeat(frames) {
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
            heights.add(
                rule.onAllNodesWithTag(tag).fetchSemanticsNodes().firstOrNull()
                    ?.boundsInRoot?.height,
            )
        }
        return heights
    }

    private fun sampleTop(tag: String, frames: Int = 40): List<Float> {
        val tops = mutableListOf<Float>()
        repeat(frames) {
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
            rule.onAllNodesWithTag(tag).fetchSemanticsNodes().firstOrNull()?.let {
                tops.add(it.boundsInRoot.top)
            }
        }
        return tops
    }

    @Test
    fun `the bar grows from the bottom edge and shrinks away again`() {
        setAnimatorScale(1f)
        var visible by mutableStateOf(false)
        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(400.dp)
                ) {
                    DirtySaveBar(
                        visible = visible,
                        onSave = {},
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }
        }
        rule.onNodeWithTag("dirtySaveBar").assertDoesNotExist()

        rule.mainClock.autoAdvance = false
        try {
            rule.runOnIdle { visible = true }
            val entering = sampleHeight("dirtySaveBarContainer")
            val settled = entering.last { it != null }!!
            assertTrue(
                "the bar must grow from a smaller height (frames=$entering)",
                entering.filterNotNull().any { it > 0f && it < settled - 1f },
            )

            rule.runOnIdle { visible = false }
            val leaving = sampleHeight("dirtySaveBarContainer")
            assertTrue(
                "the bar must shrink through a smaller height (frames=$leaving)",
                leaving.filterNotNull().any { it > 0f && it < settled - 1f },
            )
            rule.waitForIdle()
            rule.onNodeWithTag("dirtySaveBar").assertDoesNotExist()
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `the scroll tail follows the bar instead of jumping`() {
        setAnimatorScale(1f)
        var dirty by mutableStateOf(false)
        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT) {
                Column {
                    Spacer(Modifier.dirtySaveBarClearance(dirty))
                    Text("tail", Modifier.testTag("tail"))
                }
            }
        }
        val collapsed = rule.onNodeWithTag("tail").fetchSemanticsNode().boundsInRoot.top

        rule.mainClock.autoAdvance = false
        try {
            rule.runOnIdle { dirty = true }
            val tops = sampleTop("tail")
            val settled = tops.last()
            assertTrue(
                "clearance must end above its collapsed height (collapsed=$collapsed settled=$settled)",
                settled > collapsed + 1f,
            )
            assertTrue(
                "clearance must grow through an intermediate height (samples=$tops)",
                tops.any { it > collapsed + 0.5f && it < settled - 0.5f },
            )
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `reduced motion shows and removes the bar without a spatial frame`() {
        setAnimatorScale(0f)
        try {
            var visible by mutableStateOf(false)
            rule.setContent {
                FrankTheme(mode = ThemeMode.LIGHT) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(400.dp)
                    ) {
                        DirtySaveBar(
                            visible = visible,
                            onSave = {},
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
            rule.mainClock.autoAdvance = false
            try {
                rule.runOnIdle { visible = true }
                val heights = sampleHeight("dirtySaveBarContainer")
                val settled = heights.filterNotNull().last()
                assertTrue(
                    "reduced motion must show the full bar in its first frame (frames=$heights)",
                    heights.filterNotNull().first() == settled,
                )

                rule.runOnIdle { visible = false }
                val exit = sampleHeight("dirtySaveBarContainer", frames = 10)
                assertTrue(
                    "reduced motion must not shrink the bar frame by frame (frames=$exit)",
                    exit.filterNotNull().all { it == settled },
                )
                rule.waitForIdle()
                rule.onNodeWithTag("dirtySaveBar").assertDoesNotExist()
            } finally {
                rule.mainClock.autoAdvance = true
            }
        } finally {
            setAnimatorScale(1f)
        }
    }
}
