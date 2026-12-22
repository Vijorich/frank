package app.frank.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import kotlinx.coroutines.launch

/** The sheet-state default both adaptive hosts share: with no half anchor the sheet
 *  may only be hidden or fully expanded, otherwise Material's full anchor set. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun rememberAdaptiveSheetState(skipPartiallyExpanded: Boolean): SheetState =
    rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = if (skipPartiallyExpanded) {
            setOf(SheetValue.Hidden, SheetValue.Expanded)
        } else {
            setOf(SheetValue.Hidden, SheetValue.PartiallyExpanded, SheetValue.Expanded)
        },
    )

/** Thin seam over the M3 modal bottom sheet so call sites stay on one component.
 *  The plate keeps the M3 default `CornerExtraLargeTop` (28dp top corners), not the
 *  all-corner `shapes.extraLarge` dialog role.
 *
 *  [skipPartiallyExpanded] drops the half-height anchor for a sheet whose content
 *  is a short, non-scrolling read-only panel: a drag then either dismisses or
 *  opens the sheet fully, instead of resting with the panel clipped (DESIGN.md
 *  §4.4). Ignored when the caller supplies its own [sheetState]. [gesturesEnabled]
 *  is the escape hatch for a sheet that owns a vertical gesture of its own; it
 *  defaults to Material's dragging.
 *
 *  The sheet's window appearance is passed to M3 through
 *  [ModalBottomSheetProperties] instead of `SystemBarIconAppearance`: M3
 *  re-asserts that window's bar icons from the content colour in its own
 *  `SideEffect`, which runs after this content's effects, so an effect push would
 *  be overwritten. The activity window keeps `FrankTheme`'s tint.
 *
 *  Back is split with Material: the app handler intercepts only the
 *  expanded-with-anchor state, the one where Material's own handler would collapse
 *  to half height instead of dismissing; in every other visible state (half height,
 *  or sheets with no half anchor) Material's built-in predictive back runs — the
 *  sheet scales with the finger and commit dismisses. The intercepted state keeps
 *  the app behavior: hide first, then [onDismissRequest]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppModalBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    skipPartiallyExpanded: Boolean = false,
    gesturesEnabled: Boolean = true,
    sheetState: SheetState = rememberAdaptiveSheetState(skipPartiallyExpanded),
    content: @Composable ColumnScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    val darkTheme = LocalDarkTheme.current
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = sheetState,
        sheetGesturesEnabled = gesturesEnabled,
        // M3 owns the sheet window's bar appearance (see the KDoc); pass the app
        // theme explicitly so a pinned light/dark preference wins over contentColor.
        properties = ModalBottomSheetProperties(
            isAppearanceLightStatusBars = !darkTheme,
            isAppearanceLightNavigationBars = !darkTheme,
        ),
    ) {
        val columnScope = this
        val backEventState = rememberNavigationEventState(currentInfo = NavigationEventInfo.None)
        NavigationBackHandler(
            state = backEventState,
            isBackEnabled = sheetState.isVisible &&
                sheetState.currentValue == SheetValue.Expanded &&
                sheetState.hasPartiallyExpandedState,
            onBackCompleted = {
                scope.launch { sheetState.hide() }.invokeOnCompletion {
                    if (!sheetState.isVisible) onDismissRequest()
                }
            },
        )
        Box(Modifier.fillMaxWidth().testTag("app-modal-sheet")) {
            columnScope.content()
        }
    }
}

/** Max height of the two floating dialog hosts — the expanded [AppAdaptiveSheet]
 *  surface and the medium/expanded [AppAdaptiveEditorDialog] surface — as a
 *  window-height fraction. One value, so both hosts read as one surface class
 *  instead of two differently sized floating dialogs. */
internal const val FloatingDialogHeightFraction = 0.85f

/**
 * The floating dialog plate both medium/expanded hosts share: M3's
 * [BasicAlertDialog] over one `extraLarge` `surfaceContainerLow` surface with the
 * overlay shadow, capped at [FloatingDialogHeightFraction] of the window. Callers
 * own the plate's [modifier] (it carries the host's own testTag) and its content
 * column, so the editor header/save bar and the sheet's padded panel cannot drift
 * into two differently drawn dialogs.
 */
@Composable
internal fun FloatingDialogSurface(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val maxHeight = (LocalConfiguration.current.screenHeightDp * FloatingDialogHeightFraction).dp
    BasicAlertDialog(onDismissRequest = onDismissRequest) {
        Surface(
            modifier = modifier
                .fillMaxWidth()
                .heightIn(max = maxHeight),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shadowElevation = 6.dp,
            content = content,
        )
    }
}

/**
 * Adaptive sheet host: a modal bottom sheet at compact/medium widths and a floating
 * dialog surface at expanded widths. M3 `1.5.0-rc01` has no public side sheet, so
 * the expanded branch is the approved floating surface: same content, overlay
 * elevation, bounded readable width and a normal dismissal path.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppAdaptiveSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    skipPartiallyExpanded: Boolean = false,
    gesturesEnabled: Boolean = true,
    sheetState: SheetState = rememberAdaptiveSheetState(skipPartiallyExpanded),
    content: @Composable ColumnScope.() -> Unit,
) {
    if (LocalWidthClass.current != WidthClass.EXPANDED) {
        AppModalBottomSheet(
            onDismissRequest = onDismissRequest,
            modifier = modifier,
            skipPartiallyExpanded = skipPartiallyExpanded,
            gesturesEnabled = gesturesEnabled,
            sheetState = sheetState,
            content = content,
        )
        return
    }
    FloatingDialogSurface(
        onDismissRequest = onDismissRequest,
        modifier = modifier.testTag("adaptive-sheet-floating"),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(vertical = Dimens.space8)
        ) {
            content()
        }
    }
}
