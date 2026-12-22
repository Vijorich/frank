@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.frank.ui


import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.material3.ToggleButtonSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.frank.R
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

/** Shared trailing chevron for every dropdown/selector trigger: rotates 180°
 *  while its menu/dialog is open on the fast spatial token (DESIGN.md §3.5
 *  "Selector chevrons"); reduced motion snaps. */
@Composable
fun SelectorChevron(
    expanded: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = Dimens.iconMedium,
    tint: Color = LocalContentColor.current,
    contentDescription: String? = null,
) {
    Icon(
        ImageVector.vectorResource(R.drawable.keyboard_arrow_down),
        contentDescription = contentDescription,
        tint = tint,
        modifier = modifier
            .size(size)
            .rotate(rememberSelectorChevronRotation(expanded)),
    )
}

/** Pixel margin kept between ConnectedSelector's probe pack and ButtonGroup's
 *  intrinsic fit test, so a probe/intrinsic divergence cannot drop a chip. */
private const val ButtonGroupPackSafetyMarginPx = 2

/**
 * Widths that make a row's chips fill [totalWidth] while keeping every chip at
 * least as wide as its natural [naturalWidths] probe. Extra space goes to the
 * narrowest chips first (water-filling), so short labels share a fair equal
 * width and a long label only keeps its own larger share. The result sums to
 * [totalWidth] whenever totalWidth >= the natural sum.
 */
private fun fullWidthChipWidths(naturalWidths: List<Int>, totalWidth: Int): List<Float> {
    if (naturalWidths.isEmpty()) return emptyList()
    val n = naturalWidths.size
    val naturalSum = naturalWidths.sum()
    if (totalWidth <= naturalSum) return naturalWidths.map { it.toFloat() }
    val fixed = BooleanArray(n)
    var fixedSum = 0
    var fixedCount = 0
    while (fixedCount < n) {
        val freeCount = n - fixedCount
        val share = (totalWidth - fixedSum) / freeCount
        var newlyFixed = -1
        for (index in 0 until n) {
            if (!fixed[index] && naturalWidths[index] > share) {
                newlyFixed = index
                break
            }
        }
        if (newlyFixed < 0) break
        fixed[newlyFixed] = true
        fixedSum += naturalWidths[newlyFixed]
        fixedCount++
    }
    val freeCount = n - fixedCount
    val remaining = totalWidth - fixedSum
    val base = if (freeCount > 0) remaining / freeCount else 0
    var remainder = if (freeCount > 0) remaining % freeCount else 0
    val result = FloatArray(n)
    for (index in 0 until n) {
        if (fixed[index]) {
            result[index] = naturalWidths[index].toFloat()
        } else {
            val add = if (remainder > 0) {
                remainder--
                1
            } else {
                0
            }
            result[index] = (base + add).toFloat()
        }
    }
    return result.toList()
}

/** Single-choice group semantics: the row announces itself as a group and each
 *  [ToggleButton] as one radio option. M3's own segmented-button row does the same
 *  (`selectableGroup()` + `role = Role.RadioButton`). */
private fun Modifier.selectorGroupSemantics(): Modifier = this.selectableGroup()

/** Single-choice connected toggle group. While the options fit the available
 *  width this is one connected group hugging its chips. M3 forbids wrapping a
 *  group's buttons to a second line, so once they no longer fit the group
 *  re-flows into stacked connected groups: one per row, with the connected
 *  join shapes recomputed per row position (the alternative — a horizontally
 *  scrolling row — clips the trailing chip at the screen edge with no
 *  affordance). Rows are packed from each chip's emphasized (selected) label
 *  width, so a selection's weight bump never reflows the rows after layout.
 *  The 8dp gap between stacked rows is a project decision; M3 only says
 *  stacked groups stay close and don't interact vertically. */
