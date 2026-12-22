package app.frank.ui

import android.provider.Settings
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The chart data-change morph's spec contract (DESIGN.md §3.5 "Chart data
 *  change"): the one spec `SparklineHost` forwards to Vico's difference
 *  animation. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
class ChartMotionTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `reduced motion removes the chart data-change animation slot`() {
        setAnimatorScale(0f)
        var spec: AnimationSpec<Float>? = null
        rule.setContent { FrankTheme { spec = chartDataChangeSpec() } }
        // A null spec removes the host's animation slot entirely: the model
        // swap cannot depend on a clock that is not guaranteed to be scaled.
        assertNull("animator scale 0 must remove the morph slot so the swap snaps", spec)
    }

    @Test
    fun `normal motion supplies a chart data-change spec`() {
        setAnimatorScale(1f)
        var spec: AnimationSpec<Float>? = null
        rule.setContent { FrankTheme { spec = chartDataChangeSpec() } }
        // Not Vico's default: the fixed `Animation.DIFF_DURATION` tween is
        // replaced by the theme's default spatial spring, the token the rest
        // of the in-screen suite runs on.
        assertNotNull("the morph must run on the theme's spatial token, not Vico's fixed tween", spec)
    }

    @Test
    fun `entry reveal spec is supplied only when the one-shot pulse armed`() {
        setAnimatorScale(1f)
        var off: AnimationSpec<Float>? = null
        var on: AnimationSpec<Float>? = null
        rule.setContent {
            FrankTheme {
                off = chartEntrySpec(false)
                on = chartEntrySpec(true)
            }
        }
        assertNull("entry reveal must stay off without a pulse", off)
        assertNotNull("an armed pulse supplies the entry reveal spec", on)
    }

    @Test
    fun `reduced motion removes the chart entry reveal slot`() {
        setAnimatorScale(0f)
        var spec: AnimationSpec<Float>? = null
        rule.setContent { FrankTheme { spec = chartEntrySpec(true) } }
        assertNull("animator scale 0 must remove the entry reveal slot", spec)
    }

    @Test
    fun `one shot entry pulse arms on a transition and is consumed once`() {
        val pulse = OneShotEntryPulse(initialPresent = true)
        assertFalse("initial composition starts committed", pulse.consume())
        pulse.update(false)
        pulse.update(true)
        assertTrue("false -> true arms the pulse", pulse.consume())
        assertFalse("a consumed pulse does not replay", pulse.consume())
        pulse.update(false)
        pulse.update(true)
        assertTrue("a later empty -> data transition re-arms it", pulse.consume())
    }

    private fun setAnimatorScale(scale: Float) {
        Settings.Global.putFloat(
            ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            scale,
        )
    }
}
