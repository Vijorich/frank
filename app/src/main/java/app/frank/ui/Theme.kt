package app.frank.ui

import android.app.Activity
import android.content.ContentResolver
import android.content.Context
import android.content.ContextWrapper
import android.database.ContentObserver
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.provider.Settings
import android.view.View
import android.view.Window
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalRippleThemeConfiguration
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RippleDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.expressiveLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import app.frank.settings.ThemeMode
import app.frank.settings.ThemePalette
import java.util.WeakHashMap

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** The window that draws [this] view: the hosting Dialog's window when the view
 *  lives inside a dialog (its context still unwraps to the activity, and the
 *  activity window must not be retinted for a dialog's surface), otherwise the
 *  activity's window. */
private fun View.hostingWindow(): Window? =
    (parent as? DialogWindowProvider)?.window ?: context.findActivity()?.window

private fun Window.applySystemBarIconAppearance(lightIcons: Boolean) {
    // The app paints every bar area itself (the activity's overlay nav suite and the
    // full-screen dialog surfaces); three-button navigation must not add a scrim.
    isNavigationBarContrastEnforced = false
    val controller = WindowCompat.getInsetsController(this, decorView)
    controller.isAppearanceLightStatusBars = !lightIcons
    controller.isAppearanceLightNavigationBars = !lightIcons
}

/** Open host overrides per window, innermost last. The activity window is shared by
 *  the theme root and every open dialog, so it needs a stack rather than a single
 *  value: closing a nested dark-backdrop host (the lightbox over the photo grid)
 *  hands the window back to the host still underneath, not to the theme. Entries
 *  carry the host's token, so a re-run removes its own entry even if the theme
 *  changed its value meanwhile. Weak keys: a dialog window is collected with its
 *  dialog. */
private val systemBarOverrides = WeakHashMap<Window, MutableList<SystemBarOverride>>()

private data class SystemBarOverride(val owner: Any, val lightIcons: Boolean)

/** Mutable scratch cell for the host's last stack position; never read during
 *  composition, so it needs no snapshot state. */
private class OverrideIndex(var value: Int = -1)

/** Applies [lightIcons] and records it as this host's override on the window.
 *  [index] is the position the host held before a re-run, so a theme flip keeps it
 *  below the hosts nested inside it instead of moving it to the top. */
private fun Window.pushSystemBarIconAppearance(owner: Any, lightIcons: Boolean, index: Int) {
    val overrides = systemBarOverrides.getOrPut(this) { mutableListOf() }
    val entry = SystemBarOverride(owner, lightIcons)
    if (index in 0..overrides.size) overrides.add(index, entry) else overrides.add(entry)
    applySystemBarIconAppearance(lightIcons)
}

/** Drops this host's override and re-applies the innermost one left, or the theme
 *  ([fallbackLightIcons]) when none is left. Returns the removed position so a
 *  re-run can re-insert the host where it was. */
private fun Window.popSystemBarIconAppearance(owner: Any, fallbackLightIcons: Boolean): Int {
    val overrides = systemBarOverrides[this] ?: return -1
    val index = overrides.indexOfFirst { it.owner === owner }
    if (index >= 0) overrides.removeAt(index)
    val innermost = overrides.lastOrNull()?.lightIcons
    if (overrides.isEmpty()) systemBarOverrides.remove(this)
    applySystemBarIconAppearance(innermost ?: fallbackLightIcons)
    return index
}

/** Re-applies the window's current owner: an open dialog's override if one exists,
 *  otherwise the theme. Read, not push: the root must never outrank a dialog. */
private fun Window.applyThemeSystemBarAppearance(themeLightIcons: Boolean) {
    applySystemBarIconAppearance(
        systemBarOverrides[this]?.lastOrNull()?.lightIcons ?: themeLightIcons,
    )
}

/** Retints the system-bar icons for the current composition. The theme root only
 *  reaches the activity window; a Dialog is a separate window, so every
 *  `decorFitsSystemWindows = false` host calls this inside its dialog content.
 *  [lightIcons] defaults to the app theme (light icons on a dark surface); a host
 *  with a fixed dark backdrop (the photo lightbox's scrim) passes true.
 *
 *  Both windows are tinted while a dialog is open: some platform versions keep
 *  using the activity window's appearance while the dialog draws over it, others
 *  the dialog's own, so tinting only one leaves the icons on the wrong colour on
 *  the other. Each host pushes and pops its tint, so nested hosts restore the one
 *  underneath and the outermost close restores the theme. */
@Composable
fun SystemBarIconAppearance(lightIcons: Boolean = LocalDarkTheme.current) {
    val view = LocalView.current
    // The theme is a fallback, not a key: a theme flip must not dispose and re-push
    // an explicit host's override, which would move it above a nested host in the
    // stack. Theme-following hosts re-run through [lightIcons] instead.
    val themeLightIcons by rememberUpdatedState(LocalDarkTheme.current)
    val owner = remember { Any() }
    // The position this host held on the activity window, replayed on a re-run
    // (see pushSystemBarIconAppearance). Written only inside the effect.
    val lastActivityIndex = remember { OverrideIndex() }
    DisposableEffect(lightIcons, view) {
        val dialogWindow = view.hostingWindow()
        val activityWindow = view.context.findActivity()?.window
        val index = lastActivityIndex.value
        dialogWindow?.pushSystemBarIconAppearance(owner, lightIcons, index)
        if (activityWindow != null && activityWindow !== dialogWindow) {
            activityWindow.pushSystemBarIconAppearance(owner, lightIcons, index)
        }
        onDispose {
            if (activityWindow != null && activityWindow !== dialogWindow) {
                lastActivityIndex.value =
                    activityWindow.popSystemBarIconAppearance(owner, themeLightIcons)
            }
            dialogWindow?.popSystemBarIconAppearance(owner, themeLightIcons)
        }
    }
}

fun resolveTheme(mode: ThemeMode, systemDark: Boolean): Boolean = when (mode) {
    ThemeMode.SYSTEM -> systemDark
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

@ChecksSdkIntAtLeast(parameter = 0, api = Build.VERSION_CODES.S)
fun shouldUseDynamicColor(sdkInt: Int, useDynamicColor: Boolean): Boolean =
    sdkInt >= Build.VERSION_CODES.S && useDynamicColor

/** Brand tokens for the cold-start splash ("Forest unfurl"): the v6 leaf mark
 *  on the deep-forest field from the launcher icon, intentionally fixed across
 *  app themes (and matched by `windowSplashScreenBackground`). Not semantic
 *  roles: only [FrankSplash] draws them. */
internal object SplashPalette {
    val groundCenter = Color(0xFF1E4312)
    val ground = Color(0xFF17330C)
    val groundEdge = Color(0xFF0F2308)
    val leafGreen = Color(0xFF7DB845)
    val leafLime = Color(0xFFB1D74F)
    val leafCream = Color(0xFFF8EFDD)
}

// Forest (default): lime-leaning brand palette. HCT seed hue 124, TonalSpot-style
// chromas (primary 56, secondary 16, tertiary 28 at hue 80), neutral 6, neutral
// variant 8. Hand-checked into the role tables below; contrast is pinned by
// PaletteSchemeTest and BrandSchemeTest.
private val ForestPalette = PaletteRoles(
    primaryFixed = Color(0xFFCEF06D),
    primaryFixedDim = Color(0xFFB3D355),
    onPrimaryFixed = Color(0xFF161F00),
    onPrimaryFixedVariant = Color(0xFF3C4D00),
    secondaryFixed = Color(0xFFDFE6C4),
    secondaryFixedDim = Color(0xFFC3CAA9),
    onSecondaryFixed = Color(0xFF181E09),
    onSecondaryFixedVariant = Color(0xFF434930),
    tertiaryFixed = Color(0xFFFFDEAB),
    tertiaryFixedDim = Color(0xFFE7C182),
    onTertiaryFixed = Color(0xFF271900),
    onTertiaryFixedVariant = Color(0xFF5C420F),
    light = PaletteModeRoles(
        primary = Color(0xFF506600),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFCEF06D),
        onPrimaryContainer = Color(0xFF161F00),
        inversePrimary = Color(0xFFB3D355),
        secondary = Color(0xFF5B6147),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFDFE6C4),
        onSecondaryContainer = Color(0xFF181E09),
        tertiary = Color(0xFF775A25),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFFFDEAB),
        onTertiaryContainer = Color(0xFF271900),
        surface = Color(0xFFFBFAEE),
        onSurface = Color(0xFF1B1C15),
        surfaceVariant = Color(0xFFE3E4D3),
        onSurfaceVariant = Color(0xFF46483C),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFF5F4E8),
        surfaceContainer = Color(0xFFEFEEE2),
        surfaceContainerHigh = Color(0xFFE9E9DD),
        surfaceContainerHighest = Color(0xFFE3E3D7),
        surfaceBright = Color(0xFFFBFAEE),
        surfaceDim = Color(0xFFDBDBCF),
        surfaceTint = Color(0xFF506600),
        inverseSurface = Color(0xFF303129),
        inverseOnSurface = Color(0xFFF2F1E5),
        background = Color(0xFFFBFAEE),
        onBackground = Color(0xFF1B1C15),
        outline = Color(0xFF76786B),
        outlineVariant = Color(0xFFC6C8B8),
        scrim = Color(0xFF000000),
    ),
    dark = PaletteModeRoles(
        primary = Color(0xFFB3D355),
        onPrimary = Color(0xFF283500),
        primaryContainer = Color(0xFF3C4D00),
        onPrimaryContainer = Color(0xFFCEF06D),
        inversePrimary = Color(0xFF506600),
        secondary = Color(0xFFC3CAA9),
        onSecondary = Color(0xFF2D331C),
        secondaryContainer = Color(0xFF434930),
        onSecondaryContainer = Color(0xFFDFE6C4),
        tertiary = Color(0xFFE7C182),
        onTertiary = Color(0xFF422C00),
        tertiaryContainer = Color(0xFF5C420F),
        onTertiaryContainer = Color(0xFFFFDEAB),
        surface = Color(0xFF12140D),
        onSurface = Color(0xFFE3E3D7),
        surfaceVariant = Color(0xFF46483C),
        onSurfaceVariant = Color(0xFFC6C8B8),
        surfaceContainerLowest = Color(0xFF0D0F08),
        surfaceContainerLow = Color(0xFF1B1C15),
        surfaceContainer = Color(0xFF1F2019),
        surfaceContainerHigh = Color(0xFF292B23),
        surfaceContainerHighest = Color(0xFF34352D),
        surfaceBright = Color(0xFF393A32),
        surfaceDim = Color(0xFF12140D),
        surfaceTint = Color(0xFFB3D355),
        inverseSurface = Color(0xFFE3E3D7),
        inverseOnSurface = Color(0xFF303129),
        background = Color(0xFF12140D),
        onBackground = Color(0xFFE3E3D7),
        outline = Color(0xFF909284),
        outlineVariant = Color(0xFF46483C),
        scrim = Color(0xFF000000),
    ),
)