@Composable
fun <T> ConnectedSelector(
    options: ImmutableList<Pair<T, String>>,
    selected: T?,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    tagFor: ((T) -> String)? = null,
    enabledFor: ((T) -> Boolean)? = null,
) {
    val sources = remember(options.size) { List(options.size) { MutableInteractionSource() } }
    val contentPadding = ToggleButtonDefaults.contentPaddingFor(ToggleButtonSize.Small)
    val expandedRatio = buttonGroupExpandedRatio()
    val layoutDirection = LocalLayoutDirection.current
    val compressionLimit = contentPadding.calculateEndPadding(layoutDirection)
    val groupPressed = rememberButtonGroupPressed(sources)
    SubcomposeLayout(modifier.selectorGroupSemantics()) { constraints ->
        if (options.isEmpty()) return@SubcomposeLayout layout(0, 0) {}
        // Probe pass: one throwaway chip per option, rendered at the selected
        // emphasis so the packed rows hold the weight-bumped labels too. Shapes
        // don't change a chip's width, so the probe reuses the standalone shape.
        // The probe is composed but never placed, and composed nodes still
        // register semantics — clearing them keeps TalkBack and test queries
        // from seeing a ghost duplicate of every option.
        val chipWidths = options.mapIndexed { index, (value, label) ->
            subcompose("probe$index") {
                Box(Modifier.clearAndSetSemantics { }) {
                    SelectorChip(
                        value = value,
                        label = label,
                        isSelected = true,
                        onSelect = onSelect,
                        shapes = ToggleButtonDefaults.shapesFor(ToggleButtonSize.Small),
                        interactionSource = sources[index],
                        contentPadding = contentPadding,
                        enabled = enabledFor?.invoke(value) ?: true,
                        tagFor = null,
                        contentPressed = false,
                    )
                }
            }.maxOf { it.measure(Constraints()).width }
        }
        // Greedy pack: a row's width is its chips plus the library's connected
        // seams (ConnectedSpaceBetween is a positive 2dp arrangement spacing, so
        // the shapes bite together); ButtonGroup's default arrangement is 12dp
        // disconnected (ButtonGroupSmallTokens.BetweenSpace).
        val seam = ButtonGroupDefaults.ConnectedSpaceBetween.roundToPx()
        val available = constraints.maxWidth
        // A lone chip wider than the row is clamped to the available width so
        // ButtonGroup's fit test still succeeds: with an empty overflow indicator,
        // an item ButtonGroup judges too wide would be dropped silently.
        val maxChipWidth = if (available == Constraints.Infinity) null else available.toDp()
        // Leave a small safety margin between the probe pack and ButtonGroup's
        // own intrinsic fit test for multi-chip rows; an intrinsic/measured
        // divergence would otherwise drop the trailing item silently.
        val packLimit = if (available == Constraints.Infinity) {
            available
        } else {
            (available - ButtonGroupPackSafetyMarginPx).coerceAtLeast(0)
        }
        val rows = mutableListOf<List<Int>>()
        var currentRow = mutableListOf<Int>()
        var currentWidth = 0
        chipWidths.forEachIndexed { index, width ->
            val projected = if (currentRow.isEmpty()) width else currentWidth + seam + width
            if (currentRow.isEmpty() ||
                available == Constraints.Infinity || projected <= packLimit
            ) {
                currentRow.add(index)
                currentWidth = projected
            } else {
                rows += currentRow
                currentRow = mutableListOf(index)
                currentWidth = width
            }
        }
        if (currentRow.isNotEmpty()) rows += currentRow
        val rowGap = Dimens.space8.roundToPx()
        val rowPlaceables = rows.mapIndexed { rowIndex, row ->
            subcompose("row$rowIndex") {
                // The row is an M3 ButtonGroup so its children get the library's
                // press-compression (`animateWidth`) and measure policy while
                // keeping our connected shapes and per-row seam recomputation.
                // StableButtonGroupContent keeps each chip's label laid out at its
                // resting width through the squeeze. The empty overflow indicator
                // and menu are required: rows are packed to fit (an over-wide lone
                // chip is clamped), so no excess item may be routed into an
                // unreachable menu.
                ButtonGroup(
                    overflowIndicator = {},
                    expandedRatio = expandedRatio,
                    horizontalArrangement = Arrangement.spacedBy(
                        ButtonGroupDefaults.ConnectedSpaceBetween,
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    row.forEachIndexed { position, index ->
                        val (value, label) = options[index]
                        customItem(
                            buttonGroupContent = {
                                SelectorChip(
                                    value = value,
                                    label = label,
                                    isSelected = selected == value,
                                    onSelect = onSelect,
                                    shapes = chipConnectedShapes(position, row.lastIndex),
                                    interactionSource = sources[index],
                                    contentPadding = contentPadding,
                                    enabled = enabledFor?.invoke(value) ?: true,
                                    tagFor = tagFor,
                                    contentPressed = groupPressed,
                                    modifier = Modifier
                                        .animateWidth(sources[index], compressionLimit)
                                        .then(
                                            if (maxChipWidth != null) {
                                                Modifier.widthIn(max = maxChipWidth)
                                            } else {
                                                Modifier
                                            }
                                        ),
                                )
                            },
                            menuContent = {},
                        )
                    }
                }
            }.map { it.measure(Constraints(maxWidth = constraints.maxWidth)) }.first()
        }
        val height = rowPlaceables.sumOf { it.height } + rowGap * (rows.size - 1)
        val width = rowPlaceables.maxOf { it.width }
        layout(width, height) {
            var y = 0
            rowPlaceables.forEach { placeable ->
                placeable.placeRelative(0, y)
                y += placeable.height + rowGap
            }
        }
    }
}

/** One option button of a [ConnectedSelector], shared by the measure probe and
 *  the placed rows so a probe width is the placed width. */
@Composable
private fun <T> SelectorChip(
    value: T,
    label: String,
    isSelected: Boolean,
    onSelect: (T) -> Unit,
    shapes: ToggleButtonShapes,
    interactionSource: MutableInteractionSource,
    contentPadding: PaddingValues,
    enabled: Boolean,
    tagFor: ((T) -> String)?,
    contentPressed: Boolean,
    modifier: Modifier = Modifier,
) {
    ToggleButton(
        checked = isSelected,
        onCheckedChange = { checked -> if (checked) onSelect(value) },
        enabled = enabled,
        shapes = shapes,
        interactionSource = interactionSource,
        contentPadding = contentPadding,
        modifier = modifier
            .then(tagFor?.let { Modifier.testTag(it(value)) } ?: Modifier)
            .semantics {
                role = Role.RadioButton
                this.selected = isSelected
            },
    ) {
        StableButtonGroupContent(pressed = contentPressed) {
            // Checked rises one emphasis step through the variable weight, inside
            // a slot reserved at the emphasized advance: the chip never resizes on
            // selection (the probe above packs rows from that same width).
            SelectionEmphasisText(
                text = label,
                selected = isSelected,
                maxLines = 1,
                softWrap = false,
                // An overlong label widens its chip instead of truncating.
                overflow = TextOverflow.Visible,
            )
        }
    }
}

@Composable
fun <T> DropdownSelector(
    options: ImmutableList<Pair<T, String>>,
    selected: T?,
    onSelect: (T?) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    noneLabel: String? = null,
    placeholder: String? = null,
    shape: Shape = TextFieldDefaults.roundedShape,
    /** Stable per-option tag for Robolectric tests, applied to the menu row. */
    tagFor: ((T) -> String)? = null,
) {
    var menuState = remember { RowMenuState() }
    // The menu is the field's own dropdown: it takes the field's width and start edge
    // so an option's text sits in the column the value uses (M3's exposed-dropdown
    // geometry). Measured rather than assumed: the field's width depends on the
    // caller's gutter, the density and the font scale.
    var anchorWidth by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val selectedLabel = options.firstOrNull { it.first == selected }?.second
        ?: noneLabel
        ?: ""
    // Memoized: the menu's row list is rebuilt only when its inputs change, not on
    // every recomposition while the menu is closed.
    val menuOptions = remember(options, noneLabel) {
        buildList<MenuOption<T?>> {
            if (noneLabel != null) add(MenuOption<T?>(null, noneLabel))
            options.forEach { add(MenuOption(it.first, it.second)) }
        }.toImmutableList()
    }
    // The caller's modifier may carry a screen gutter; it must sit outside the menu's
    // anchor. The inner box is the origin both pressPosition and the popup share.
    Box(modifier) {
        Box(
            Modifier
                .fillMaxWidth()
                .onSizeChanged { anchorWidth = it.width }
        ) {
            ReadOnlySelectorField(
                value = selectedLabel,
                label = label,
                onClick = { menuState.openAtLastPress() },
                onLongClick = { menuState.openAtLastPress() },
                overlayModifier = Modifier.pressPosition(menuState),
                placeholder = placeholder,
                trailingIcon = {
                    // The open state reads on the affordance itself; the rotation
                    // rides the same fast-spatial spec the plate opens on.
                    SelectorChevron(
                        expanded = menuState.expanded,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                shape = shape,
            )
            AppSelectionMenu<T?>(
                expanded = menuState.expanded,
                onDismissRequest = { menuState.close() },
                options = menuOptions,
                selectedKey = selected,
                onSelectRequest = onSelect,
                // The menu is typed on `T?` (a `noneLabel` row carries a null key);
                // a caller's per-option tag only ever addresses real options.
                itemTag = tagFor?.let { tag -> { key: T? -> key?.let(tag).orEmpty() } },
                offset = menuState.offset,
                dragState = menuState,
                geometry = MenuGeometry.Field,
                menuWidth = anchorWidth.takeIf { it > 0 }?.let { with(density) { it.toDp() } },
            )
        }
    }
}

/**
 * Read-only field that opens a picker/menu when tapped. The field itself leaves the
 * accessibility tree (no focus target, no duplicate node); the tap overlay is the single
 * node and carries the label, the value and the click action, so TalkBack hears one button
 * instead of an unlabelled field plus an unnamed tap target.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ReadOnlySelectorField(
    value: String,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    overlayModifier: Modifier = Modifier,
    fieldModifier: Modifier = Modifier,
    placeholder: String? = null,
    /** Error state for the picked value: the field's own error outline plus the
     *  message in its supporting slot. The tap overlay carries the same error in
     *  semantics, since the field's own node leaves the accessibility tree. */
    isError: Boolean = false,
    supportingText: String? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    shape: Shape = TextFieldDefaults.roundedShape,
    onLongClick: (() -> Unit)? = null,
    /** Trailing action with its own click target and semantics (e.g. Remove).
     *  The field reserves the slot space so the value never runs under it; the
     *  action itself draws above the tap overlay, measured onto the reserved
     *  slot, and stays its own accessibility node (a nested merging root under
     *  the merged overlay button). */
    trailingAction: (@Composable () -> Unit)? = null,
) {
    val clickLabel = stringResource(R.string.cd_change_selection)
    val displayValue = selectorDisplayValue(value, placeholder)
    val spokenDescription = if (displayValue.isNotBlank()) {
        stringResource(R.string.cd_selector_value, label, displayValue)
    } else {
        label
    }
    // Distance from the field's end edge to the reserved slot. The text field's
    // own icon inset is internal, so it is measured after layout: the action
    // lands on the slot at every inset, density and font scale.
    //
    // The two coordinates are raw layout data, deliberately outside the snapshot
    // system: the handle is live, so it follows every scroll frame without a callback
    // per frame. `onPlaced` fires only when a node is actually re-placed. `actionInset`
    // is the one snapshot value, written only when the distance between the nodes
    // changes, so scrolling never recomposes the field.
    val fieldAt = remember { CoordinatesRef() }
    val slotAt = remember { CoordinatesRef() }
    var actionInset by remember { mutableStateOf(0.dp) }
    val density = LocalDensity.current
    val ltr = LocalLayoutDirection.current == LayoutDirection.Ltr
    fun updateActionInset() {
        val field = fieldAt.coordinates
        val slot = slotAt.coordinates
        if (field == null || slot == null || !field.isAttached || !slot.isAttached) return
        val fieldBounds = field.boundsInRoot()
        val slotBounds = slot.boundsInRoot()
        val inset = with(density) {
            if (ltr) (fieldBounds.right - slotBounds.right).toDp()
            else (slotBounds.left - fieldBounds.left).toDp()
        }
        if (inset != actionInset) actionInset = inset
    }
    Box(modifier) {
        AppTextField(
            // The read-only field cannot take focus, so a placeholder passed only
            // to the field would never show at rest. Render the placeholder as the
            // resting value (the spoken value already used it).
            state = rememberSyncedTextFieldState(displayValue),
            readOnly = true,
            label = label,
            placeholder = null,
            isError = isError,
            supportingText = supportingText,
            trailingIcon = if (trailingAction == null) {
                trailingIcon
            } else {
                {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (trailingIcon != null) trailingIcon()
                        Spacer(Modifier.width(Dimens.space8))
                        // The action's touch-target footprint: reserves the slot
                        // and reports where it landed for the measurement above.
                        Box(
                            Modifier
                                .size(SelectorTrailingActionTarget)
                                .onPlaced { c ->
                                    slotAt.coordinates = c
                                    updateActionInset()
                                }
                        )
                    }
                }
            },
            shape = shape,
            modifier = fieldModifier
                .fillMaxWidth()
                .focusProperties { canFocus = false }
                .clearAndSetSemantics {}
                .onPlaced { c ->
                    fieldAt.coordinates = c
                    updateActionInset()
                }
        )
        Box(
            overlayModifier
                .matchParentSize()
                .clip(shape)
                .semantics(mergeDescendants = true) {
                    contentDescription = spokenDescription
                    if (isError && supportingText != null) error(supportingText)
                    if (onLongClick != null) {
                        onLongClick(clickLabel) {
                            onLongClick()
                            true
                        }
                    }
                }
                .combinedClickable(
                    role = Role.Button,
                    onClickLabel = clickLabel,
                    onLongClickLabel = onLongClick?.let { clickLabel },
                    onClick = onClick,
                    onLongClick = onLongClick,
                ),
        ) {
            if (trailingAction != null) {
                Box(
                    Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = actionInset)
                        // Nested merging root: the overlay button stays one
                        // node and this action stays a second one.
                        .semantics(mergeDescendants = true) { }
                ) { trailingAction() }
            }
        }
    }
}

