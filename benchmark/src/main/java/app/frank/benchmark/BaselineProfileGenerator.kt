package app.frank.benchmark

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Generates a baseline profile on a Gradle-managed device.
 * Run with `./gradlew :app:generateReleaseBaselineProfile`; the profile lands
 * in `app/src/release/generated/baselineProfiles/` and ships with release builds
 * (loaded at install time via `profileinstaller`).
 *
 * Scope: process startup, the onboarding wizard (first run only), the three tab
 * roots, the rebuilt Health hub with its drill-downs and the measurements
 * panes. Driving relies on the managed device's en-US locale matching the app's
 * default English strings (Compose testTags are not exposed as resource ids);
 * [FrankUiDriver.completeOnboardingIfNeeded] walks the wizard once per install.
 *
 * The drive is guarded: if the wizard ever changes shape and the driver cannot
 * advance, generation degrades to startup-only coverage instead of failing —
 * verify a regenerated artifact actually covers the tab flows before committing
 * it (grep it for `HealthScreen`/`NutritionViewModel` class names).
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val baselineProfileRule = BaselineProfileRule()

    @Test
    fun startupAndCoreFlows() = baselineProfileRule.collect(
        packageName = "app.frank",
        includeInStartupProfile = true,
    ) {
        startActivityAndWait()
        device.waitForIdle()
        // The whole drive degrades to startup-only coverage if the wizard ever
        // changes shape; verify a regenerated artifact still covers the tabs.
        runCatching {
            FrankUiDriver.completeOnboardingIfNeeded(device)

            FrankUiDriver.openTab(device, "Health")
            FrankUiDriver.swipeUp(device)
            FrankUiDriver.swipeDown(device)
            FrankUiDriver.tapRow(device, "Body")
            device.waitForIdle()
            device.pressBack()
            device.waitForIdle()
            FrankUiDriver.tapRow(device, "Analytics")
            device.waitForIdle()
            device.pressBack()
            device.waitForIdle()

            FrankUiDriver.openTab(device, "Chats")
            // Chat history cannot be seeded deterministically; the journey still
            // covers chat creation, the transcript screen and its scroll path.
            FrankUiDriver.scrollChatTranscript(device)
            FrankUiDriver.openTab(device, "Settings")
            device.waitForIdle()
        }
    }
}
