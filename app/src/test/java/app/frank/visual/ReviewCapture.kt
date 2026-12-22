package app.frank.visual

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import app.frank.ui.FrankTheme
import app.frank.ui.LocalWidthClass
import app.frank.settings.ThemeMode
import app.frank.settings.ThemePalette
import app.frank.ui.currentWidthClass
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

// Shared plumbing for the review captures: the [snap] capture, the hardened
// [writePng] beneath it and the [ReviewChrome] theme wrapper every review
// composition renders through.
//
// The pack is evidence for a human pass, not a pixel-diff gate. Deterministic
// layout regressions are caught by the always-on geometry tests
// (HealthHubSizesTest, AdaptiveContentCapTest, LiveResizeTest); the PNGs let a
// person eyeball what the numbers cannot say.

/**
 * Renders review content the way production renders a screen: inside
 * [FrankTheme] with the brand palette (dynamic color off, Robolectric has no
 * wallpaper to sample) and with [app.frank.ui.LocalWidthClass] provided from
 * the window, which only [app.frank.MainActivity] does in production. Skipping
 * the local would silently render every wide qualifier with the compact layout.
 */
@Composable
fun ReviewChrome(
    mode: ThemeMode = ThemeMode.LIGHT,
    palette: ThemePalette = ThemePalette.FOREST,
    amoledDark: Boolean = false,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalWidthClass provides currentWidthClass()) {
        FrankTheme(
            mode = mode,
            useDynamicColor = false,
            palette = palette,
            amoledDark = amoledDark,
        ) { content() }
    }
}

/**
 * Settles the composition, rasterizes the root and writes one PNG per label to
 * `app/build/visual-review/`. Vico charts animate their model in after the
 * first composition, so the clock is advanced past that animation before the
 * shot; a capture taken at quiescence can still precede the first painted frame
 * when this host is the JVM's first.
 */
fun ComposeContentTestRule.snap(name: String) {
    waitForIdle()
    mainClock.advanceTimeBy(1_500)
    waitForIdle()
    val shot = onRoot().captureToImage().asAndroidBitmap()

    val target = writePng(Paths.get("build", "visual-review"), name, shot)
    // A blank/black capture compresses to a few KB; any real UI is far bigger.
    val size = Files.size(target)
    check(size > 4_000) { "screenshot $name looks blank ($size bytes)" }
    println("VISUAL_REVIEW: $name $size bytes")
}

/**
 * Writes [bitmap] as `name.png` under [dir] and returns the written path. The
 * guard keeps the file inside [dir] even if a label ever turns dynamic:
 * separators and ".." are rejected up front, then the path is normalized and
 * checked to stay under the literal root.
 */
fun writePng(dir: Path, name: String, bitmap: Bitmap): Path {
    require(!name.contains("..") && name.none { it == '/' || it == '\\' }) {
        "unsafe capture label: $name"
    }
    Files.createDirectories(dir)
    val target = dir.resolve("$name.png").normalize()
    check(target.startsWith(dir)) { "capture escapes $dir: $name" }
    Files.newOutputStream(target).use { out ->
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
    }
    return target
}

/** The Robolectric application context, the same way every screen test gets it. */
fun reviewContext(): Context = ApplicationProvider.getApplicationContext()

/**
 * Guards the copy-paste hazard of the matrix: `@Config` qualifier strings are
 * annotation constants and cannot come from [ReviewDevice], so every capture
 * method passes the profile back in and this check fails when the annotation
 * and the profile disagree.
 */
fun ComposeContentTestRule.assertMatchesConfiguration(device: ReviewDevice) {
    val config = reviewContext().resources.configuration
    check(config.screenWidthDp == device.widthDp && config.screenHeightDp == device.heightDp) {
        "@Config qualifiers (${config.screenWidthDp}x${config.screenHeightDp}) do not match " +
            "ReviewDevice.${device.name} (${device.widthDp}x${device.heightDp})"
    }
}
