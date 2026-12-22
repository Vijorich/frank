package app.frank.nav

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.App
import app.frank.MainActivity
import app.frank.awaitText
import app.frank.onboarding.OnboardingPrefs
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class AnalyticsHubNavTest {

    @Suppress("unused")
    private val seedOnboardingDone =
        OnboardingPrefs.setDone(ApplicationProvider.getApplicationContext<Context>())

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    @Before
    fun waitForStores() {
        // dataReady is real IO (DB open + store warm-up): the compose rule's 1s default
        // loses on a loaded 2-fork machine; 10s keeps the bound without the landmine.
        rule.waitUntil(timeoutMillis = 10_000) { App.graph.appStartup.dataReady.value }
    }

    @Test
    fun `hub analytics row opens the screen and back returns to the hub`() {
        rule.awaitText("Analytics")
        rule.onNodeWithText("Analytics").performScrollTo().performClick()
        rule.awaitText("Not enough data yet")
        rule.onNodeWithText("Not enough data yet").assertIsDisplayed()

        rule.activity.onBackPressedDispatcher.onBackPressed()
        rule.awaitText("Profile")
        rule.onNodeWithText("Profile").performScrollTo().assertIsDisplayed()
    }
}
