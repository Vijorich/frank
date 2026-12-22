package app.frank.benchmark

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Frame-timing benchmarks for the flows where motion is felt: bottom-tab switches
 * (fade-through over a cold recomposition of the target tab), hub scrolling,
 * drill-down push/pop (pageSpec slide with 25% parallax) and the chat transcript
 * (created through the New-chat button; its history cannot be seeded, so the
 * fling runs on the empty transcript).
 *
 * Run on the Gradle-managed device:
 * ```
 * ./gradlew :benchmark:pixel8Api35BenchmarkReleaseAndroidTest \
 *   -Pandroid.testInstrumentationRunnerArguments.class=app.frank.benchmark.JankBenchmark
 * ```
 * The first setup of the first iteration walks the onboarding wizard once
 * ([FrankUiDriver.completeOnboardingIfNeeded]); every later iteration starts on
 * the tabs. Numbers are only comparable before/after on the same managed device,
 * not against physical-device field data.
 */
@RunWith(AndroidJUnit4::class)
class JankBenchmark {

    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun tabSwitches() = measureUi(
        compilationMode = CompilationMode.Partial(
            baselineProfileMode = BaselineProfileMode.Require,
        ),
        iterations = 10,
    ) {
        FrankUiDriver.openTab(device, "Health")
        FrankUiDriver.openTab(device, "Chats")
        FrankUiDriver.openTab(device, "Settings")
        FrankUiDriver.openTab(device, "Chats")
    }

    @Test
    fun tabSwitchesNoProfile() = measureUi(
        compilationMode = CompilationMode.None(),
        iterations = 10,
    ) {
        FrankUiDriver.openTab(device, "Health")
        FrankUiDriver.openTab(device, "Chats")
        FrankUiDriver.openTab(device, "Settings")
        FrankUiDriver.openTab(device, "Chats")
    }

    @Test
    fun healthHubScroll() = measureUi(
        compilationMode = CompilationMode.Partial(
            baselineProfileMode = BaselineProfileMode.Require,
        ),
        iterations = 8,
    ) {
        FrankUiDriver.openTab(device, "Health")
        repeat(3) { FrankUiDriver.swipeUp(device) }
        repeat(3) { FrankUiDriver.swipeDown(device) }
    }

    @Test
    fun drillDownPushPop() = measureUi(
        compilationMode = CompilationMode.Partial(
            baselineProfileMode = BaselineProfileMode.Require,
        ),
        iterations = 8,
    ) {
        FrankUiDriver.openTab(device, "Health")
        FrankUiDriver.tapRow(device, "Analytics")
        device.waitForIdle()
        device.pressBack()
        device.waitForIdle()
        FrankUiDriver.tapRow(device, "Body")
        device.waitForIdle()
        device.pressBack()
        device.waitForIdle()
    }

    @Test
    fun chatTranscriptScroll() = measureUi(
        compilationMode = CompilationMode.Partial(
            baselineProfileMode = BaselineProfileMode.Require,
        ),
        iterations = 8,
    ) {
        FrankUiDriver.openTab(device, "Chats")
        FrankUiDriver.scrollChatTranscript(device)
    }

    private fun measureUi(
        compilationMode: CompilationMode,
        iterations: Int,
        measureBlock: androidx.benchmark.macro.MacrobenchmarkScope.() -> Unit,
    ) = benchmarkRule.measureRepeated(
        packageName = "app.frank",
        metrics = listOf(FrameTimingMetric()),
        compilationMode = compilationMode,
        // WARM keeps the process alive between iterations; the setup block launches
        // the activity and walks onboarding on the very first iteration only.
        startupMode = StartupMode.WARM,
        iterations = iterations,
        setupBlock = {
            startActivityAndWait()
            FrankUiDriver.completeOnboardingIfNeeded(device)
        },
        measureBlock = measureBlock,
    )
}
