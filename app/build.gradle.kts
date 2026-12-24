import java.time.Duration

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
    alias(libs.plugins.metro)
    alias(libs.plugins.baselineprofile)
}

// Every unit-test task applies this: testOptions.unitTests.all reaches only
// AGP-created Test tasks, so the serial task below calls the same function instead of
// keeping a second copy of the settings.
fun Test.applySuiteJvmTuning(maxForks: Int = 2, classesPerFork: Long = 15) {
    maxHeapSize = "2g"
    // Hard ceiling: a wedged Robolectric fork has no other timeout (a blocking test
    // condition once held a worker for 40+ minutes).
    timeout.set(Duration.ofMinutes(30))
    // 2 forks is the validated regime: 8 forks reproducibly wedged Robolectric's sqlite
    // path on Windows, and Robolectric's per-JVM sandbox state degrades across classes,
    // so a fork restarts often (chat-store loads wedged with forkEvery = 50).
    maxParallelForks = maxForks
    forkEvery = classesPerFork
    systemProperty("kotlinx.coroutines.stacktrace.recovery", "false")
}

// Version policy (see CONTRIBUTING.md): Semantic Versioning 2.0.0 for the
// user-visible versionName, and a separate monotonic integer versionCode derived
// from the git commit count.
//
// `baseVersionName` is the next planned or released MAJOR.MINOR.PATCH; stable
// releases tag the SemVer string itself (`X.Y.Z`, no v prefix). After a stable
// release, bump it to the next planned version in the first commit on `main`
// (never downwards) so following nightlies order above the release by SemVer as
// well as by versionCode.
//
// `baseVersionCode` is the stable release's Android versionCode and MUST equal the
// git commit count of the release commit (`git rev-list --count HEAD`); the Release
// workflow verifies that before building, and F-Droid metadata repeats the same
// number so its source build is deterministic without git history.
//
// Nightly pre-releases pass `-PnightlyBuild=<commit count>` (SemVer suffix) and
// `-PversionCodeOverride=<commit count>` (the current HEAD's commit count), so a
// nightly's versionName and versionCode are both keyed to the commit count: later
// commits are strictly newer, and the next stable release is strictly newer than
// every nightly before it. Never rewrite `main` history after publishing: the
// commit count is the shared monotonic sequence.
val baseVersionName = "0.0.2"
val baseVersionCode = 1
require(
    Regex("""^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$""").matches(baseVersionName)
) {
    "baseVersionName must be MAJOR.MINOR.PATCH SemVer (no leading zeros), got \"$baseVersionName\""
}
require(baseVersionCode in 1..2_100_000_000) {
    "baseVersionCode must be an integer in 1..2100000000, got $baseVersionCode"
}

fun positiveIntProperty(name: String): Int? =
    providers.gradleProperty(name).orNull?.let { raw ->
        require(raw.isNotEmpty() && raw.all(Char::isDigit)) {
            "$name must be a positive integer, got \"$raw\""
        }
        val parsed = raw.toIntOrNull()
        require(parsed != null && parsed in 1..2_100_000_000 && raw == parsed.toString()) {
            "$name must be an integer in 1..2100000000 without leading zeros, got \"$raw\""
        }
        parsed
    }

val nightlyBuild = positiveIntProperty("nightlyBuild")
val versionCodeOverride = positiveIntProperty("versionCodeOverride")
require(nightlyBuild == null || versionCodeOverride != null) {
    "Nightly builds must pass -PversionCodeOverride=<commit count>"
}
require(versionCodeOverride == null || nightlyBuild != null) {
    "-PversionCodeOverride is only meaningful for a nightly build (-PnightlyBuild=<commit count>)"
}
require(nightlyBuild == null || nightlyBuild == versionCodeOverride) {
    "Nightly builds must pass the same commit count to -PnightlyBuild and -PversionCodeOverride"
}
val resolvedVersionCode = versionCodeOverride ?: baseVersionCode
val resolvedVersionName =
    if (nightlyBuild != null) "$baseVersionName-nightly.$nightlyBuild" else baseVersionName

