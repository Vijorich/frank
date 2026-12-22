@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.frank.nutritionui

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ShapeDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.material3.ToggleButtonSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.frank.R
import app.frank.nutrition.MeasurementCatalog
import app.frank.nutrition.MetricKind
import app.frank.ui.AppSelectionMenu
import app.frank.ui.AppTextButton
import app.frank.ui.CheckReveal
import app.frank.ui.Dimens
import app.frank.ui.FlexibleSelector
import app.frank.ui.MenuOption
import app.frank.ui.RowIndicationShape
import app.frank.ui.RowMenuState
import app.frank.ui.SelectionEmphasisText
import app.frank.ui.SelectorChevron
import app.frank.ui.effectsContentTransform
import app.frank.ui.pressPosition
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.toImmutableList

@Composable
internal fun metricLabel(kind: MetricKind): String =
    stringResource(MeasurementCatalog.spec(kind).labelRes)

@Composable
internal fun MetricSelector(
    enabled: ImmutableList<MetricKind>,
    selected: MetricKind,
    onSelect: (MetricKind) -> Unit,
    modifier: Modifier = Modifier,
) {
    val menuState = remember { RowMenuState() }
    val selectedLabel = metricLabel(selected)
    val changeLabel = stringResource(R.string.cd_change_selection)
    val selectorDescription = stringResource(
        R.string.cd_selector_value,
        stringResource(R.string.measurements_metrics),
        selectedLabel,
    )

    Box(modifier) {
        Row(
            modifier = Modifier
                // The selector is a bare row with no rounded container: clip
                // its indication to the shared row shape so the ripple/hover
                // never reads as a bare rectangle.
                .clip(RowIndicationShape)
                .pressPosition(menuState)
                .semantics(mergeDescendants = true) {
                    contentDescription = selectorDescription
                }
                .combinedClickable(
                    role = Role.Button,
                    onClickLabel = changeLabel,
                    onLongClickLabel = changeLabel,
                    onClick = { menuState.openAtLastPress() },
                    onLongClick = { menuState.openAtLastPress() },
                )
                .testTag("metric-selector"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                selectedLabel,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(Dimens.space8))
            SelectorChevron(
                expanded = menuState.expanded,
                size = 24.dp,
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
        AppSelectionMenu(
            expanded = menuState.expanded,
            onDismissRequest = { menuState.close() },
            options = enabled.map { MenuOption(it, metricLabel(it)) }.toImmutableList(),
            selectedKey = selected,
            onSelectRequest = onSelect,
            itemTag = { kind -> "metric-chip-${kind.name}" },
            offset = menuState.offset,
            dragState = menuState,
        )
    }
}

@Composable
internal fun MetricPickerDialog(
    enabled: ImmutableSet<MetricKind>,
    kinds: ImmutableList<MetricKind>,
    onToggle: (MetricKind, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val hasBodyKinds = kinds.any { it !in MeasurementCatalog.activityKinds }
    val hasHealthConnectKinds = kinds.any { it in MeasurementCatalog.activityKinds }
    var healthConnect by rememberSaveable {
        mutableStateOf(!hasBodyKinds && hasHealthConnectKinds)
    }
    // Near-full by design: the metrics picker is a dense checklist, not a
    // focused form, so it claims the window minus its scrim insets. The panel
    // fills the window, so the platform's outside-tap dismissal can never
    // fire: taps in the scrim insets dismiss here instead, while the surface
    // swallows taps on its own area so a tap on the card never dismisses.
    val maxHeight = LocalConfiguration.current.screenHeightDp.dp * 0.92f

    BasicAlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) { detectTapGestures(onTap = { onDismiss() }) }
                .padding(horizontal = Dimens.space16, vertical = Dimens.space24),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier
                    .pointerInput(Unit) { detectTapGestures { } }
                    .fillMaxWidth()
                    .widthIn(max = Dimens.dialogMaxWidth)
                    .heightIn(max = maxHeight)
                    .testTag("metrics-picker"),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shadowElevation = 6.dp,
            ) {
                Column(Modifier.padding(Dimens.space24)) {
                    Text(
                        stringResource(R.string.measurements_metrics),
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    Spacer(Modifier.height(Dimens.space16))
                    if (hasBodyKinds && hasHealthConnectKinds) {
                        FlexibleSelector(
                            options = listOf(
                                false to stringResource(R.string.measurements_title),
                                true to stringResource(R.string.health_section_health_connect),
                            ).toImmutableList(),
                            selected = healthConnect,
                            onSelect = { healthConnect = it },
                            tagFor = { health ->
                                if (health) {
                                    "metrics-category-health-connect"
                                } else {
                                    "metrics-category-body"
                                }
                            },
                        )
                        Spacer(Modifier.height(Dimens.space12))
                    }
                    // Category swap is a sized content swap (DESIGN.md §3.5
                    // "Content swap"): the grids differ in height, so the slot
                    // follows on fast spatial while the two sets crossfade on
                    // effects; reduced motion snaps both.
                    val categoryTransform = effectsContentTransform()
                    AnimatedContent(
                        targetState = healthConnect,
                        transitionSpec = { categoryTransform },
                        modifier = Modifier.weight(1f, fill = false),
                        contentAlignment = Alignment.TopStart,
                        label = "metricCategory",
                    ) { isHealth ->
                        val visibleKinds = kinds.filter {
                            (it in MeasurementCatalog.activityKinds) == isHealth
                        }.toImmutableList()
                        MetricToggleTiles(
                            kinds = visibleKinds,
                            enabled = enabled,
                            onToggle = onToggle,
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(
                                    if (isHealth) {
                                        Modifier.testTag("metrics-health-connect-section")
                                    } else {
                                        Modifier
                                    },
                                ),
                        )
                    }
                    Spacer(Modifier.height(Dimens.space24))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        AppTextButton(onClick = onDismiss) {
                            Text(stringResource(R.string.action_done))
                        }
                    }
                }
            }
        }
    }
}