/**
 * One palette's fully precomputed role values for a single light/dark mode. Every
 * surface, container, outline, inverse and accent role is supplied by the palette;
 * no role falls back to the baseline violet scheme or to another palette's ramp.
 */
private data class PaletteModeRoles(
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val inversePrimary: Color,
    val secondary: Color,
    val onSecondary: Color,
    val secondaryContainer: Color,
    val onSecondaryContainer: Color,
    val tertiary: Color,
    val onTertiary: Color,
    val tertiaryContainer: Color,
    val onTertiaryContainer: Color,
    val surface: Color,
    val onSurface: Color,
    val surfaceVariant: Color,
    val onSurfaceVariant: Color,
    val surfaceContainerLowest: Color,
    val surfaceContainerLow: Color,
    val surfaceContainer: Color,
    val surfaceContainerHigh: Color,
    val surfaceContainerHighest: Color,
    val surfaceBright: Color,
    val surfaceDim: Color,
    val surfaceTint: Color,
    val inverseSurface: Color,
    val inverseOnSurface: Color,
    val background: Color,
    val onBackground: Color,
    val outline: Color,
    val outlineVariant: Color,
    val scrim: Color,
)

/** Light and dark mode roles plus the fixed roles that stay lightness-locked in both. */
private data class PaletteRoles(
    val primaryFixed: Color,
    val primaryFixedDim: Color,
    val onPrimaryFixed: Color,
    val onPrimaryFixedVariant: Color,
    val secondaryFixed: Color,
    val secondaryFixedDim: Color,
    val onSecondaryFixed: Color,
    val onSecondaryFixedVariant: Color,
    val tertiaryFixed: Color,
    val tertiaryFixedDim: Color,
    val onTertiaryFixed: Color,
    val onTertiaryFixedVariant: Color,
    val light: PaletteModeRoles,
    val dark: PaletteModeRoles,
)