// VisualReviewGate reads the variable at runtime, where Gradle cannot see it: track it
// as a task input or the capture tasks stay UP-TO-DATE across a gate change.
val visualReviewEnv: Provider<String> = providers.environmentVariable("VISUAL_REVIEW").orElse("")

// The Room Gradle plugin wires this too, but its AGP-9 integration does not
// always fire; pass it directly so schema export can never silently stop.
room3 {
    schemaDirectory("$projectDir/schemas")
}

android {
    namespace = "app.frank"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.frank"
        minSdk = 29
        targetSdk = 37
        // See the version policy above: stable tags must match `MAJOR.MINOR.PATCH`
        // and `baseVersionCode` must equal the release commit's commit count.
        // Obtainium and F-Droid only accept updates with a higher versionCode.
        versionCode = resolvedVersionCode
        versionName = resolvedVersionName

        ndk {
            // Deliberately 64-bit only: the stores filter incompatible devices, and no
            // 32-bit support path is maintained for the bundled SQLite JNI. A
            // sideloaded APK on a 32-bit-only device fails at first DB open by design.
            abiFilters.addAll(listOf("arm64-v8a", "x86_64"))
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    androidResources {
        // Per-app language support: AGP generates the LocaleConfig (wired into the
        // merged manifest at build time) from the res/values-* folders plus the
        // default locale declared in res/resources.properties — no manual
        // locale_config.xml. localeFilters keeps library locales out of the APK and
        // the generated config: only en/ru are actually translated.
        generateLocaleConfig = true
        localeFilters.addAll(listOf("en", "ru"))
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/INDEX.LIST"
            excludes += "/META-INF/DEPENDENCIES"
            // jtokkit ships all four BPE tables (6.8 MB raw). The app counts with
            // `cl100k_base` and `o200k_base` only — `TokenCounter.selectEncoding` is the
            // single place that picks a table — so the two legacy tables are dead
            // weight: dropping them takes ~720 KB off the APK. o200k stays: counting
            // o200k-era models with cl100k over-counts Russian text by ~60 % and would
            // cut history in a `ru` chat. Nothing may ask for a filtered table:
            // JtokkitPackagingGuardTest fails the build if a source starts to.
            excludes += "com/knuddels/jtokkit/p50k_base.tiktoken"
            excludes += "com/knuddels/jtokkit/r50k_base.tiktoken"
            // kotlinx-coroutines ships its debug-probe agent for JVM debugging;
            // nothing loads it on Android.
            excludes += "DebugProbesKt.bin"
            // GraalVM/native-image metadata of the JVM libraries (Ktor et al.);
            // this app is not built as a native image.
            excludes += "META-INF/native-image/**"
            // Every androidx AAR ships the same Apache-2.0 text, the two protobuf AARs
            // the same BSD-3-Clause text a dozen times over. Only that androidx tree is
            // filtered: a dependency's own notice outside it keeps shipping, so the
            // pattern cannot silently drop a new licence. One copy of each text lives
            // in assets/licenses/. (Root META-INF/LICENSE*.txt files never reach the
            // APK at all: AGP's default packaging rules exclude them.)
            excludes += "META-INF/androidx/**/LICENSE.txt"
        }
    }

    signingConfigs {
        if (System.getenv("RELEASE_STORE_FILE") != null) {
            create("release") {
                storeFile = file(System.getenv("RELEASE_STORE_FILE"))
                storePassword = System.getenv("RELEASE_STORE_PASSWORD") ?: ""
                keyAlias = System.getenv("RELEASE_KEY_ALIAS") ?: ""
                keyPassword = System.getenv("RELEASE_KEY_PASSWORD") ?: ""
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            isShrinkResources = false
        }

        release {
            isMinifyEnabled = true
            isShrinkResources = true
            // Stay unsigned when no release keystore is configured — never silently
            // fall back to the shared, publicly-known debug key. CI's assembleRelease
            // gates R8 on the unsigned artifact; distribution requires real signing.
            signingConfig = signingConfigs.findByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }

        // Installable release-identical build for Macrobenchmark runs
        // (:benchmark installs this; plain release may be unsigned in CI).
        create("benchmark") {
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            matchingFallbacks.addAll(listOf("release"))
            signingConfig = signingConfigs.findByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { it.applySuiteJvmTuning() }
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = true
        warningsAsErrors = false
        disable += "AndroidGradlePluginVersion"
    }
    compileSdkMinor = 2
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    bundle {
        language {
            enableSplit = false
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        freeCompilerArgs.add("-opt-in=androidx.compose.foundation.style.ExperimentalFoundationStyleApi")
    }
}

composeCompiler {
    reportsDestination = layout.buildDirectory.dir("compose_compiler")
    metricsDestination = layout.buildDirectory.dir("compose_compiler")
}

// The real-activity screen tests (createAndroidComposeRule<MainActivity>) run in their
// own serial task with a fresh JVM per class. They are the only tests that wait on the
// whole app-startup chain, which makes them the ones a parallel fork's
// nativeruntime/sqlite init race (robolectric#10116 family) can wedge — across
// full-suite runs the failing victim rotated among exactly these classes while
// everything else stayed green. Serial + forkEvery=1 removes both the parallel init
// race and cross-class fork pollution; testDebugUnitTest stays the single entry point.
// The authoritative list is app/serial-activity-tests.txt: the same file feeds the
// task below AND SerialActivityListGuardTest, so a new real-activity test without a
// pattern fails the build instead of wedging the parallel suite.
val activityTestClassPatterns: Array<String> = rootProject.file("app/serial-activity-tests.txt")
    .readLines()
    .map { it.trim() }
    .filter { it.isNotEmpty() && !it.startsWith("#") }
    .toTypedArray()
val serialActivityTest = tasks.register<Test>("serialActivityTest") {
    include(*activityTestClassPatterns)
    // One fork, a fresh JVM per class: these classes never share nativeruntime state.
    applySuiteJvmTuning(maxForks = 1, classesPerFork = 1)
    inputs.property("visualReview", visualReviewEnv)
}
// AGP creates testDebugUnitTest lazily during variant finalization, so all cross-task
// wiring happens in afterEvaluate, where the task exists; earlier attempts (eager
// name lookup, cross-configuring from the unit-test task's own action) are either
// too early or illegal container mutation.
afterEvaluate {
    tasks.named("testDebugUnitTest", Test::class.java) {
        exclude(*activityTestClassPatterns)
        inputs.property("visualReview", visualReviewEnv)
        finalizedBy(serialActivityTest)
    }
    tasks.named("serialActivityTest", Test::class.java) {
        val unitTest = tasks.named("testDebugUnitTest", Test::class.java).get()
        classpath = unitTest.classpath
        testClassesDirs = unitTest.testClassesDirs
    }
}

dependencies {
    lintChecks(libs.compose.lint.checks)
    implementation(platform(libs.compose.bom))
    implementation(libs.kotlinx.collections.immutable)
    baselineProfile(project(":benchmark"))
    implementation(libs.profileinstaller)
    implementation(libs.material3)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui)
    debugImplementation(libs.compose.ui.tooling.preview)
    implementation(libs.activity.compose)
    implementation(libs.core.ktx)
    implementation(libs.core.splashscreen)
    implementation(libs.appcompat)
    implementation(libs.bundles.lifecycle)
    implementation(libs.bundles.navigation3)
    implementation(libs.material3.adaptive.navigation.suite)
    implementation(libs.adaptive.navigation3)

    implementation(libs.zxing.core)

    implementation(libs.bundles.ktor.client)

    implementation(libs.kotlinx.serialization.json)
    implementation(libs.jtokkit)
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.datastore.preferences)
    implementation(libs.work.runtime.ktx)
    implementation(libs.documentfile)

    implementation(libs.exifinterface)

    implementation(libs.timber)

    implementation(libs.metrox.android)

    implementation(libs.room.runtime)
    ksp(libs.room.compiler)
    implementation(libs.sqlite.bundled)

    implementation(libs.health.connect.client)

    implementation(libs.markdown.renderer.m3)

    implementation(libs.vico.compose.m3)

    testImplementation(libs.junit4)
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.junit)
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.leakcanary)
    debugImplementation(libs.compose.ui.test.manifest)
}