private const val MetricTileColumns = 2

@Composable
private fun MetricToggleTiles(
    kinds: ImmutableList<MetricKind>,
    enabled: ImmutableSet<MetricKind>,
    onToggle: (MetricKind, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val rows = remember(kinds) { kinds.chunked(MetricTileColumns) }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        // The grid is one connected group in both axes: the library's 2dp
        // connected seam separates rows as well as columns, so every tile
        // joins its neighbours through shared 8dp inner corners.
        verticalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        rows.forEachIndexed { rowIndex, rowKinds ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(
                    ButtonGroupDefaults.ConnectedSpaceBetween,
                ),
            ) {
                rowKinds.forEachIndexed { columnIndex, kind ->
                    val selected = kind in enabled
                    MetricToggleTile(
                        kind = kind,
                        selected = selected,
                        shapes = metricTileShapes(
                            rowIndex = rowIndex,
                            rowCount = rows.size,
                            columnIndex = columnIndex,
                            rowSize = rowKinds.size,
                        ),
                        onToggle = onToggle,
                        modifier = Modifier
                            // A lone last tile is the row's only weighted child,
                            // so it spans the full grid width and joins the row
                            // above; paired rows share the width equally.
                            .weight(1f)
                            .testTag("metric-toggle-${kind.name}"),
                    )
                }
            }
        }
    }
}

/** Connected-group corner geometry for one tile of the two-column grid. A corner
 *  on an internal seam (a neighbour above/below or beside it) takes the
 *  library's `CornerSmall` (8dp) resting corner and `CornerExtraSmall` (4dp)
 *  pressed corner, as the connected leading/trailing buttons do; a corner on
 *  the grid's outer boundary stays a full pill. Checked tiles still morph to
 *  `connectedButtonCheckedShape` (the full pill). A lone last tile spans both
 *  columns, so its only seam is above and its bottom corners end the grid. */
private fun metricTileShapes(
    rowIndex: Int,
    rowCount: Int,
    columnIndex: Int,
    rowSize: Int,
): ToggleButtonShapes {
    val hasLeft = columnIndex > 0
    val hasRight = columnIndex < rowSize - 1
    val hasAbove = rowIndex > 0
    val hasBelow = rowIndex < rowCount - 1
    val outer = CornerSize(50)
    val seam = ShapeDefaults.Small.topStart
    val pressedSeam = ShapeDefaults.ExtraSmall.topStart
    return ToggleButtonShapes(
        shape = RoundedCornerShape(
            topStart = if (hasAbove || hasLeft) seam else outer,
            topEnd = if (hasAbove || hasRight) seam else outer,
            bottomEnd = if (hasBelow || hasRight) seam else outer,
            bottomStart = if (hasBelow || hasLeft) seam else outer,
        ),
        pressedShape = RoundedCornerShape(
            topStart = if (hasAbove || hasLeft) pressedSeam else outer,
            topEnd = if (hasAbove || hasRight) pressedSeam else outer,
            bottomEnd = if (hasBelow || hasRight) pressedSeam else outer,
            bottomStart = if (hasBelow || hasLeft) pressedSeam else outer,
        ),
        checkedShape = ButtonGroupDefaults.connectedButtonCheckedShape,
    )
}

@Composable
private fun MetricToggleTile(
    kind: MetricKind,
    selected: Boolean,
    shapes: ToggleButtonShapes,
    onToggle: (MetricKind, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    // The M3 Expressive ToggleButton owns the selection feel: its container
    // colours animate themselves, the pressed and checked corner shapes morph
    // on the fast spatial spec (connected unselected inner corners 8dp →
    // full pill when checked), and it carries the Checkbox role for this
    // multi-select checklist. Content padding and the 56dp floor keep the
    // dense two-line tile grid of the dialog.
    ToggleButton(
        checked = selected,
        onCheckedChange = { on -> onToggle(kind, on) },
        modifier = modifier.heightIn(min = 56.dp),
        buttonSize = ToggleButtonSize.Small,
        shapes = shapes,
        contentPadding = PaddingValues(
            horizontal = Dimens.space12,
            vertical = Dimens.space8,
        ),
    ) {
        // The row is width-filled: the reserved emphasized bounds keep the
        // label's wrap count — and so the row's height — static on
        // selection.
        SelectionEmphasisText(
            text = metricLabel(kind),
            selected = selected,
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier
                .weight(1f)
                .padding(end = Dimens.space8),
            maxLines = if (LocalDensity.current.fontScale >= 1.3f) {
                Int.MAX_VALUE
            } else {
                2
            },
            // The tile label wraps (two lines at default scale), so the
            // slot must probe the emphasized wrap; clipping matches the
            // row's trailing check slot.
            softWrap = true,
            overflow = TextOverflow.Clip,
            // The row weights fix the tile width from the grid, not the
            // label's hug: reserving the emphasized advance here would make
            // a weighted tile's internal label slot ask for more width than
            // its cell on selection. Only the wrap count (the height) is
            // reserved.
            reserveWidth = false,
        )
        // §3.5 "Selection check": a user-caused selection draws its check
        // with the shared reveal instead of popping in. The 18dp slot is
        // composed in both states (a spacer reserved it unselected before),
        // so the toggle never reflows the row.
        Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
            CheckReveal(visible = selected) {
                Icon(
                    ImageVector.vectorResource(R.drawable.check),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