// M3 error roles are hue-fixed across palettes; all four palettes pin the standard
// contrast-safe error set rather than inheriting anything from the base scheme.
private val ErrorLight = Color(0xFFB3261E)
private val OnErrorLight = Color(0xFFFFFFFF)
private val ErrorContainerLight = Color(0xFFF9DEDC)
private val OnErrorContainerLight = Color(0xFF410E0B)
private val ErrorDark = Color(0xFFF2B8B5)
private val OnErrorDark = Color(0xFF601410)
private val ErrorContainerDark = Color(0xFF8C1D18)
private val OnErrorContainerDark = Color(0xFFF9DEDC)

private fun PaletteRoles.lightScheme(): ColorScheme = expressiveLightColorScheme().copy(
    primary = light.primary,
    onPrimary = light.onPrimary,
    primaryContainer = light.primaryContainer,
    onPrimaryContainer = light.onPrimaryContainer,
    inversePrimary = light.inversePrimary,
    secondary = light.secondary,
    onSecondary = light.onSecondary,
    secondaryContainer = light.secondaryContainer,
    onSecondaryContainer = light.onSecondaryContainer,
    tertiary = light.tertiary,
    onTertiary = light.onTertiary,
    tertiaryContainer = light.tertiaryContainer,
    onTertiaryContainer = light.onTertiaryContainer,
    background = light.background,
    onBackground = light.onBackground,
    surface = light.surface,
    onSurface = light.onSurface,
    surfaceVariant = light.surfaceVariant,
    onSurfaceVariant = light.onSurfaceVariant,
    surfaceTint = light.surfaceTint,
    inverseSurface = light.inverseSurface,
    inverseOnSurface = light.inverseOnSurface,
    error = ErrorLight,
    onError = OnErrorLight,
    errorContainer = ErrorContainerLight,
    onErrorContainer = OnErrorContainerLight,
    outline = light.outline,
    outlineVariant = light.outlineVariant,
    scrim = light.scrim,
    surfaceBright = light.surfaceBright,
    surfaceContainer = light.surfaceContainer,
    surfaceContainerHigh = light.surfaceContainerHigh,
    surfaceContainerHighest = light.surfaceContainerHighest,
    surfaceContainerLow = light.surfaceContainerLow,
    surfaceContainerLowest = light.surfaceContainerLowest,
    surfaceDim = light.surfaceDim,
    primaryFixed = primaryFixed,
    primaryFixedDim = primaryFixedDim,
    onPrimaryFixed = onPrimaryFixed,
    onPrimaryFixedVariant = onPrimaryFixedVariant,
    secondaryFixed = secondaryFixed,
    secondaryFixedDim = secondaryFixedDim,
    onSecondaryFixed = onSecondaryFixed,
    onSecondaryFixedVariant = onSecondaryFixedVariant,
    tertiaryFixed = tertiaryFixed,
    tertiaryFixedDim = tertiaryFixedDim,
    onTertiaryFixed = onTertiaryFixed,
    onTertiaryFixedVariant = onTertiaryFixedVariant,
)

