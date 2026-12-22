package app.frank.ui

import android.graphics.Bitmap
import android.provider.Settings
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.settings.ThemeMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The morphing spinner runs on the Compose clock, which ignores the system animator
 *  scale, so at "Remove animations" it would spin forever. [AppLoadingIndicator] must
 *  freeze at that setting and keep animating at scale 1; pixel captures 700ms apart
 *  tell the two apart. The indicator enters through a state write because that is the
 *  one rhythm that reliably starts animations under this test rule (the same
 *  runOnIdle + frame-pump interleave as NavGestureProofTest). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AppLoadingIndicatorTest {

    @get:Rule
    val rule = createComposeRule()

    private fun setAnimatorScale(scale: Float) {
        Settings.Global.putFloat(
            ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            scale,
        )
    }

    /** Composes the indicator behind a gate, opens it on the UI thread, then captures
     *  two frames 700ms of advanced clock apart. */
    private fun capturePairAtScale(scale: Float): Pair<Bitmap, Bitmap> {
        setAnimatorScale(scale)
        val show = mutableStateOf(false)
        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                if (show.value) AppLoadingIndicator()
            }
        }
        rule.mainClock.autoAdvance = false
        try {
            rule.runOnIdle { show.value = true }
            rule.waitForIdle()
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
            val first = capture()
            val second = capture()
            return first to second
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }

    private fun capture(): Bitmap {
        rule.mainClock.advanceTimeBy(700)
        rule.waitForIdle()
        return rule.onRoot().captureToImage().asAndroidBitmap()
    }

    private fun assertSomethingRendered(bitmap: Bitmap) {
        val background = bitmap.getPixel(0, 0)
        var foundOtherPixel = false
        for (x in 0 until bitmap.width step 8) {
            for (y in 0 until bitmap.height step 8) {
                if (bitmap.getPixel(x, y) != background) {
                    foundOtherPixel = true
                    break
                }
            }
        }
        assertTrue("the indicator must render a shape", foundOtherPixel)
    }

    @Test
    fun `reduced motion freezes the indicator`() {
        val (first, second) = capturePairAtScale(0f)

        assertSomethingRendered(first)
        assertTrue(
            "two captures 700ms apart must be identical at animator scale 0",
            first.sameAs(second),
        )
    }

    @Test
    fun `default motion keeps the indicator animating`() {
        val (first, second) = capturePairAtScale(1f)

        assertSomethingRendered(first)
        assertFalse(
            "two captures 700ms apart must differ at animator scale 1",
            first.sameAs(second),
        )
    }

    @Test
    fun `turning animations off mid-session freezes the indicator`() {
        setAnimatorScale(1f)
        val show = mutableStateOf(false)
        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                if (show.value) AppLoadingIndicator()
            }
        }
        rule.mainClock.autoAdvance = false
        try {
            rule.runOnIdle { show.value = true }
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
            val movingA = capture()
            val movingB = capture()
            assertFalse("the indicator must animate while scale is 1", movingA.sameAs(movingB))

            rule.runOnIdle { setAnimatorScale(0f) }
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
            val frozenA = capture()
            val frozenB = capture()
            assertTrue(
                "the mid-session observer must freeze the indicator at scale 0",
                frozenA.sameAs(frozenB),
            )
        } finally {
            rule.mainClock.autoAdvance = true
            setAnimatorScale(1f)
        }
    }

    /** The frozen form is Material's determinate overload; without the override a
     *  screen reader would announce a fixed percentage instead of "in progress". */
    @Test
    fun `reduced motion keeps the indicator indeterminate for accessibility`() {
        setAnimatorScale(0f)
        try {
            rule.setContent {
                FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                    AppLoadingIndicator(Modifier.testTag("loading"))
                }
            }
            rule.waitForIdle()
            rule.onNodeWithTag("loading")
                .assertRangeInfoEquals(ProgressBarRangeInfo.Indeterminate)
        } finally {
            setAnimatorScale(1f)
        }
    }

    @Test
    fun `optional label describes the loading process`() {
        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                AppLoadingIndicator(contentDescription = "Loading models")
            }
        }

        rule.onNodeWithContentDescription("Loading models")
            .assertRangeInfoEquals(ProgressBarRangeInfo.Indeterminate)
    }
}
