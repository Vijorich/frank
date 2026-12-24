package app.frank.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.Window
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.core.view.WindowCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.frank.chat.ImageLightbox
import app.frank.nutrition.BarcodeLookup
import app.frank.nutritionui.FoodSearchScreen
import app.frank.settings.ThemeMode
import app.frank.settings.ThemePalette
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** The system-bar icon appearance is per window. A Dialog draws its own window
 *  over the bars, so the activity-window tint does not reach it; while it is open
 *  the theme must tint both the dialog window and the activity window (platform
 *  versions differ on which one owns the status icons), then restore the activity
 *  to the window's previous owner (the theme, or a host still underneath) when the
 *  dialog closes. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ThemeSystemBarIconsTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `a full-screen dialog follows the app theme on both windows`() {
        var mode by mutableStateOf(ThemeMode.LIGHT)
        var activityWindow: Window? = null

        rule.setContent {
            FrankTheme(mode = mode, useDynamicColor = false) {
                val view = LocalView.current
                SideEffect { activityWindow = view.context.findActivity()?.window }
                AppFullscreenDialog(onDismissRequest = {}, title = "Title") {
                    Text("dialog")
                }
            }
        }
        rule.waitForIdle()

        val dialogWindow = requireNotNull(requireNotNull(ShadowDialog.getLatestDialog()).window)
        val dialog = WindowCompat.getInsetsController(dialogWindow, dialogWindow.decorView)
        val activity = WindowCompat.getInsetsController(
            requireNotNull(activityWindow),
            requireNotNull(activityWindow).decorView,
        )
        assertTrue(dialog.isAppearanceLightStatusBars)
        assertTrue(activity.isAppearanceLightStatusBars)

        rule.runOnIdle { mode = ThemeMode.DARK }
        rule.waitForIdle()

        assertFalse(dialog.isAppearanceLightStatusBars)
        assertFalse(activity.isAppearanceLightStatusBars)
    }

    @Test
    fun `the photo lightbox forces light icons and restores the activity window`() {
        var show by mutableStateOf(true)
        var activityWindow: Window? = null

        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                val view = LocalView.current
                SideEffect { activityWindow = view.context.findActivity()?.window }
                if (show) {
                    ImageLightbox(
                        bitmap = null,
                        contentDescription = "photo",
                        onDismiss = { show = false },
                    )
                }
            }
        }
        rule.waitForIdle()

        val dialogWindow = requireNotNull(requireNotNull(ShadowDialog.getLatestDialog()).window)
        val dialog = WindowCompat.getInsetsController(dialogWindow, dialogWindow.decorView)
        val activity = WindowCompat.getInsetsController(
            requireNotNull(activityWindow),
            requireNotNull(activityWindow).decorView,
        )
        // The scrim is dark in both themes, so the icons stay light on both windows.
        assertFalse(dialog.isAppearanceLightStatusBars)
        assertFalse(activity.isAppearanceLightStatusBars)

        rule.runOnIdle { show = false }
        rule.waitForIdle()

        // Closing the lightbox hands the activity window back to the app theme.
        assertTrue(activity.isAppearanceLightStatusBars)
    }

    @Test
    fun `closing a nested dark host hands the activity window back to the host underneath`() {
        var showInner by mutableStateOf(true)
        var activityWindow: Window? = null

        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false) {
                val view = LocalView.current
                SideEffect { activityWindow = view.context.findActivity()?.window }
                // The photo grid and its lightbox: two stacked dark-backdrop hosts
                // under a light theme. Closing the inner one must not restore the
                // light theme while the grid still paints the bars dark.
                ImageLightbox(bitmap = null, contentDescription = "grid", onDismiss = {})
                if (showInner) {
                    ImageLightbox(
                        bitmap = null,
                        contentDescription = "photo",
                        onDismiss = { showInner = false },
                    )
                }
            }
        }
        rule.waitForIdle()

        val activity = WindowCompat.getInsetsController(
            requireNotNull(activityWindow),
            requireNotNull(activityWindow).decorView,
        )
        assertFalse(activity.isAppearanceLightStatusBars)

        rule.runOnIdle { showInner = false }
        rule.waitForIdle()

        assertFalse(activity.isAppearanceLightStatusBars)
    }

    @Test
    fun `the activity window follows the app theme at the root`() {
        var mode by mutableStateOf(ThemeMode.LIGHT)
        var activityWindow: Window? = null

        rule.setContent {
            FrankTheme(mode = mode, useDynamicColor = false) {
                val view = LocalView.current
                SideEffect { activityWindow = view.context.findActivity()?.window }
                Text("root")
            }
        }
        rule.waitForIdle()

        val activity = WindowCompat.getInsetsController(
            requireNotNull(activityWindow),
            requireNotNull(activityWindow).decorView,
        )
        assertTrue(activity.isAppearanceLightStatusBars)
        assertTrue(activity.isAppearanceLightNavigationBars)

        rule.runOnIdle { mode = ThemeMode.DARK }
        rule.waitForIdle()

        assertFalse(activity.isAppearanceLightStatusBars)
        assertFalse(activity.isAppearanceLightNavigationBars)
    }

    @Test
    fun `palette previews do not mutate the window tint`() {
        var activityWindow: Window? = null

        rule.setContent {
            FrankTheme(mode = ThemeMode.LIGHT, useDynamicColor = false, palette = ThemePalette.OCEAN) {
                val view = LocalView.current
                SideEffect { activityWindow = view.context.findActivity()?.window }
                PaletteOptions(
                    selected = ThemePalette.OCEAN,
                    dark = true,
                    enabled = true,
                    onSelect = {},
                )
            }
        }
        rule.waitForIdle()

        val activity = WindowCompat.getInsetsController(
            requireNotNull(activityWindow),
            requireNotNull(activityWindow).decorView,
        )
        assertTrue(activity.isAppearanceLightStatusBars)
        assertTrue(activity.isAppearanceLightNavigationBars)
    }

    @Test
    fun `the product search surface follows the app theme on both windows`() {
        var mode by mutableStateOf(ThemeMode.LIGHT)
        var activityWindow: Window? = null

        rule.setContent {
            FrankTheme(mode = mode, useDynamicColor = false) {
                val view = LocalView.current
                SideEffect { activityWindow = view.context.findActivity()?.window }
                FoodSearchScreen(
                    onDismiss = {},
                    onPick = { _, _, _ -> },
                    lookup = BarcodeLookup(
                        client = HttpClient(MockEngine { respond("""{"hits":[]}""") }),
                        searchLangs = { "en" },
                    ),
                )
            }
        }
        rule.waitForIdle()

        val sheetWindow = requireNotNull(
            requireNotNull(ShadowDialog.getLatestDialog()).window,
        )
        val sheet = WindowCompat.getInsetsController(sheetWindow, sheetWindow.decorView)
        val activity = WindowCompat.getInsetsController(
            requireNotNull(activityWindow),
            requireNotNull(activityWindow).decorView,
        )
        assertTrue(sheet.isAppearanceLightStatusBars)
        assertTrue(sheet.isAppearanceLightNavigationBars)
        assertTrue(activity.isAppearanceLightStatusBars)

        // The M3 SearchBar dialog re-asserts its window from LocalContentColor on this
        // recomposition; a pinned dark theme must reach both windows (and the content's
        // SystemBarIconAppearance keeps them in sync).
        rule.runOnIdle { mode = ThemeMode.DARK }
        rule.waitForIdle()

        assertFalse(sheet.isAppearanceLightStatusBars)
        assertFalse(sheet.isAppearanceLightNavigationBars)
        assertFalse(activity.isAppearanceLightStatusBars)
    }

    private tailrec fun Context.findActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
}