// Note: light uses the expressive base scheme, but this material3 version does not
// ship expressiveDarkColorScheme() yet — switch when it appears.
private fun PaletteRoles.darkScheme(): ColorScheme = darkColorScheme(
    primary = dark.primary,
    onPrimary = dark.onPrimary,
    primaryContainer = dark.primaryContainer,
    onPrimaryContainer = dark.onPrimaryContainer,
    inversePrimary = dark.inversePrimary,
    secondary = dark.secondary,
    onSecondary = dark.onSecondary,
    secondaryContainer = dark.secondaryContainer,
    onSecondaryContainer = dark.onSecondaryContainer,
    tertiary = dark.tertiary,
    onTertiary = dark.onTertiary,
    tertiaryContainer = dark.tertiaryContainer,
    onTertiaryContainer = dark.onTertiaryContainer,
    background = dark.background,
    onBackground = dark.onBackground,
    surface = dark.surface,
    onSurface = dark.onSurface,
    surfaceVariant = dark.surfaceVariant,
    onSurfaceVariant = dark.onSurfaceVariant,
    surfaceTint = dark.surfaceTint,
    inverseSurface = dark.inverseSurface,
    inverseOnSurface = dark.inverseOnSurface,
    error = ErrorDark,
    onError = OnErrorDark,
    errorContainer = ErrorContainerDark,
    onErrorContainer = OnErrorContainerDark,
    outline = dark.outline,
    outlineVariant = dark.outlineVariant,
    scrim = dark.scrim,
    surfaceBright = dark.surfaceBright,
    surfaceContainer = dark.surfaceContainer,
    surfaceContainerHigh = dark.surfaceContainerHigh,
    surfaceContainerHighest = dark.surfaceContainerHighest,
    surfaceContainerLow = dark.surfaceContainerLow,
    surfaceContainerLowest = dark.surfaceContainerLowest,
    surfaceDim = dark.surfaceDim,
    primaryFixed = primaryFixed,
    primaryFixedDim = primaryFixedDim,
    onPrimaryFixed = onPrimaryFixed,
    onPrimaryFixedVariant = onPrimaryFixedVariant,
    secondaryFixed = secondaryFixed,
    secondaryFixedDim = secondaryFixedDim,
    onSecondaryFixed = onSecondaryFixed,
    onSecondaryFixedVariant = onSecondaryFixedVariant,
    tertiaryFixed = tertiaryFixed,
    tertiaryFixedDim = tertiaryFixedDim,
    onTertiaryFixed = onTertiaryFixed,
    onTertiaryFixedVariant = onTertiaryFixedVariant,
)

// Ocean: HCT seed hue 232, TonalSpot-style chromas (primary 44, secondary 16,
// tertiary 26 at hue 195, neutral 6, neutral variant 8). Hand-checked into the
// role tables below; contrast is pinned by PaletteSchemeTest.
private val OceanPalette = PaletteRoles(
    primaryFixed = Color(0xFFC1E8FF),
    primaryFixedDim = Color(0xFF77D1FE),
    onPrimaryFixed = Color(0xFF001E2B),
    onPrimaryFixedVariant = Color(0xFF004D67),
    secondaryFixed = Color(0xFFD1E6F3),
    secondaryFixedDim = Color(0xFFB5C9D7),
    onSecondaryFixed = Color(0xFF091E27),
    onSecondaryFixedVariant = Color(0xFF364954),
    tertiaryFixed = Color(0xFFB7EDEA),
    tertiaryFixedDim = Color(0xFF9BD0CE),
    onTertiaryFixed = Color(0xFF00201F),
    onTertiaryFixedVariant = Color(0xFF174E4D),
    light = PaletteModeRoles(
        primary = Color(0xFF006687),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFC1E8FF),
        onPrimaryContainer = Color(0xFF001E2B),
        inversePrimary = Color(0xFF77D1FE),
        secondary = Color(0xFF4D616C),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFD1E6F3),
        onSecondaryContainer = Color(0xFF091E27),
        tertiary = Color(0xFF326765),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFB7EDEA),
        onTertiaryContainer = Color(0xFF00201F),
        surface = Color(0xFFF6FAFE),
        onSurface = Color(0xFF171C1F),
        surfaceVariant = Color(0xFFDCE3E9),
        onSurfaceVariant = Color(0xFF40484C),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFF0F4F8),
        surfaceContainer = Color(0xFFEAEEF2),
        surfaceContainerHigh = Color(0xFFE5E9ED),
        surfaceContainerHighest = Color(0xFFDFE3E7),
        surfaceBright = Color(0xFFF6FAFE),
        surfaceDim = Color(0xFFD6DADE),
        surfaceTint = Color(0xFF006687),
        inverseSurface = Color(0xFF2C3134),
        inverseOnSurface = Color(0xFFEDF1F5),
        background = Color(0xFFF6FAFE),
        onBackground = Color(0xFF171C1F),
        outline = Color(0xFF71787D),
        outlineVariant = Color(0xFFC0C7CD),
        scrim = Color(0xFF000000),
    ),
    dark = PaletteModeRoles(
        primary = Color(0xFF77D1FE),
        onPrimary = Color(0xFF003548),
        primaryContainer = Color(0xFF004D67),
        onPrimaryContainer = Color(0xFFC1E8FF),
        inversePrimary = Color(0xFF006687),
        secondary = Color(0xFFB5C9D7),
        onSecondary = Color(0xFF1F333D),
        secondaryContainer = Color(0xFF364954),
        onSecondaryContainer = Color(0xFFD1E6F3),
        tertiary = Color(0xFF9BD0CE),
        onTertiary = Color(0xFF003736),
        tertiaryContainer = Color(0xFF174E4D),
        onTertiaryContainer = Color(0xFFB7EDEA),
        surface = Color(0xFF0F1417),
        onSurface = Color(0xFFDFE3E7),
        surfaceVariant = Color(0xFF40484C),
        onSurfaceVariant = Color(0xFFC0C7CD),
        surfaceContainerLowest = Color(0xFF0A0F12),
        surfaceContainerLow = Color(0xFF171C1F),
        surfaceContainer = Color(0xFF1B2023),
        surfaceContainerHigh = Color(0xFF262B2E),
        surfaceContainerHighest = Color(0xFF313539),
        surfaceBright = Color(0xFF353A3D),
        surfaceDim = Color(0xFF0F1417),
        surfaceTint = Color(0xFF77D1FE),
        inverseSurface = Color(0xFFDFE3E7),
        inverseOnSurface = Color(0xFF2C3134),
        background = Color(0xFF0F1417),
        onBackground = Color(0xFFDFE3E7),
        outline = Color(0xFF8A9297),
        outlineVariant = Color(0xFF40484C),
        scrim = Color(0xFF000000),
    ),
)