/** Touch target reserved for a selector field's trailing action (M3 48dp). */
private val SelectorTrailingActionTarget = 48.dp

/** The resting value of a read-only selector: an unset field shows its placeholder
 *  as text (the field cannot take focus, so a placeholder slot would stay hidden). */
internal fun selectorDisplayValue(value: String, placeholder: String?): String =
    value.ifBlank { placeholder.orEmpty() }

/** Layout-only coordinates of a selector's field or action slot: raw node data,
 *  kept out of the snapshot system so a scrolling host never invalidates
 *  composition. */
private class CoordinatesRef {
    var coordinates: LayoutCoordinates? = null
}

@Composable
fun <T> FlexibleSelector(
    options: ImmutableList<Pair<T, String>>,
    selected: T?,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    tagFor: ((T) -> String)? = null,
    enabledFor: ((T) -> Boolean)? = null,
) {
    val labelMaxLines = titleMaxLinesForFontScale(LocalDensity.current.fontScale)
    val contentPadding = ToggleButtonDefaults.contentPaddingFor(ToggleButtonSize.Small)
    val expandedRatio = buttonGroupExpandedRatio()
    val layoutDirection = LocalLayoutDirection.current
    val compressionLimit = contentPadding.calculateEndPadding(layoutDirection)
    val sources = remember(options.size) { List(options.size) { MutableInteractionSource() } }
    val groupPressed = rememberButtonGroupPressed(sources)
    // Every child is weighted, so the group fills the row exactly and can never
    // take ButtonGroup's overflow branch; the empty indicator/menu only satisfy
    // the API. StableButtonGroupContent keeps each label at its resting width
    // through the squeeze, so the compression never ellipsizes the neighbour.
    ButtonGroup(
        overflowIndicator = {},
        expandedRatio = expandedRatio,
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.selectorGroupSemantics(),
    ) {
        options.forEachIndexed { index, (value, label) ->
            customItem(
                buttonGroupContent = {
                    val isSelected = selected == value
                    ToggleButton(
                        checked = isSelected,
                        onCheckedChange = { checked -> if (checked) onSelect(value) },
                        enabled = enabledFor?.invoke(value) ?: true,
                        shapes = chipConnectedShapes(index, options.lastIndex),
                        contentPadding = contentPadding,
                        interactionSource = sources[index],
                        modifier = Modifier
                            .weight(1f)
                            .animateWidth(sources[index], compressionLimit)
                            .then(tagFor?.let { Modifier.testTag(it(value)) } ?: Modifier)
                            .semantics {
                                role = Role.RadioButton
                                this.selected = isSelected
                            },
                    ) {
                        StableButtonGroupContent(pressed = groupPressed) {
                            // The chip is width-filled; the reserved emphasized bounds keep
                            // the label's wrap — and so the row's height — static too.
                            SelectionEmphasisText(
                                text = label,
                                selected = isSelected,
                                maxLines = labelMaxLines,
                                softWrap = labelMaxLines > 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                menuContent = {},
            )
        }
    }
}

/** The app's filter control: a single-line connected [ToggleButton] group, not
 *  M3 `FilterChip`. Visible options carry `Role.RadioButton` semantics; hidden
 *  options are menu rows marked chosen and live in the popup, outside the
 *  `selectableGroup` subtree (which covers the visible prefix only). At any
 *  width every option stays reachable: the leading prefix that fits renders as
 *  the connected group, and the remaining options move into the app's
 *  [AppSelectionMenu] opened from a trailing overflow icon button (M3E
 *  `ButtonGroup` overflow, app menu plate). On a bounded row the visible chips
 *  fill the available width without shrinking below their natural widths, with
 *  the overflow trigger on the trailing edge. A group whose options all fit
 *  never shows the trigger; an empty option list composes nothing; when no
 *  option fits, only the overflow trigger renders. */
@Composable
fun <T> ChipGroup(
    options: ImmutableList<T>,
    selected: T?,
    optionLabel: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    tagFor: ((T) -> String)? = null,
) {
    val overflowLabel = stringResource(R.string.cd_more)
    val contentPadding = ToggleButtonDefaults.contentPaddingFor(ToggleButtonSize.Small)
    val expandedRatio = buttonGroupExpandedRatio()
    val layoutDirection = LocalLayoutDirection.current
    val compressionLimit = contentPadding.calculateEndPadding(layoutDirection)
    val sources = remember(options.size) { List(options.size) { MutableInteractionSource() } }
    val groupPressed = rememberButtonGroupPressed(sources)
    val overflowMenu = remember { RowMenuState() }
    SubcomposeLayout(modifier.selectorGroupSemantics()) { constraints ->
        if (options.isEmpty()) return@SubcomposeLayout layout(0, 0) {}
        val chipWidths = options.mapIndexed { index, option ->
            subcompose("probe$index") {
                Box(Modifier.clearAndSetSemantics { }) {
                    ChipToggle(
                        label = optionLabel(option),
                        isSelected = true,
                        onSelect = {},
                        shapes = ToggleButtonDefaults.shapesFor(ToggleButtonSize.Small),
                        interactionSource = sources[index],
                        contentPadding = contentPadding,
                        tag = null,
                        contentPressed = false,
                    )
                }
            }.maxOf { it.measure(Constraints()).width }
        }
        val overflowWidth = subcompose("overflowProbe") {
            Box(Modifier.clearAndSetSemantics { }) {
                ChipOverflowIcon(overflowLabel = overflowLabel, onClick = {})
            }
        }.maxOf { it.measure(Constraints()).width }
        val seam = ButtonGroupDefaults.ConnectedSpaceBetween.roundToPx()
        val available = constraints.maxWidth
        val totalWidth = chipWidths.sum() + seam * (chipWidths.size - 1)
        var visibleCount = options.size
        if (available != Constraints.Infinity && totalWidth > available) {
            // Greedy prefix pack: keep the leading chips while the prefix, the
            // seam before the trigger and the trigger itself all fit. The probe
            // uses the emphasized (selected) label width, so a selection step
            // never moves an option between the row and the menu.
            var used = 0
            var kept = 0
            for (width in chipWidths) {
                val add = if (kept == 0) width else seam + width
                if (used + add + seam + overflowWidth <= available) {
                    used += add
                    kept++
                } else {
                    break
                }
            }
            visibleCount = kept
        }
        val overflow = visibleCount < options.size
        val fillWidth = available != Constraints.Infinity
        val targetChipWidths = if (fillWidth && visibleCount > 0) {
            val prefixWidth = if (overflow) {
                available - seam - overflowWidth
            } else {
                available
            }
            val targetSum = (prefixWidth - seam * (visibleCount - 1)).coerceAtLeast(0)
            fullWidthChipWidths(chipWidths.take(visibleCount), targetSum)
        } else {
            emptyList()
        }
        val rowPlaceable = subcompose("row") {
            Row(
                modifier = if (fillWidth) Modifier.fillMaxWidth() else Modifier,
                horizontalArrangement = Arrangement.spacedBy(
                    ButtonGroupDefaults.ConnectedSpaceBetween,
                ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (visibleCount > 0) {
                    // The visible prefix is an M3 ButtonGroup so its chips get
                    // the library's press-compression (`animateWidth`) and measure
                    // policy, with StableButtonGroupContent keeping each label at
                    // its resting width. A bounded row fills the width with
                    // water-filled weights (never below each chip's natural width),
                    // while the overflow trigger keeps its own width at the end.
                    // The empty indicator and menu are required: the prefix was
                    // packed to fit, so no option may be dropped into an
                    // unreachable internal menu.
                    ButtonGroup(
                        overflowIndicator = {},
                        expandedRatio = expandedRatio,
                        horizontalArrangement = Arrangement.spacedBy(
                            ButtonGroupDefaults.ConnectedSpaceBetween,
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = if (fillWidth) Modifier.weight(1f) else Modifier,
                    ) {
                        for (position in 0 until visibleCount) {
                            val option = options[position]
                            customItem(
                                buttonGroupContent = {
                                    ChipToggle(
                                        label = optionLabel(option),
                                        isSelected = selected == option,
                                        onSelect = { onSelect(option) },
                                        shapes = chipConnectedShapes(
                                            position,
                                            visibleCount - 1,
                                        ),
                                        interactionSource = sources[position],
                                        contentPadding = contentPadding,
                                        tag = tagFor?.invoke(option),
                                        contentPressed = groupPressed,
                                        modifier = Modifier
                                            .then(
                                                if (targetChipWidths.isNotEmpty()) {
                                                    Modifier.weight(
                                                        targetChipWidths[position],
                                                    )
                                                } else {
                                                    Modifier
                                                }
                                            )
                                            .animateWidth(
                                                sources[position],
                                                compressionLimit,
                                            ),
                                    )
                                },
                                menuContent = {},
                            )
                        }
                    }
                }
                if (overflow) {
                    ChipOverflow(
                        hidden = options.subList(visibleCount, options.size),
                        selected = selected,
                        optionLabel = optionLabel,
                        onSelect = onSelect,
                        tagFor = tagFor,
                        menuState = overflowMenu,
                        overflowLabel = overflowLabel,
                    )
                }
            }
        }.map { it.measure(Constraints(maxWidth = constraints.maxWidth)) }.first()
        layout(rowPlaceable.width, rowPlaceable.height) {
            rowPlaceable.placeRelative(0, 0)
        }
    }
}

@Composable
private fun ChipToggle(
    label: String,
    isSelected: Boolean,
    onSelect: () -> Unit,
    shapes: ToggleButtonShapes,
    interactionSource: MutableInteractionSource,
    contentPadding: PaddingValues,
    tag: String?,
    contentPressed: Boolean,
    modifier: Modifier = Modifier,
) {
    ToggleButton(
        checked = isSelected,
        onCheckedChange = { checked -> if (checked) onSelect() },
        shapes = shapes,
        contentPadding = contentPadding,
        interactionSource = interactionSource,
        modifier = modifier
            .then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .semantics {
                role = Role.RadioButton
                this.selected = isSelected
            },
    ) {
        StableButtonGroupContent(pressed = contentPressed) {
            ChipGroupLabel(label, isSelected)
        }
    }
}

@Composable
private fun ChipOverflowIcon(
    overflowLabel: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AppFilledIconButton(
        onClick = onClick,
        modifier = modifier,
        tooltip = overflowLabel,
    ) {
        Icon(
            ImageVector.vectorResource(R.drawable.more_vert),
            contentDescription = overflowLabel,
        )
    }
}

@Composable
private fun <T> ChipOverflow(
    hidden: List<T>,
    selected: T?,
    optionLabel: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    tagFor: ((T) -> String)?,
    menuState: RowMenuState,
    overflowLabel: String,
) {
    // Leaving composition because the group now fits (or changed its options)
    // must not leave the remembered state expanded: the next trigger composition
    // would otherwise pop the old menu open immediately.
    DisposableEffect(menuState) {
        onDispose {
            if (menuState.expanded) menuState.close()
        }
    }
    val labels = hidden.map { optionLabel(it) }
    val menuOptions = remember(hidden, labels) {
        hidden.zip(labels) { key, label -> MenuOption(key, label) }.toImmutableList()
    }
    Box {
        ChipOverflowIcon(
            overflowLabel = overflowLabel,
            onClick = {
                if (menuState.expanded) menuState.close() else menuState.openAtLastPress()
            },
            modifier = Modifier
                .pressPosition(menuState)
                .testTag("chipGroupOverflow"),
        )
        AppSelectionMenu(
            expanded = menuState.expanded,
            onDismissRequest = { menuState.close() },
            options = menuOptions,
            selectedKey = selected,
            onSelectRequest = onSelect,
            itemTag = tagFor,
            offset = menuState.offset,
            dragState = menuState,
        )
    }
}

@Composable
private fun ChipGroupLabel(text: String, selected: Boolean) {
    // Filter chip label: the reserved emphasized slot keeps every chip's width
    // and position static while the selection travels through the group.
    SelectionEmphasisText(
        text = text,
        selected = selected,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun chipConnectedShapes(index: Int, groupLastIndex: Int): ToggleButtonShapes = when {
    index == 0 && index < groupLastIndex -> ButtonGroupDefaults.connectedLeadingButtonShapes()
    index == groupLastIndex && index > 0 -> ButtonGroupDefaults.connectedTrailingButtonShapes()
    index == 0 -> ToggleButtonDefaults.shapesFor(ToggleButtonSize.Small)
    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
}
