package app.frank.benchmark

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Cold-start benchmark against the app's `benchmark` build type
 * (release-identical R8, debug-signed). The UI gates its first content frame
 * on `App.graph.appStartup.dataReady` (five stores) and calls
 * `reportFullyDrawn()` once the post-dataReady navigation first renders, so
 * `timeToFullDrawnMs` measures the full "launch to useful content" path
 * instead of the loading-spinner frame.
 *
 * Run on a Gradle-managed device:
 * ```
 * ./gradlew :benchmark:pixel8Api35BenchmarkReleaseAndroidTest
 * ```
 * Compare `CompilationMode.None` (no profile) vs `Partial` (with baseline
 * profile) to decide whether startup work must be split further.
 */
@RunWith(AndroidJUnit4::class)
class StartupBenchmark {

    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun coldStartNoProfile() = startup(CompilationMode.None())

    @Test
    fun coldStartWithBaselineProfile() =
        startup(CompilationMode.Partial(baselineProfileMode = BaselineProfileMode.Require))

    private fun startup(compilationMode: CompilationMode) = benchmarkRule.measureRepeated(
        packageName = "app.frank",
        metrics = listOf(StartupTimingMetric()),
        compilationMode = compilationMode,
        // COLD makes the library kill the app and perform the measured launch
        // itself; the setup block must not launch the app.
        startupMode = StartupMode.COLD,
        iterations = 5,
        setupBlock = {
            pressHome()
        },
    ) {
        device.waitForIdle()
    }
}