// Amber: HCT seed hue 85, chromas primary 52, secondary 16, tertiary 30 at hue 35,
// neutral 6, neutral variant 8.
private val AmberPalette = PaletteRoles(
    primaryFixed = Color(0xFFFFDEA0),
    primaryFixedDim = Color(0xFFF6BE39),
    onPrimaryFixed = Color(0xFF261900),
    onPrimaryFixedVariant = Color(0xFF5C4300),
    secondaryFixed = Color(0xFFF5E0BB),
    secondaryFixedDim = Color(0xFFD8C4A0),
    onSecondaryFixed = Color(0xFF241A04),
    onSecondaryFixedVariant = Color(0xFF53452A),
    tertiaryFixed = Color(0xFFFFDBD1),
    tertiaryFixedDim = Color(0xFFFFB59F),
    onTertiaryFixed = Color(0xFF360F04),
    onTertiaryFixedVariant = Color(0xFF6C3829),
    light = PaletteModeRoles(
        primary = Color(0xFF795900),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFFFDEA0),
        onPrimaryContainer = Color(0xFF261900),
        inversePrimary = Color(0xFFF6BE39),
        secondary = Color(0xFF6C5C3F),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFF5E0BB),
        onSecondaryContainer = Color(0xFF241A04),
        tertiary = Color(0xFF894F3E),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFFFDBD1),
        onTertiaryContainer = Color(0xFF360F04),
        surface = Color(0xFFFFF8F2),
        onSurface = Color(0xFF1F1B13),
        surfaceVariant = Color(0xFFEDE1CF),
        onSurfaceVariant = Color(0xFF4D4639),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFFDF2E5),
        surfaceContainer = Color(0xFFF7ECDF),
        surfaceContainerHigh = Color(0xFFF1E7D9),
        surfaceContainerHighest = Color(0xFFEBE1D4),
        surfaceBright = Color(0xFFFFF8F2),
        surfaceDim = Color(0xFFE2D9CC),
        surfaceTint = Color(0xFF795900),
        inverseSurface = Color(0xFF353027),
        inverseOnSurface = Color(0xFFFAEFE2),
        background = Color(0xFFFFF8F2),
        onBackground = Color(0xFF1F1B13),
        outline = Color(0xFF7F7667),
        outlineVariant = Color(0xFFD0C5B4),
        scrim = Color(0xFF000000),
    ),
    dark = PaletteModeRoles(
        primary = Color(0xFFF6BE39),
        onPrimary = Color(0xFF402D00),
        primaryContainer = Color(0xFF5C4300),
        onPrimaryContainer = Color(0xFFFFDEA0),
        inversePrimary = Color(0xFF795900),
        secondary = Color(0xFFD8C4A0),
        onSecondary = Color(0xFF3B2F15),
        secondaryContainer = Color(0xFF53452A),
        onSecondaryContainer = Color(0xFFF5E0BB),
        tertiary = Color(0xFFFFB59F),
        onTertiary = Color(0xFF512314),
        tertiaryContainer = Color(0xFF6C3829),
        onTertiaryContainer = Color(0xFFFFDBD1),
        surface = Color(0xFF17130B),
        onSurface = Color(0xFFEBE1D4),
        surfaceVariant = Color(0xFF4D4639),
        onSurfaceVariant = Color(0xFFD0C5B4),
        surfaceContainerLowest = Color(0xFF110E07),
        surfaceContainerLow = Color(0xFF1F1B13),
        surfaceContainer = Color(0xFF241F17),
        surfaceContainerHigh = Color(0xFF2E2921),
        surfaceContainerHighest = Color(0xFF39342B),
        surfaceBright = Color(0xFF3E382F),
        surfaceDim = Color(0xFF17130B),
        surfaceTint = Color(0xFFF6BE39),
        inverseSurface = Color(0xFFEBE1D4),
        inverseOnSurface = Color(0xFF353027),
        background = Color(0xFF17130B),
        onBackground = Color(0xFFEBE1D4),
        outline = Color(0xFF998F80),
        outlineVariant = Color(0xFF4D4639),
        scrim = Color(0xFF000000),
    ),
)

