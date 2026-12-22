package app.frank.ui

import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.window.core.layout.WindowSizeClass

enum class WidthClass { COMPACT, MEDIUM, EXPANDED }

val LocalWidthClass = compositionLocalOf { WidthClass.COMPACT }

/** Outer screen gutter: 16dp on compact, 24dp on medium/expanded. */
@Composable
fun screenGutter(): androidx.compose.ui.unit.Dp =
    if (LocalWidthClass.current == WidthClass.COMPACT) Dimens.space16 else Dimens.space24

/**
 * Extra start padding a top-app-bar title needs on top of material3's fixed
 * 16dp title inset (`TopAppBarTitleInset`) to sit on [screenGutter]: 0dp at
 * COMPACT, 8dp at MEDIUM/EXPANDED. material3 1.5 exposes no title-padding
 * parameter on `TopAppBar` or `MediumFlexibleTopAppBar`, so the title composable
 * carries the delta.
 */
@Composable
fun topAppBarTitleGutter(): androidx.compose.ui.unit.Dp = screenGutter() - Dimens.space16

@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun currentWidthClass(): WidthClass =
    with(currentWindowAdaptiveInfoV2().windowSizeClass) {
        when {
            isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND) -> WidthClass.EXPANDED
            isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND) -> WidthClass.MEDIUM
            else -> WidthClass.COMPACT
        }
    }