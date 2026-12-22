package app.frank.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
class ProgressMotionTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `committed progress interpolates without replaying the initial value`() {
        setAnimatorScale(1f)
        var target by mutableStateOf(0.2f)
        rule.setContent {
            FrankTheme {
                Column {
                    AppTextButton(onClick = { target = 0.8f }) { Text("Change") }
                    CalorieRing(
                        progress = target,
                        centerTop = "20%",
                        centerBottom = "goal",
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.testTag("ring"),
                    )
                    FlatTrack(
                        targetProgress = target,
                        color = MaterialTheme.colorScheme.primary,
                        isOver = false,
                        modifier = Modifier.testTag("flat"),
                    )
                    WavyTrack(
                        targetProgress = target,
                        color = MaterialTheme.colorScheme.primary,
                        isOver = false,
                        modifier = Modifier.testTag("wavy"),
                    )
                }
            }
        }
        listOf("ring", "flat", "wavy").forEach { tag ->
            assertEquals("initial value must not animate from zero", 0.2f, progress(tag), 0.001f)
        }

        rule.mainClock.autoAdvance = false
        try {
            rule.onNodeWithText("Change").performClick()
            rule.mainClock.advanceTimeByFrame()
            rule.mainClock.advanceTimeBy(100)
            rule.waitForIdle()
            listOf("ring", "flat", "wavy").forEach { tag ->
                val value = progress(tag)
                assertTrue(
                    "$tag must be between the old and new values, was $value",
                    value > 0.2f && value < 0.8f,
                )
            }
            rule.mainClock.advanceTimeBy(2_000)
            rule.waitForIdle()
            listOf("ring", "flat", "wavy").forEach { tag ->
                assertEquals("$tag must settle on the committed value", 0.8f, progress(tag), 0.001f)
            }
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `entry from zero fills to the committed value`() {
        setAnimatorScale(1f)
        rule.mainClock.autoAdvance = false
        try {
            rule.setContent {
                FrankTheme {
                    Column {
                        CalorieRing(
                            progress = 0.6f,
                            centerTop = "60%",
                            centerBottom = "goal",
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.testTag("ring"),
                            enterFromZero = true,
                        )
                        FlatTrack(
                            targetProgress = 0.6f,
                            color = MaterialTheme.colorScheme.primary,
                            isOver = false,
                            modifier = Modifier.testTag("flat"),
                            enterFromZero = true,
                        )
                        WavyTrack(
                            targetProgress = 0.6f,
                            color = MaterialTheme.colorScheme.primary,
                            isOver = false,
                            modifier = Modifier.testTag("wavy"),
                            enterFromZero = true,
                        )
                    }
                }
            }
            rule.mainClock.advanceTimeByFrame()
            listOf("ring", "flat", "wavy").forEach { tag ->
                val initial = progress(tag)
                assertTrue("$tag must start from zero, was $initial", initial < 0.2f)
            }
            rule.mainClock.advanceTimeBy(100)
            rule.waitForIdle()
            listOf("ring", "flat", "wavy").forEach { tag ->
                val value = progress(tag)
                assertTrue(
                    "$tag must be mid-fill between zero and the target, was $value",
                    value > 0f && value < 0.6f,
                )
            }
            rule.mainClock.advanceTimeBy(2_000)
            rule.waitForIdle()
            listOf("ring", "flat", "wavy").forEach { tag ->
                assertEquals("$tag must settle on the committed value", 0.6f, progress(tag), 0.001f)
            }
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `entry from zero snaps under reduced motion`() {
        setAnimatorScale(0f)
        try {
            rule.setContent {
                FrankTheme {
                    FlatTrack(
                        targetProgress = 0.6f,
                        color = MaterialTheme.colorScheme.primary,
                        isOver = false,
                        modifier = Modifier.testTag("flat"),
                        enterFromZero = true,
                    )
                }
            }
            rule.waitForIdle()
            assertEquals(0.6f, progress("flat"), 0.001f)
        } finally {
            setAnimatorScale(1f)
        }
    }

    @Test
    fun `entry pulse latches only after an in-place false to true transition`() {
        var present by mutableStateOf(true)
        var recomposition by mutableStateOf(0)
        val pulses = mutableListOf<Boolean>()
        rule.setContent {
            recomposition
            val pulse = rememberEntryPulse(present)
            SideEffect { pulses.add(pulse) }
        }
        rule.waitForIdle()
        assertEquals("initial presentation must not pulse", false, pulses.last())
        rule.runOnIdle { present = false }
        rule.waitForIdle()
        assertEquals("leaving presence must not pulse", false, pulses.last())
        rule.runOnIdle { present = true }
        rule.waitForIdle()
        assertEquals("false -> true transition must arm entry", true, pulses.last())
        rule.runOnIdle { recomposition += 1 }
        rule.waitForIdle()
        assertEquals("the latch holds while present stays true", true, pulses.last())
        rule.runOnIdle { present = false }
        rule.waitForIdle()
        assertEquals("leaving presence clears the latch", false, pulses.last())
    }

    @Test
    fun `direct progress bypasses interpolation`() {
        setAnimatorScale(1f)
        var target by mutableStateOf(0.2f)
        rule.setContent {
            FrankTheme {
                Column {
                    AppTextButton(onClick = { target = 0.8f }) { Text("Change") }
                    FlatTrack(
                        targetProgress = target,
                        color = MaterialTheme.colorScheme.primary,
                        isOver = false,
                        modifier = Modifier.testTag("flat"),
                        animate = false,
                    )
                }
            }
        }
        rule.mainClock.autoAdvance = false
        try {
            rule.onNodeWithText("Change").performClick()
            rule.mainClock.advanceTimeByFrame()
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
            assertEquals(0.8f, progress("flat"), 0.001f)
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `reduced motion snaps every determinate variant`() {
        setAnimatorScale(0f)
        try {
            var target by mutableStateOf(0.2f)
            rule.setContent {
                FrankTheme {
                    Column {
                        AppTextButton(onClick = { target = 0.8f }) { Text("Change") }
                        CalorieRing(
                            progress = target,
                            centerTop = "20%",
                            centerBottom = "goal",
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.testTag("ring"),
                        )
                        FlatTrack(
                            targetProgress = target,
                            color = MaterialTheme.colorScheme.primary,
                            isOver = false,
                            modifier = Modifier.testTag("flat"),
                        )
                        WavyTrack(
                            targetProgress = target,
                            color = MaterialTheme.colorScheme.primary,
                            isOver = false,
                            modifier = Modifier.testTag("wavy"),
                        )
                    }
                }
            }
            rule.mainClock.autoAdvance = false
            try {
                rule.onNodeWithText("Change").performClick()
                rule.mainClock.advanceTimeByFrame()
                rule.mainClock.advanceTimeByFrame()
                rule.waitForIdle()
                listOf("ring", "flat", "wavy").forEach { tag ->
                    assertEquals("$tag must snap under reduced motion", 0.8f, progress(tag), 0.001f)
                }
            } finally {
                rule.mainClock.autoAdvance = true
            }
        } finally {
            setAnimatorScale(1f)
        }
    }

    private fun progress(tag: String): Float {
        val node = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        val range = runCatching {
            node.config[SemanticsProperties.ProgressBarRangeInfo]
        }.getOrNull() ?: node.children.firstNotNullOf { child ->
            runCatching { child.config[SemanticsProperties.ProgressBarRangeInfo] }.getOrNull()
        }
        return range.current
    }

    private fun setAnimatorScale(scale: Float) {
        Settings.Global.putFloat(
            ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            scale,
        )
    }
}