// Berry: HCT seed hue 335, chromas primary 44, secondary 16, tertiary 28 at hue 15,
// neutral 6, neutral variant 8.
private val BerryPalette = PaletteRoles(
    primaryFixed = Color(0xFFFFD7F5),
    primaryFixedDim = Color(0xFFFBADEE),
    onPrimaryFixed = Color(0xFF380038),
    onPrimaryFixedVariant = Color(0xFF6C2F67),
    secondaryFixed = Color(0xFFF7DAEE),
    secondaryFixedDim = Color(0xFFDABFD2),
    onSecondaryFixed = Color(0xFF271624),
    onSecondaryFixedVariant = Color(0xFF554151),
    tertiaryFixed = Color(0xFFFFDADA),
    tertiaryFixedDim = Color(0xFFFBB4B7),
    onTertiaryFixed = Color(0xFF350E12),
    onTertiaryFixedVariant = Color(0xFF6A383B),
    light = PaletteModeRoles(
        primary = Color(0xFF874780),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFFFD7F5),
        onPrimaryContainer = Color(0xFF380038),
        inversePrimary = Color(0xFFFBADEE),
        secondary = Color(0xFF6E5869),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFF7DAEE),
        onSecondaryContainer = Color(0xFF271624),
        tertiary = Color(0xFF864F52),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFFFDADA),
        onTertiaryContainer = Color(0xFF350E12),
        surface = Color(0xFFFFF7F9),
        onSurface = Color(0xFF201A1E),
        surfaceVariant = Color(0xFFEEDEE7),
        onSurfaceVariant = Color(0xFF4E444B),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFFDF0F7),
        surfaceContainer = Color(0xFFF7EAF1),
        surfaceContainerHigh = Color(0xFFF1E5EB),
        surfaceContainerHighest = Color(0xFFECDFE5),
        surfaceBright = Color(0xFFFFF7F9),
        surfaceDim = Color(0xFFE3D7DD),
        surfaceTint = Color(0xFF874780),
        inverseSurface = Color(0xFF352E33),
        inverseOnSurface = Color(0xFFFAEDF4),
        background = Color(0xFFFFF7F9),
        onBackground = Color(0xFF201A1E),
        outline = Color(0xFF80747B),
        outlineVariant = Color(0xFFD1C2CB),
        scrim = Color(0xFF000000),
    ),
    dark = PaletteModeRoles(
        primary = Color(0xFFFBADEE),
        onPrimary = Color(0xFF52184F),
        primaryContainer = Color(0xFF6C2F67),
        onPrimaryContainer = Color(0xFFFFD7F5),
        inversePrimary = Color(0xFF874780),
        secondary = Color(0xFFDABFD2),
        onSecondary = Color(0xFF3D2B3A),
        secondaryContainer = Color(0xFF554151),
        onSecondaryContainer = Color(0xFFF7DAEE),
        tertiary = Color(0xFFFBB4B7),
        onTertiary = Color(0xFF4F2226),
        tertiaryContainer = Color(0xFF6A383B),
        onTertiaryContainer = Color(0xFFFFDADA),
        surface = Color(0xFF171216),
        onSurface = Color(0xFFECDFE5),
        surfaceVariant = Color(0xFF4E444B),
        onSurfaceVariant = Color(0xFFD1C2CB),
        surfaceContainerLowest = Color(0xFF120D11),
        surfaceContainerLow = Color(0xFF201A1E),
        surfaceContainer = Color(0xFF241E22),
        surfaceContainerHigh = Color(0xFF2F282D),
        surfaceContainerHighest = Color(0xFF3A3338),
        surfaceBright = Color(0xFF3E373C),
        surfaceDim = Color(0xFF171216),
        surfaceTint = Color(0xFFFBADEE),
        inverseSurface = Color(0xFFECDFE5),
        inverseOnSurface = Color(0xFF352E33),
        background = Color(0xFF171216),
        onBackground = Color(0xFFECDFE5),
        outline = Color(0xFF9A8D95),
        outlineVariant = Color(0xFF4E444B),
        scrim = Color(0xFF000000),
    ),
)

/**
 * Opt-in AMOLED dark base: the window/root surfaces become pure black, while every
 * surfaceContainer role (including Lowest) stays on the active scheme's tonal ramp
 * so cards, sheets and rows keep their elevation hierarchy instead of flattening
 * onto black. All paired on-roles are unchanged; contrast against black can only
 * rise. Applied to any resolved dark scheme — fixed palette or wallpaper dynamic
 * colors — and ignored in light mode.
 */
internal fun ColorScheme.withAmoledBase(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceDim = Color.Black,
    scrim = Color.Black,
)

/** Effective AMOLED state: the preference applies whenever the app resolves dark,
 *  including over wallpaper dynamic colors. */
fun isAmoledDarkActive(
    amoledDark: Boolean,
    mode: ThemeMode,
    systemDark: Boolean,
): Boolean = amoledDark && resolveTheme(mode, systemDark)

/** The fixed palette scheme for [palette] in the resolved [dark] mode. */
fun paletteColorScheme(
    palette: ThemePalette,
    dark: Boolean,
    amoled: Boolean = false,
): ColorScheme {
    val roles = when (palette) {
        ThemePalette.FOREST -> ForestPalette
        ThemePalette.OCEAN -> OceanPalette
        ThemePalette.AMBER -> AmberPalette
        ThemePalette.BERRY -> BerryPalette
    }
    if (!dark) return roles.lightScheme()
    val darkScheme = roles.darkScheme()
    return if (amoled) darkScheme.withAmoledBase() else darkScheme
}

val MessageBubbleRadius = 16.dp

private fun animatorScaleIsZero(resolver: ContentResolver): Boolean =
    Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

/** The resolved app theme (independent of the system theme when the user pins
 *  light/dark), so composables that own a separate window can match it. */
internal val LocalDarkTheme = staticCompositionLocalOf { false }

/** Whether the system animator scale is currently zero (the accessibility "Remove
 *  animations" setting). Compose itself completes every M3 component animation on the
 *  next frame at that setting, so the flag exists for non-Motion code that reacts to
 *  animation timing: the text-field layout pin must not hold a height for an animation
 *  that never ran. A regular (non-static) local: the value is designed to flip
 *  mid-session via the animator-scale observer, and only the composables that actually
 *  read it should recompose. */
val LocalReducedMotion = compositionLocalOf { false }

/** Remembered animator-scale flag; the observer keeps a mid-session user toggle
 *  honored without re-reading the resolver on every recomposition. */
