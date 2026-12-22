plugins {
    alias(libs.plugins.android.test)
    alias(libs.plugins.baselineprofile)
}

android {
    namespace = "app.frank.benchmark"
    compileSdk = 37

    defaultConfig {
        minSdk = 29
        targetSdk = 37
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Benchmarks run on the Gradle-managed emulator below (no physical device in
        // this setup); macrobenchmark asserts on generic emulators, the ATD image
        // used before did not. Numbers are only compared between GMD runs.
        testInstrumentationRunnerArguments["androidx.benchmark.suppressErrors"] = "EMULATOR"
    }

    // Targets the app's `benchmark` build type (release-identical, debug-signed).
    targetProjectPath = ":app"

    testOptions {
        managedDevices {
            localDevices {
                create("pixel8Api35") {
                    device = "Pixel 8"
                    apiLevel = 35
                    // The full aosp image, not aosp-atd: the trimmed ATD image emits
                    // no frame-timeline slices, which FrameTimingMetric requires
                    // (its traces came back with "no expect/actual slices").
                    systemImageSource = "aosp"
                }
            }
        }
    }
}

baselineProfile {
    // Profile generation and benchmarks run on the Gradle-managed device above;
    // no rooted connected device is required (macrobenchmark >= 1.2, API 33+).
    managedDevices += "pixel8Api35"
    useConnectedDevices = false
}

dependencies {
    implementation(libs.benchmark.macro.junit4)
    implementation(libs.androidx.test.runner)
    implementation(libs.androidx.test.junit)
}
