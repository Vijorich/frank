package app.frank.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The value odometer reads its target through one lifetime collector. A value that
 * arrives mid-roll is conflated and applied after the current roll settles, so a
 * rapid commit never snaps the digits back to zero and replays the previous target.
 * Writes are never delayed: the announced value is the committed target, not the
 * in-flight visual pair (the same cleared-node contract the Diary panel asserts).
 * `onRollStart` is the seam that pins the retarget itself: a conflated commit
 * starts no roll of its own, and the next roll departs from the settled
 * intermediate rather than replaying the skipped target.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
class OdometerMotionTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `rapid commits announce and settle on the latest value`() {
        setAnimatorScale(1f)
        var value by mutableStateOf("10")
        rule.setContent {
            FrankTheme {
                AnimatedValueText(
                    value = value,
                    style = MaterialTheme.typography.headlineSmall,
                    contentDescription = "odometer",
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("odometer").assertTextEquals("10")

        rule.mainClock.autoAdvance = false
        try {
            rule.runOnIdle { value = "20" }
            rule.mainClock.advanceTimeByFrame()
            rule.runOnIdle { value = "30" }
            rule.mainClock.advanceTimeByFrame()
            rule.runOnIdle { value = "40" }
            rule.mainClock.advanceTimeByFrame()
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()

            // Writes are never delayed: the announced value is the latest target,
            // even while the digits still roll toward it.
            rule.onNodeWithContentDescription("odometer").assertTextEquals("40")

            // The conflated roll settles on the latest target without replaying
            // an intermediate one.
            rule.mainClock.advanceTimeBy(3_000)
            rule.waitForIdle()
            rule.onNodeWithContentDescription("odometer").assertTextEquals("40")
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    /**
     * The retarget contract, observed at the roll boundary: 10→20 starts a roll,
     * 30 and 40 arrive while it runs, and only 40 survives the conflation. The
     * first roll completes from the committed 10, then the next roll departs from
     * the settled intermediate 20 toward 40 — 30 is never rolled. (Under a
     * per-commit implementation the log would be 10→20, 20→30, 30→40.)
     */
    @Test
    fun `a mid-roll commit retargets from the settled roll without replaying`() {
        setAnimatorScale(1f)
        var value by mutableStateOf("10")
        val rollStarts = CopyOnWriteArrayList<Pair<String, String>>()
        rule.setContent {
            FrankTheme {
                AnimatedValueText(
                    value = value,
                    style = MaterialTheme.typography.headlineSmall,
                    contentDescription = "odometer",
                    onRollStart = { from, to -> rollStarts.add(from to to) },
                )
            }
        }
        rule.waitForIdle()
        assertTrue("first composition starts committed, no roll", rollStarts.isEmpty())

        rule.mainClock.autoAdvance = false
        try {
            // Start the first roll and stop the clock right after it is observed, so
            // the commits below land while it is still in flight. (The effect's
            // dispatch runs on idle, so each step advances a frame then idles.)
            rule.runOnIdle { value = "20" }
            var frames = 0
            while (rollStarts.isEmpty() && frames++ < 30) {
                rule.mainClock.advanceTimeBy(16)
                rule.runOnIdle { }
            }
            assertEquals(listOf("10" to "20"), rollStarts)

            // Mid-roll commits are conflated: the in-flight roll is not restarted
            // and no intermediate target is rolled.
            rule.runOnIdle { value = "30" }
            rule.runOnIdle { value = "40" }
            assertEquals(listOf("10" to "20"), rollStarts)

            // Settle the first roll, then let the conflated target start its own.
            rule.mainClock.advanceTimeBy(3_000)
            assertEquals(listOf("10" to "20", "20" to "40"), rollStarts)

            rule.mainClock.advanceTimeBy(3_000)
            rule.waitForIdle()
            assertEquals(listOf("10" to "20", "20" to "40"), rollStarts)
            rule.onNodeWithContentDescription("odometer").assertTextEquals("40")
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `a first-appearance baseline rolls in from zero while announcing the target`() {
        setAnimatorScale(1f)
        val rollStarts = CopyOnWriteArrayList<Pair<String, String>>()
        rule.mainClock.autoAdvance = false
        try {
            rule.setContent {
                FrankTheme {
                    AnimatedValueText(
                        value = "40",
                        style = MaterialTheme.typography.headlineSmall,
                        contentDescription = "odometer",
                        enterFrom = "0",
                        onRollStart = { from, to -> rollStarts.add(from to to) },
                    )
                }
            }
            var frames = 0
            while (rollStarts.isEmpty() && frames++ < 30) {
                rule.mainClock.advanceTimeByFrame()
                rule.runOnIdle { }
            }
            assertEquals(listOf("0" to "40"), rollStarts)
            rule.onNodeWithContentDescription("odometer").assertTextEquals("40")
            rule.mainClock.advanceTimeBy(3_000)
            rule.waitForIdle()
            assertEquals(listOf("0" to "40"), rollStarts)
            rule.onNodeWithContentDescription("odometer").assertTextEquals("40")
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    private fun setAnimatorScale(scale: Float) {
        Settings.Global.putFloat(
            ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            scale,
        )
    }
}