@Composable
private fun rememberSystemAnimationsDisabled(): Boolean =
    run {
        val resolver = LocalContext.current.contentResolver
        var disabled by remember(resolver) { mutableStateOf(animatorScaleIsZero(resolver)) }
        DisposableEffect(resolver) {
            val observer = object : ContentObserver(null) {
                override fun onChange(selfChange: Boolean) {
                    disabled = animatorScaleIsZero(resolver)
                }
            }
            resolver.registerContentObserver(
                Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
                false,
                observer,
            )
            onDispose { resolver.unregisterContentObserver(observer) }
        }
        disabled
    }

/**
 * Theme restyle (DESIGN.md §3.5 "Theme restyle"): the incoming scheme's
 * colour roles glide on the effects spring — damping 1.0 by design, so a
 * colour never overshoots — while typography and structural swaps stay
 * instant. Called one level inside [MaterialExpressiveTheme] so the animated
 * scheme only overrides the colour locals; the inner theme re-supplies the
 * outer typography, shapes and motion scheme explicitly because
 * MaterialTheme defaults are fresh values, not inherited ones. Reduced motion
 * returns the target unchanged.
 */
@Composable
private fun animatedColorScheme(target: ColorScheme): ColorScheme {
    val spec = MaterialTheme.motionScheme.defaultEffectsSpec<Color>()
    return target.copy(
        primary = animateColorAsState(target.primary, spec, label = "primary").value,
        onPrimary = animateColorAsState(target.onPrimary, spec, label = "onPrimary").value,
        primaryContainer = animateColorAsState(target.primaryContainer, spec, label = "primaryContainer").value,
        onPrimaryContainer = animateColorAsState(target.onPrimaryContainer, spec, label = "onPrimaryContainer").value,
        inversePrimary = animateColorAsState(target.inversePrimary, spec, label = "inversePrimary").value,
        secondary = animateColorAsState(target.secondary, spec, label = "secondary").value,
        onSecondary = animateColorAsState(target.onSecondary, spec, label = "onSecondary").value,
        secondaryContainer = animateColorAsState(target.secondaryContainer, spec, label = "secondaryContainer").value,
        onSecondaryContainer = animateColorAsState(target.onSecondaryContainer, spec, label = "onSecondaryContainer").value,
        tertiary = animateColorAsState(target.tertiary, spec, label = "tertiary").value,
        onTertiary = animateColorAsState(target.onTertiary, spec, label = "onTertiary").value,
        tertiaryContainer = animateColorAsState(target.tertiaryContainer, spec, label = "tertiaryContainer").value,
        onTertiaryContainer = animateColorAsState(target.onTertiaryContainer, spec, label = "onTertiaryContainer").value,
        background = animateColorAsState(target.background, spec, label = "background").value,
        onBackground = animateColorAsState(target.onBackground, spec, label = "onBackground").value,
        surface = animateColorAsState(target.surface, spec, label = "surface").value,
        onSurface = animateColorAsState(target.onSurface, spec, label = "onSurface").value,
        surfaceVariant = animateColorAsState(target.surfaceVariant, spec, label = "surfaceVariant").value,
        onSurfaceVariant = animateColorAsState(target.onSurfaceVariant, spec, label = "onSurfaceVariant").value,
        surfaceTint = animateColorAsState(target.surfaceTint, spec, label = "surfaceTint").value,
        inverseSurface = animateColorAsState(target.inverseSurface, spec, label = "inverseSurface").value,
        inverseOnSurface = animateColorAsState(target.inverseOnSurface, spec, label = "inverseOnSurface").value,
        error = animateColorAsState(target.error, spec, label = "error").value,
        onError = animateColorAsState(target.onError, spec, label = "onError").value,
        errorContainer = animateColorAsState(target.errorContainer, spec, label = "errorContainer").value,
        onErrorContainer = animateColorAsState(target.onErrorContainer, spec, label = "onErrorContainer").value,
        outline = animateColorAsState(target.outline, spec, label = "outline").value,
        outlineVariant = animateColorAsState(target.outlineVariant, spec, label = "outlineVariant").value,
        scrim = animateColorAsState(target.scrim, spec, label = "scrim").value,
        surfaceDim = animateColorAsState(target.surfaceDim, spec, label = "surfaceDim").value,
        surfaceBright = animateColorAsState(target.surfaceBright, spec, label = "surfaceBright").value,
        surfaceContainerLowest = animateColorAsState(target.surfaceContainerLowest, spec, label = "surfaceContainerLowest").value,
        surfaceContainerLow = animateColorAsState(target.surfaceContainerLow, spec, label = "surfaceContainerLow").value,
        surfaceContainer = animateColorAsState(target.surfaceContainer, spec, label = "surfaceContainer").value,
        surfaceContainerHigh = animateColorAsState(target.surfaceContainerHigh, spec, label = "surfaceContainerHigh").value,
        surfaceContainerHighest = animateColorAsState(target.surfaceContainerHighest, spec, label = "surfaceContainerHighest").value,
        primaryFixed = animateColorAsState(target.primaryFixed, spec, label = "primaryFixed").value,
        primaryFixedDim = animateColorAsState(target.primaryFixedDim, spec, label = "primaryFixedDim").value,
        onPrimaryFixed = animateColorAsState(target.onPrimaryFixed, spec, label = "onPrimaryFixed").value,
        onPrimaryFixedVariant = animateColorAsState(target.onPrimaryFixedVariant, spec, label = "onPrimaryFixedVariant").value,
        secondaryFixed = animateColorAsState(target.secondaryFixed, spec, label = "secondaryFixed").value,
        secondaryFixedDim = animateColorAsState(target.secondaryFixedDim, spec, label = "secondaryFixedDim").value,
        onSecondaryFixed = animateColorAsState(target.onSecondaryFixed, spec, label = "onSecondaryFixed").value,
        onSecondaryFixedVariant = animateColorAsState(target.onSecondaryFixedVariant, spec, label = "onSecondaryFixedVariant").value,
        tertiaryFixed = animateColorAsState(target.tertiaryFixed, spec, label = "tertiaryFixed").value,
        tertiaryFixedDim = animateColorAsState(target.tertiaryFixedDim, spec, label = "tertiaryFixedDim").value,
        onTertiaryFixed = animateColorAsState(target.onTertiaryFixed, spec, label = "onTertiaryFixed").value,
        onTertiaryFixedVariant = animateColorAsState(target.onTertiaryFixedVariant, spec, label = "onTertiaryFixedVariant").value,
    )
}

/** Theme resolution precedence: a supported, opted-in dynamic scheme wins; otherwise
 *  the selected fixed palette's scheme for the resolved mode is used. */
internal fun chooseThemeScheme(
    paletteScheme: ColorScheme,
    sdkInt: Int,
    useDynamicColor: Boolean,
    dynamicScheme: () -> ColorScheme,
): ColorScheme = if (shouldUseDynamicColor(sdkInt, useDynamicColor)) {
    dynamicScheme()
} else {
    paletteScheme
}

/** Full theme resolution: pick the active base scheme (wallpaper dynamic colors
 *  when opted-in and supported, otherwise the fixed palette), then lay the opt-in
 *  AMOLED pure-black base over it in resolved dark mode. Wallpaper accents and
 *  tonal containers survive the overlay. */
internal fun resolveThemeScheme(
    paletteScheme: ColorScheme,
    sdkInt: Int,
    useDynamicColor: Boolean,
    dynamicScheme: () -> ColorScheme,
    dark: Boolean,
    amoledDark: Boolean,
): ColorScheme {
    val base = chooseThemeScheme(
        paletteScheme = paletteScheme,
        sdkInt = sdkInt,
        useDynamicColor = useDynamicColor,
        dynamicScheme = dynamicScheme,
    )
    return if (dark && amoledDark) base.withAmoledBase() else base
}

@Composable
fun FrankTheme(
    mode: ThemeMode = ThemeMode.SYSTEM,
    useSystemFont: Boolean = false,
    useDynamicColor: Boolean = false,
    palette: ThemePalette = ThemePalette.FOREST,
    /** Opt-in AMOLED base: pure black root surfaces in resolved dark mode, layered
     *  over fixed palettes or wallpaper colors; raised containers stay tonal. */
    amoledDark: Boolean = false,
    /** Window background behind the Compose root; defaults to the active scheme's
     *  background. The cold-start splash passes [SplashPalette.ground] so the fill
     *  outside rounded window corners matches the forest field until it exits. */
    windowBackgroundOverride: Color? = null,
    content: @Composable () -> Unit,
) {
    val dark = resolveTheme(mode, isSystemInDarkTheme())
    val context = LocalContext.current
    val paletteScheme = remember(palette, dark) { paletteColorScheme(palette, dark) }
    val colorScheme = resolveThemeScheme(
        paletteScheme = paletteScheme,
        sdkInt = Build.VERSION.SDK_INT,
        useDynamicColor = useDynamicColor,
        dynamicScheme = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            } else {
                paletteScheme
            }
        },
        dark = dark,
        amoledDark = amoledDark,
    )
    val typography = remember(useSystemFont) { buildTypography(appFontFamily(useSystemFont)) }

    // The theme root owns the activity window. A Dialog draws its own window over
    // the bars and the activity's tint does not reach it, so full-screen dialog
    // hosts re-apply the appearance inside their dialog content through
    // [SystemBarIconAppearance]. A SideEffect (not DisposableEffect): re-assert the
    // appearance after every recomposition, so a platform reset (API 30's theme
    // attribute, a window-layout change) is corrected on the next frame. The window
    // keeps an open dialog's tint over the theme's.
    val view = LocalView.current
    val window = view.hostingWindow()
    val windowBackground = windowBackgroundOverride ?: colorScheme.background
    SideEffect {
        window?.applyThemeSystemBarAppearance(themeLightIcons = dark)
        // Before the first Compose frame paints (and after every scheme change),
        // keep the window background on the active scheme's root colour so an
        // opt-in AMOLED launch does not flash the static tonal XML background.
        window?.setBackgroundDrawable(ColorDrawable(windowBackground.toArgb()))
    }

    val reducedMotion = rememberSystemAnimationsDisabled()
    CompositionLocalProvider(
        LocalReducedMotion provides reducedMotion,
        LocalDarkTheme provides dark,
    ) {
        MaterialExpressiveTheme(
            colorScheme = colorScheme,
            typography = typography,
        ) {
            val restyled = if (reducedMotion) colorScheme else animatedColorScheme(colorScheme)
            MaterialExpressiveTheme(
                colorScheme = restyled,
                typography = typography,
                shapes = MaterialTheme.shapes,
                motionScheme = MaterialTheme.motionScheme,
            ) {
                // Focus indication is an inset ring rather than an opacity layer
                // (DESIGN.md §7): the ring follows the control's own rounded shape,
                // so keyboard/D-pad focus on a pill or a segmented row stays legible
                // where a state layer would disappear into the container colour.
                // Touch users are unaffected; the ring only draws while focused.
                CompositionLocalProvider(
                    LocalRippleThemeConfiguration provides
                        RippleDefaults.InsetFocusRingThemeConfiguration,
                    content = content,
                )
            }
        }
    }
}
