@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.frank.ui

import androidx.collection.intListOf
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.DropdownMenuPopupPositionProvider
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorPosition
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.nonInteractiveScrollbar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import app.frank.R
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull

/** Production menu geometry, exposed so tests exercise the wiring the app uses. */
@Composable
internal fun appMenuGroupShapes(index: Int, count: Int): androidx.compose.material3.MenuGroupShapes =
    MenuDefaults.groupShape(index, count)

/**
 * Production menu item geometry, exposed so tests exercise the wiring the app uses.
 *
 * A lone item overrides the library: `MenuDefaults.itemShape` resolves standalone
 * rows to the 4dp middle-item shape, so a one-item menu clips its hover band to
 * near-square corners while multi-item menus show 12dp ends. A lone row is both the
 * first and the last item, so it takes the full `CornerMedium` rounding. The
 * selected shape stays the library default (also 12dp), so nothing else changes.
 */
@Composable
internal fun appMenuItemShapes(index: Int, count: Int): androidx.compose.material3.MenuItemShapes =
    if (count == 1) {
        MenuDefaults.itemShapes(shape = RoundedCornerShape(Dimens.radiusMenuLoneItem))
    } else {
        MenuDefaults.itemShape(index, count)
    }

/**
 * Row geometry of a popup menu's plate.
 *
 * [Touch] anchors the plate at the press point and lets it size to its content: the
 * menus a row or an icon button opens. [Field] anchors it to the field's own edge at
 * the field's width and opens below the field, so an option's text sits in the same
 * column as the value above it (the M3 exposed-dropdown geometry, see
 * [app.frank.ui.DropdownSelector]). A field plate moves the check to the row's end:
 * a leading check would either shift the selected label out of that column or reserve
 * an icon slot on every row and indent all of them.
 */
enum class MenuGeometry { Touch, Field }

/** Row padding that puts a field menu's option text on the field's own text column:
 *  M3 insets a selectable row's surface by 4dp, so 12dp of content padding lands the
 *  text 16dp from the plate's edge — the inset `AppTextField` uses for its value. */
private val FieldSelectableRowPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp)

class MenuAction(
    val label: String,
    val leadingIcon: ImageVector? = null,
    val enabled: Boolean = true,
    /** Renders the row in the error colour (delete, wipe, remove). */
    val destructive: Boolean = false,
    /** Stable selection tag for Robolectric tests (the row's testTag). */
    val tag: String? = null,
    /**
     * Opens a second-level menu anchored at this row's end edge instead of firing
     * [onClick]: the row gains a trailing chevron and opens the child on click, so the
     * pointer-only hover path the M3 sample uses never becomes the only way in.
     *
     * The content owns its own plate and rows (build it with
     * [AppSelectionMenuContent]); the scope carries the child's drag-select state and
     * its dismiss action.
     */
    val submenu: (@Composable (MenuSubmenuScope) -> Unit)? = null,
    val onClick: () -> Unit = {},
)

/** Handed to a [MenuAction.submenu]'s content: the child popup's drag-select state
 *  and the way to close it (a pick closes the child before it reports). */
class MenuSubmenuScope internal constructor(
    val menuState: RowMenuState,
    private val onDismissRequest: () -> Unit,
) {
    fun dismiss() = onDismissRequest()
}

/**
 * One visual group inside a menu plate: an optional label row above the actions under
 * it. Groups are separated by [MenuDefaults.GroupSpacing] and each rounds its own
 * outer corners, so a grouped menu reads as stacked plates rather than one long list.
 */
class MenuActionGroup(
    val label: String? = null,
    val actions: ImmutableList<MenuAction>,
)

class MenuOption<T>(
    val key: T,
    val label: String,
    val supportingText: String? = null,
)


/**
 * State of one row's menu: the anchor position for the popup, plus the drag-select
 * geometry. A press-and-hold opens the menu with the finger still down, so the same
 * gesture can keep moving: the item under the finger gets the standard hover state
 * layer, and releasing over it fires it ([MenuDragSelectEffect]). Positions live in
 * SCREEN space: the row and the popup are separate windows, so window-local coordinates
 * are not comparable — the screen is the only space the two share.
 */
class RowMenuState {
    var expanded: Boolean by mutableStateOf(false)
        private set
    var offset: DpOffset by mutableStateOf(DpOffset.Zero)
        private set

    /**
     * Row coordinates, kept up to date by [pressPosition]; maps the gesture to screen
     * space. A plain field, not snapshot state: nothing observes it — it is read only
     * inside pointer-event callbacks. `onPlaced` (not `onGloballyPositioned`) is the
     * source: the handle is live, so it tracks ancestor scrolling without a callback
     * per scroll frame.
     */
    private var anchorCoordinates: LayoutCoordinates? = null

    /** Item geometry in the popup window, keyed by the item's row index in the whole
     *  menu. Resolved to screen bounds only when the finger moves, so the popup window
     *  position and the open animation are measured as they are at that moment. */
    private var itemGeometry: Map<Int, ItemGeometry> by mutableStateOf(emptyMap())

    /** Finger position (screen space) while a drag-select gesture is down. */
    private var pointer: Offset? by mutableStateOf(null)

    private var moved: Boolean by mutableStateOf(false)

    /** True once the drag has begun; disabled items are never valid targets. */
    internal val isDragging: Boolean
        get() = moved

    /** Enabled item under the finger; null while the menu is closed, before the drag
     *  starts, and between or over disabled items. */
    val hoveredItem: Int?
        get() {
            val at = pointer ?: return null
            if (!expanded || !moved) return null
            return itemGeometry.entries
                .firstOrNull { (_, item) ->
                    item.enabled && item.coordinates.boundsOnScreen()?.contains(at) == true
                }
                ?.key
        }

    private data class ItemGeometry(
        val coordinates: LayoutCoordinates,
        val enabled: Boolean,
    )

    /** Set when the gesture ends: the item index to fire, or [DragSelectCancel]. */
    internal var pendingSelection: Int? by mutableStateOf(null)
        private set

    fun notePress(at: DpOffset) {
        offset = at
    }

    fun openAtLastPress() {
        // A selection or geometry left behind while no menu was composed must never
        // affect a later opening.
        pendingSelection = null
        itemGeometry = emptyMap()
        expanded = true
    }

    fun close() {
        expanded = false
        pendingSelection = null
        itemGeometry = emptyMap()
        cancelGesture()
    }

    internal fun noteAnchorCoordinates(coordinates: LayoutCoordinates) {
        anchorCoordinates = coordinates
    }

    internal fun noteItemCoordinates(
        index: Int,
        coordinates: LayoutCoordinates,
        enabled: Boolean,
    ) {
        val current = itemGeometry[index]
        if (current?.coordinates !== coordinates || current.enabled != enabled) {
            itemGeometry = itemGeometry + (index to ItemGeometry(coordinates, enabled))
        }
    }

    /** Starts a fresh press. Resetting here is what stops an interrupted earlier
     *  gesture from making the next press look like a drag. */
    internal fun beginGesture() {
        pointer = null
        moved = false
    }

    internal fun noteGesture(local: Offset, movedNow: Boolean) {
        pointer = anchorCoordinates
            ?.takeIf { it.isAttached }
            ?.localToScreen(local)
            ?.takeIf { it.isSpecified }
        moved = moved || movedNow
    }

    /** Same tracking for a press that starts inside the popup: its finger position is
     *  local to the pressed item, so the item's own coordinates map it to screen space. */
    internal fun noteItemGesture(index: Int, local: Offset, movedNow: Boolean) {
        pointer = itemGeometry[index]
            ?.coordinates
            ?.takeIf { it.isAttached }
            ?.localToScreen(local)
            ?.takeIf { it.isSpecified }
        moved = moved || movedNow
    }

    internal fun endGesture() {
        val index = hoveredItem
        pendingSelection = when {
            // Gestures that never belonged to an open menu leave no pending work.
            !expanded || !moved -> null
            index != null -> index
            else -> DragSelectCancel
        }
        cancelGesture()
    }

    /** Drops the gesture tracking without selecting; the menu keeps its own state. */
    internal fun cancelGesture() {
        pointer = null
        moved = false
    }

    internal fun clearPendingSelection() {
        pendingSelection = null
    }

    internal companion object {
        /** Released outside every item: dismiss without firing. */
        const val DragSelectCancel = -1
    }
}

/**
 * Tracks the press that opens a row's menu: notes the anchor, then follows the finger
 * in screen space until it lifts so the opened menu can highlight and select by drag.
 * The events are observed, never consumed, until the menu opens — from then on the drag
 * belongs to the menu, and consuming it keeps the list under the row from scrolling away
 * mid-selection.
 */
fun Modifier.pressPosition(state: RowMenuState?): Modifier =
    if (state == null) {
        this
    } else {
        this
            .onPlaced { state.noteAnchorCoordinates(it) }
            .pointerInput(state) {
                awaitEachGesture {
                    try {
                        trackDragSelect(
                            state = state,
                            onDown = { local ->
                                state.beginGesture()
                                state.notePress(DpOffset(local.x.toDp(), local.y.toDp()))
                            },
                            onMove = { local, movedNow -> state.noteGesture(local, movedNow) },
                            shouldConsume = { state.expanded },
                        )
                    } finally {
                        state.cancelGesture()
                    }
                }
            }
    }

/**
 * Follows a press that starts *inside* an already open menu. The row's [pressPosition]
 * gesture lives in another window and cannot see these items, so each item tracks its
 * own press. A hold arms drag-select; a normal swipe stays available to the scrollable
 * menu instead of being swallowed by the selection gesture.
 */
internal fun Modifier.menuDragTarget(
    state: RowMenuState?,
    index: Int,
    enabled: Boolean = true,
): Modifier =
    if (state == null) {
        this
    } else {
        this
            .onPlaced { state.noteItemCoordinates(index, it, enabled) }
            .pointerInput(state, index) {
                awaitEachGesture {
                    try {
                        trackDragSelect(
                            state = state,
                            onDown = { local ->
                                state.beginGesture()
                                state.noteItemGesture(index, local, movedNow = false)
                            },
                            onMove = { local, movedNow ->
                                state.noteItemGesture(index, local, movedNow)
                            },
                            shouldConsume = { state.isDragging },
                            requireLongPress = true,
                        )
                    } finally {
                        state.cancelGesture()
                    }
                }
            }
    }

/**
 * Shared gesture body: reports the finger in screen space, resolves the release through
 * [RowMenuState], and consumes the movement once the drag belongs to the menu. The
 * release position is applied before resolution, so the item under the lifted finger is
 * the one selected even when the up event moves without a preceding move event.
 */
private suspend fun AwaitPointerEventScope.trackDragSelect(
    state: RowMenuState,
    onDown: (Offset) -> Unit,
    onMove: (local: Offset, movedNow: Boolean) -> Unit,
    shouldConsume: () -> Boolean,
    requireLongPress: Boolean = false,
) {
    val down = awaitFirstDown(requireUnconsumed = false)
    onDown(down.position)
    onMove(down.position, false)
    if (requireLongPress) {
        val held = awaitLongPressOrCancellation(down.id)
        if (held == null) {
            state.cancelGesture()
            return
        }
    }
    val slop = viewConfiguration.touchSlop
    while (true) {
        val event = awaitPointerEvent()
        val change = event.changes.lastOrNull { it.id == down.id }
        if (change == null) {
            // The gesture was cancelled (window focus change, system gesture):
            // drop the tracking so the next press starts clean.
            state.cancelGesture()
            return
        }
        if (!change.pressed) {
            // Resolve at the release position, not at the last move event. For the
            // hold-gated item path a release without movement remains a normal click.
            val movedOnUp = !requireLongPress &&
                (change.position - down.position).getDistance() > slop
            onMove(change.position, movedOnUp)
            if (shouldConsume()) change.consume()
            state.endGesture()
            return
        }
        val movedNow =
            if (requireLongPress) {
                change.position != down.position
            } else {
                (change.position - down.position).getDistance() > slop
            }
        onMove(change.position, movedNow)
        if (shouldConsume()) change.consume()
    }
}

/**
 * Drag-select inside an open menu: a light tick on every item the finger enters, a
 * confirm tick when the release fires one. [onFire] receives the row index of the
 * whole menu (the caller maps it back to its actions/options).
 */
@Composable
internal fun MenuDragSelectEffect(state: RowMenuState?, onFire: (Int) -> Unit) {
    if (state == null) return
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(state) {
        snapshotFlow { state.hoveredItem }
            .distinctUntilChanged()
            .filterNotNull()
            .collect { haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.pendingSelection }
            .filterNotNull()
            .collect { index ->
                state.clearPendingSelection()
                if (index == RowMenuState.DragSelectCancel) {
                    state.close()
                } else {
                    haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                    onFire(index)
                }
            }
    }
}

/**
 * Drives the standard M3 hover state layer on the item under the drag finger. The
 * menu's `ripple()` reacts to [HoverInteraction] exactly like a pointer hovering a
 * button, so drag-select reads as the same hover the rest of the UI has — not a
 * separate outline. Without a [state] the source stays quiet.
 */
@Composable
internal fun rememberMenuDragInteraction(
    state: RowMenuState?,
    index: Int,
): MutableInteractionSource {
    val interactionSource = remember { MutableInteractionSource() }
    val enter = remember { HoverInteraction.Enter() }
    val hovered = state != null && state.hoveredItem == index
    LaunchedEffect(state, hovered) {
        if (hovered) {
            interactionSource.emit(enter)
        } else {
            // Also emit when the state is removed: an item that stays composed while
            // its menu loses drag state must not keep a stale hover layer.
            interactionSource.emit(HoverInteraction.Exit(enter))
        }
    }
    return interactionSource
}

/** Bounds of this layout in SCREEN space, or null when it is no longer attached (the
 *  item has just left the popup) or the platform cannot map it. Screen space is what
 *  lets an item inside the popup window be hit-tested against a finger position that
 *  arrives through the row's own window. */
private fun LayoutCoordinates.boundsOnScreen(): Rect? {
    if (!isAttached) return null
    val topLeft = localToScreen(Offset.Zero)
    val bottomRight = localToScreen(Offset(size.width.toFloat(), size.height.toFloat()))
    if (!topLeft.isSpecified || !bottomRight.isSpecified) return null
    return Rect(topLeft, bottomRight)
}

@Composable
fun AppActionsMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    actions: ImmutableList<MenuAction>,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset.Zero,
    dragState: RowMenuState? = null,
    vibrant: Boolean = false,
) {
    AppActionsMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        groups = remember(actions) { listOf(MenuActionGroup(actions = actions)).toImmutableList() },
        modifier = modifier,
        offset = offset,
        dragState = dragState,
        vibrant = vibrant,
    )
}

/**
 * Action menu whose rows are split into labeled groups: each group is its own plate
 * segment with the group's own end rounding, separated by [MenuDefaults.GroupSpacing]
 * (M3 Expressive grouped menu, `GroupedMenuSample`). A [MenuActionGroup.label] renders
 * M3's label row above the group's first action.
 */
@Composable
@JvmName("AppActionsMenuGrouped")
fun AppActionsMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    groups: ImmutableList<MenuActionGroup>,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset.Zero,
    dragState: RowMenuState? = null,
    vibrant: Boolean = false,
) {
    // An empty action list must not open an empty plate; the caller keeps its expanded
    // flag, but nothing composes until there is something to show.
    if (groups.all { it.actions.isEmpty() }) return
    AnchoredMenuPopup(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        offset = offset,
        modifier = modifier
    ) {
        // Row indices are global to the popup: drag-select reports one index, so the
        // groups must share one numbering space.
        val visibleGroups = remember(groups) { groups.filter { it.actions.isNotEmpty() } }
        val rows = remember(visibleGroups) { visibleGroups.flatMap { it.actions }.toImmutableList() }
        val dragBases = remember(visibleGroups) { menuGroupDragBases(visibleGroups) }
        MenuDragSelectEffect(dragState) { index ->
            // A submenu row is never a drag target (its row registers as disabled for
            // the drag), so a release can only land on a firing action.
            rows.getOrNull(index)?.takeIf { it.submenu == null }?.let { action ->
                // A release over a disabled action cancels: the menu closes, nothing fires.
                onDismissRequest()
                if (action.enabled) action.onClick()
            }
        }
        visibleGroups.forEachIndexed { groupIndex, group ->
            if (groupIndex > 0) AppMenuGroupGap()
            AppMenuGroup(
                index = groupIndex,
                count = visibleGroups.size,
                label = group.label,
                vibrant = vibrant,
            ) {
                MenuActionRows(
                    actions = group.actions,
                    onDismissRequest = onDismissRequest,
                    dragBase = dragBases[groupIndex],
                    dragState = dragState,
                    vibrant = vibrant,
                )
            }
        }
    }
}

/**
 * One plate segment of a menu: M3's group shapes for this group's position, an
 * optional label row with the divider M3 draws under it, then the rows.
 */
@Composable
private fun AppMenuGroup(
    index: Int,
    count: Int,
    vibrant: Boolean,
    modifier: Modifier = Modifier,
    label: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    DropdownMenuGroup(
        shapes = appMenuGroupShapes(index, count),
        modifier = modifier,
        containerColor = if (vibrant) {
            MenuDefaults.groupVibrantContainerColor
        } else {
            MenuDefaults.groupStandardContainerColor
        },
        content = {
            if (label != null) {
                MenuDefaults.DropdownMenuGroupLabel { Text(label) }
                HorizontalDivider(
                    modifier = Modifier.padding(MenuDefaults.HorizontalDividerPadding),
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
            }
            content()
        },
    )
}

/** The M3 Expressive gap between two menu group plates. */
@Composable
private fun AppMenuGroupGap() {
    Spacer(Modifier.height(MenuDefaults.GroupSpacing))
}

/**
 * The drag-select index of each group's first row: drag-select reports one index for
 * the whole popup, so every group's rows are numbered after the groups before it.
 * Pure, so the numbering is asserted directly.
 */
internal fun menuGroupDragBases(groups: List<MenuActionGroup>): List<Int> =
    groups.runningFold(0) { base, group -> base + group.actions.size }

/**
 * The selection a *popup* paints, frozen for as long as it is on screen.
 *
 * A pick applies at once (the trigger row must show the new value immediately), but the
 * popup is still animating out at that moment — [DropdownMenuPopup] keeps its content
 * composed until the exit transition finishes. Repainting the closing menu with the new
 * selection therefore makes it visibly jump: the selected row's container colour, text
 * colour and item shape all flip mid-exit. So the popup keeps the picture it opened
 * with, and the snapshot is refreshed as the next opening is composed.
 *
 * The refresh happens *while* composing the opening frame, not in a [LaunchedEffect]:
 * an effect runs only after the popup has already composed, so reopening would paint
 * the previous choice for a frame before correcting itself.
 */
@Composable
internal fun <T> rememberSelectionWhileOpen(expanded: Boolean, selectedKey: T?): T? {
    var shown by remember { mutableStateOf(selectedKey) }
    // Plain bookkeeping, deliberately not snapshot state: detecting the opening edge
    // must not itself schedule another composition.
    val open = remember { OpenTransition() }
    if (open.expanded != expanded) {
        open.expanded = expanded
        // The popup content composes after this in the same pass, so it reads the
        // refreshed value on its very first frame. Nothing is written while closing.
        if (expanded) shown = selectedKey
    }
    return shown
}

private class OpenTransition {
    var expanded = false
}

@Composable
fun <T> AppSelectionMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    options: ImmutableList<MenuOption<T>>,
    selectedKey: T?,
    onSelectRequest: (T) -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset.Zero,
    itemTag: ((T) -> String)? = null,
    actions: ImmutableList<MenuAction> = persistentListOf(),
    dragState: RowMenuState? = null,
    vibrant: Boolean = false,
    geometry: MenuGeometry = MenuGeometry.Touch,
    menuWidth: Dp? = null,
) {
    // A popup that paints the applied choice from its opening frame (see below).
    val shownSelection = rememberSelectionWhileOpen(expanded, selectedKey)
    AnchoredMenuPopup(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        offset = offset,
        modifier = modifier,
        geometry = geometry,
        menuWidth = menuWidth,
    ) {
        AppSelectionMenuContent(
            options = options,
            selectedKey = shownSelection,
            onSelectRequest = onSelectRequest,
            onDismissRequest = onDismissRequest,
            itemTag = itemTag,
            actions = actions,
            dragState = dragState,
            vibrant = vibrant,
            geometry = geometry,
        )
    }
}

/**
 * The rows of a selection menu without its popup: option rows, then (as a second
 * group) any action rows. Extracted so a [MenuAction.submenu] can paint the same list
 * inside its own child popup.
 *
 * [selectedKey] is the value painted now; [AppSelectionMenu] passes the frozen
 * snapshot it keeps for the popup's lifetime.
 */
@Composable
fun <T> AppSelectionMenuContent(
    options: ImmutableList<MenuOption<T>>,
    selectedKey: T?,
    onSelectRequest: (T) -> Unit,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    itemTag: ((T) -> String)? = null,
    actions: ImmutableList<MenuAction> = persistentListOf(),
    dragState: RowMenuState? = null,
    vibrant: Boolean = false,
    geometry: MenuGeometry = MenuGeometry.Touch,
) {
    if (options.isEmpty() && actions.isEmpty()) return
    // Row indices are global to the popup: drag-select reports one index and the two
    // groups must not share a numbering space.
    val actionsBase = options.size
    val optionGroups = if (options.isNotEmpty()) 1 else 0
    val groupCount = optionGroups + if (actions.isNotEmpty()) 1 else 0
    val field = geometry == MenuGeometry.Field
    MenuDragSelectEffect(dragState) { index ->
        val option = options.getOrNull(index)
        if (option != null) {
            onDismissRequest()
            onSelectRequest(option.key)
        } else {
            actions.getOrNull(index - actionsBase)?.let { action ->
                // Same cancel rule as the actions menu: a release over a disabled
                // action closes the menu without firing it.
                onDismissRequest()
                if (action.enabled) action.onClick()
            }
        }
    }
    Column(modifier) {
        if (options.isNotEmpty()) {
            AppMenuGroup(
                index = 0,
                count = groupCount,
                vibrant = vibrant,
            ) {
                MenuOptionRows(
                    options = options,
                    selectedIndex = options.indexOfFirst { it.key == selectedKey },
                    onPick = onSelectRequest,
                    onDismissRequest = onDismissRequest,
                    itemTag = itemTag,
                    dragState = dragState,
                    vibrant = vibrant,
                    contentPadding = if (field) FieldSelectableRowPadding else null,
                    checkAtEnd = field,
                )
            }
        }
        if (actions.isNotEmpty()) {
            if (options.isNotEmpty()) AppMenuGroupGap()
            AppMenuGroup(
                index = optionGroups,
                count = groupCount,
                vibrant = vibrant,
            ) {
                MenuActionRows(
                    actions = actions,
                    onDismissRequest = onDismissRequest,
                    dragBase = actionsBase,
                    dragState = dragState,
                    vibrant = vibrant,
                    contentPadding = if (field) FieldSelectableRowPadding else null,
                )
            }
        }
    }
}

/**
 * Main-axis room for the menu plate's own elevation shadow.
 *
 * A scroll container clips its main axis at the viewport edge and deliberately leaves
 * the cross axis unclipped for shadows (foundation's `clipScrollableContainer`). The
 * menu popup scrolls its groups, so a plate flush with the viewport lost its shadow on
 * the top and bottom; on the light theme that cut edge read as a smudge. Compose's own
 * remedy for a larger unclipped area is content padding inside the scrollable, which
 * this inset provides. The anchor candidates subtract the same amount so the plate
 * still opens where the finger was. A long list scrolled to either extreme moves the
 * inset out of view, so only that edge's shadow clips again.
 */
private val MenuShadowInset = Dimens.space8

@Composable
private fun AnchoredMenuPopup(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    offset: DpOffset,
    modifier: Modifier = Modifier,
    geometry: MenuGeometry = MenuGeometry.Touch,
    menuWidth: Dp? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val density = LocalDensity.current
    val anchorPosition = remember(offset, density, geometry) {
        val tapX = with(density) { offset.x.roundToPx() }
        val tapY = with(density) { offset.y.roundToPx() }
        val inset = with(density) { MenuShadowInset.roundToPx() }
        val tap = IntOffset(tapX, tapY)
        MenuAnchorPosition.Custom(
            xCandidates = {
                menuAnchorCandidates(
                    geometry = geometry,
                    anchorBounds = anchorBounds,
                    windowSize = windowSize,
                    menuSize = menuSize,
                    layoutDirection = layoutDirection,
                    tap = tap,
                    inset = inset,
                ).x.toIntList()
            },
            yCandidates = {
                menuAnchorCandidates(
                    geometry = geometry,
                    anchorBounds = anchorBounds,
                    windowSize = windowSize,
                    menuSize = menuSize,
                    layoutDirection = layoutDirection,
                    tap = tap,
                    inset = inset,
                ).y.toIntList()
            },
        )
    }
    val positioned = MenuDefaults.rememberDropdownMenuPopupPositionProvider(
        dropdownMenuAnchorPosition = anchorPosition,
    )
    MenuPopupShell(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        popupPositionProvider = positioned,
        modifier = modifier,
        width = if (geometry == MenuGeometry.Field) menuWidth else null,
        content = content,
    )
}

/**
 * Candidate plate positions for one menu geometry. Pure so the field's start-aligned
 * candidates can be asserted without a window: the popup itself cannot be measured in
 * a Robolectric test.
 *
 * [MenuGeometry.Touch] keeps the plate at the press point, flipping it to the other
 * side of the finger when it would leave the window. [MenuGeometry.Field] starts the
 * plate at the field's own start edge and opens below it, so an option's text sits in
 * the column the field's value uses; the field's own width is applied by the shell.
 */
internal fun menuAnchorCandidates(
    geometry: MenuGeometry,
    anchorBounds: IntRect,
    windowSize: IntSize,
    menuSize: IntSize,
    layoutDirection: LayoutDirection,
    tap: IntOffset,
    inset: Int,
): MenuAnchorCandidates {
    val ltr = layoutDirection == LayoutDirection.Ltr
    val x = when (geometry) {
        MenuGeometry.Touch -> listOf(
            anchorBounds.left + tap.x,
            anchorBounds.left + tap.x - menuSize.width,
        )

        MenuGeometry.Field -> {
            val start = if (ltr) anchorBounds.left else anchorBounds.right - menuSize.width
            listOf(
                start,
                // The window margin keeps a plate flush with the field's edge inside
                // the window even when the field itself is inset asymmetrically.
                if (ltr) windowSize.width - menuSize.width else 0,
            )
        }
    }
    val y = when (geometry) {
        MenuGeometry.Touch -> listOf(
            anchorBounds.top + tap.y - inset,
            anchorBounds.top + tap.y - menuSize.height + inset,
        )

        MenuGeometry.Field -> listOf(
            anchorBounds.bottom - inset,
            anchorBounds.top - menuSize.height + inset,
        )
    }
    return MenuAnchorCandidates(x, y)
}

/** Candidate positions of a menu plate, in window pixels. */
internal class MenuAnchorCandidates(val x: List<Int>, val y: List<Int>)

private fun List<Int>.toIntList() = intListOf(*toIntArray())

/**
 * The popup every menu in the app is painted in: Material's popup plus the app's
 * scrolling, scrollbar, window clamp and shadow inset. Shared by the touch-anchored
 * menus and the cascading submenu, so both behave the same.
 *
 * [width] pins the plate to a field's width (the M3 exposed-dropdown geometry, in
 * which the rows stretch to the field); null lets the content decide. It applies to
 * [MenuGeometry.Field] popups only — a touch menu sizes to its content.
 */
@Composable
private fun MenuPopupShell(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    popupPositionProvider: DropdownMenuPopupPositionProvider,
    modifier: Modifier = Modifier,
    width: Dp? = null,
    properties: PopupProperties = MenuDefaults.DefaultMenuProperties,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scrollState = rememberScrollState()
    val scrollIndicatorState = scrollState.scrollIndicatorState
    val scrollbarModifier = if (scrollIndicatorState != null) {
        Modifier.nonInteractiveScrollbar(scrollIndicatorState, Orientation.Vertical)
    } else {
        Modifier
    }
    val density = LocalDensity.current
    // A window-tall plate loses its elevation at both edges and can sit under the
    // system bars; M3 keeps a vertical menu margin around it (48dp) instead. The
    // clamp is why the plate scrolls rather than running off the window. An unknown
    // window (preview, uninspected composition) imposes no cap.
    //
    // Known limit: this reads the hosting window's metrics, while Material validates
    // the plate's position against the frame of the window the popup is attached to.
    // The two agree on an activity; for a menu hosted inside a dialog the clamp is the
    // larger of the two, so a list long enough to fill the dialog would be positioned
    // by Material inside the dialog's frame. No menu is that long today.
    val windowHeight = LocalWindowInfo.current.containerSize.height
    val maxPlateHeight = with(density) {
        if (windowHeight <= 0) {
            Dp.Unspecified
        } else {
            (windowHeight.toDp() - MenuWindowMargin * 2).coerceAtLeast(MenuMinPlateHeight)
        }
    }
    LaunchedEffect(expanded) {
        if (expanded) scrollState.scrollTo(0)
    }
    DropdownMenuPopup(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        popupPositionProvider = popupPositionProvider,
        properties = properties,
        // DropdownMenuPopup is the custom foundation and, unlike DropdownMenu, does
        // not scroll its content. Without this a long persona/option list is clipped
        // and the lower items are unreachable.
        modifier = modifier
            .then(if (width != null) Modifier.width(width) else Modifier)
            .heightIn(max = maxPlateHeight)
            .then(scrollbarModifier)
            .verticalScroll(scrollState)
            .padding(vertical = MenuShadowInset),
        content = content,
    )
}

/** M3's vertical menu margin: the plate keeps this much air at the window's top and
 *  bottom, so its elevation and scrollbar stay inside the window. */
private val MenuWindowMargin = 48.dp

/** Smallest plate a menu is allowed to claim in a window shorter than two margins. */
private val MenuMinPlateHeight = 96.dp

@Composable
fun AppMenuPlate(
    modifier: Modifier = Modifier,
    vibrant: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    AppMenuGroup(index = 0, count = 1, label = null, vibrant = vibrant, modifier = modifier) {
        content()
    }
}

@Composable
fun AppMenuActionRow(
    index: Int,
    count: Int,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    destructive: Boolean = false,
    enabled: Boolean = true,
    dragState: RowMenuState? = null,
    dragIndex: Int = index,
    vibrant: Boolean = false,
    contentPadding: PaddingValues? = null,
    submenu: (@Composable (MenuSubmenuScope) -> Unit)? = null,
) {
    if (submenu != null) {
        AppMenuSubmenuRow(
            index = index,
            count = count,
            label = label,
            leadingIcon = leadingIcon,
            destructive = destructive,
            enabled = enabled,
            dragState = dragState,
            dragIndex = dragIndex,
            vibrant = vibrant,
            contentPadding = contentPadding,
            submenu = submenu,
            modifier = modifier,
        )
        return
    }
    AppMenuActionRowContent(
        index = index,
        count = count,
        label = label,
        onClick = onClick,
        modifier = modifier,
        leadingIcon = leadingIcon,
        destructive = destructive,
        enabled = enabled,
        dragState = dragState,
        dragIndex = dragIndex,
        vibrant = vibrant,
        contentPadding = contentPadding,
        trailingContent = null,
    )
}

@Composable
private fun AppMenuActionRowContent(
    index: Int,
    count: Int,
    label: String,
    onClick: () -> Unit,
    leadingIcon: ImageVector?,
    destructive: Boolean,
    enabled: Boolean,
    dragState: RowMenuState?,
    dragIndex: Int,
    vibrant: Boolean,
    contentPadding: PaddingValues?,
    trailingContent: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier,
    /** False for a row a drag must not resolve to (a submenu row). */
    dragEnabled: Boolean = true,
) {
    val destructiveColor = MaterialTheme.colorScheme.error
    val shape = appMenuItemShapes(index, count).shape
    DropdownMenuItem(
        onClick = onClick,
        text = { Text(label) },
        shape = shape,
        colors = when {
            vibrant && destructive -> MenuDefaults.itemVibrantColors(
                textColor = destructiveColor,
                leadingIconColor = destructiveColor
            )

            vibrant -> MenuDefaults.itemVibrantColors()
            destructive -> MenuDefaults.itemColors(
                textColor = destructiveColor,
                leadingIconColor = destructiveColor
            )

            else -> MenuDefaults.itemColors()
        },
        leadingIcon = leadingIcon?.let { icon ->
            {
                Icon(
                    icon,
                    contentDescription = null,
                    modifier = Modifier.size(MenuDefaults.LeadingIconSize),
                )
            }
        },
        trailingContent = trailingContent,
        enabled = enabled,
        contentPadding = contentPadding ?: MenuDefaults.DropdownMenuItemContentPadding,
        interactionSource = rememberMenuDragInteraction(dragState, dragIndex),
        modifier = modifier.menuDragTarget(dragState, dragIndex, enabled && dragEnabled),
    )
}

/**
 * A row that opens a second-level menu instead of firing: the trailing chevron names
 * the child, and the child opens on click. Hover is deliberately not a trigger — a
 * pointer that merely crosses the row would otherwise spawn a popup on desktop, and
 * TalkBack has no hover at all.
 */
@Composable
private fun AppMenuSubmenuRow(
    index: Int,
    count: Int,
    label: String,
    leadingIcon: ImageVector?,
    destructive: Boolean,
    enabled: Boolean,
    dragState: RowMenuState?,
    dragIndex: Int,
    vibrant: Boolean,
    contentPadding: PaddingValues?,
    submenu: @Composable (MenuSubmenuScope) -> Unit,
    modifier: Modifier = Modifier,
) {
    val childState = remember { RowMenuState() }
    Box {
        AppMenuActionRowContent(
            index = index,
            count = count,
            label = label,
            onClick = { childState.openAtLastPress() },
            modifier = modifier,
            leadingIcon = leadingIcon,
            destructive = destructive,
            enabled = enabled,
            dragState = dragState,
            dragIndex = dragIndex,
            vibrant = vibrant,
            contentPadding = contentPadding,
            trailingContent = {
                Icon(
                    ImageVector.vectorResource(R.drawable.chevron_right),
                    contentDescription = stringResource(R.string.cd_opens_submenu),
                    modifier = Modifier.size(MenuDefaults.TrailingIconSize),
                )
            },
            // A drag release cannot open a child (the finger is the parent popup's,
            // and the child would be disposed with it), so this row is not a drag
            // target: no hover band, no tick, and a release over it cancels.
            dragEnabled = false,
        )
        val positioned = MenuDefaults.rememberDropdownMenuPopupPositionProvider(MenuAnchorPosition.End)
        MenuPopupShell(
            expanded = childState.expanded,
            onDismissRequest = { childState.close() },
            popupPositionProvider = positioned,
            // A nested popup validates its candidates against the frame of the view it
            // is hosted in — the parent plate's window — which can push the child out
            // of place. Unclipped, Material measures the display instead.
            properties = PopupProperties(focusable = true, clippingEnabled = false),
        ) {
            submenu(
                MenuSubmenuScope(
                    menuState = childState,
                    onDismissRequest = { childState.close() },
                )
            )
        }
    }
}

@Composable
fun AppMenuChoiceRow(
    index: Int,
    count: Int,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    supportingText: String? = null,
    dragState: RowMenuState? = null,
    dragIndex: Int = index,
    vibrant: Boolean = false,
    contentPadding: PaddingValues? = null,
    /** Puts the check at the row's end instead of its start: a field plate keeps every
     *  label on the field's text column, so the leading slot is not reserved there. */
    checkAtEnd: Boolean = false,
) {
    SelectableDropdownMenuItem(
        selected = selected,
        onClick = onClick,
        text = { Text(label) },
        shapes = appMenuItemShapes(index, count),
        colors = if (vibrant) MenuDefaults.selectableItemVibrantColors() else MenuDefaults.selectableItemColors(),
        interactionSource = rememberMenuDragInteraction(dragState, dragIndex),
        modifier = modifier.menuDragTarget(dragState, dragIndex, enabled = true),
        supportingText = supportingText?.let { text -> { Text(text) } },
        contentPadding = contentPadding ?: MenuDefaults.DropdownMenuSelectableItemContentPadding,
        // A leading check owns the leading slot on the selected row, so that slot is
        // reserved on every row: an empty leading icon keeps the labels in one column
        // instead of shifting the selected label right by an icon width.
        leadingIcon = if (checkAtEnd) null else ({}),
        selectedLeadingIcon = if (!checkAtEnd && selected) {
            { AppMenuCheckIcon() }
        } else {
            null
        },
        trailingContent = if (checkAtEnd && selected) {
            { AppMenuCheckIcon() }
        } else {
            null
        },
    )
}

@Composable
private fun AppMenuCheckIcon() {
    Icon(
        ImageVector.vectorResource(R.drawable.check),
        contentDescription = null,
        modifier = Modifier.size(MenuDefaults.LeadingIconSize),
    )
}

@Composable
private fun MenuActionRows(
    actions: ImmutableList<MenuAction>,
    onDismissRequest: () -> Unit,
    dragBase: Int = 0,
    dragState: RowMenuState? = null,
    vibrant: Boolean = false,
    contentPadding: PaddingValues? = null,
) {
    actions.forEachIndexed { index, action ->
        AppMenuActionRow(
            index = index,
            count = actions.size,
            label = action.label,
            onClick = {
                onDismissRequest()
                action.onClick()
            },
            modifier = action.tag?.let { tag -> Modifier.testTag(tag) } ?: Modifier,
            leadingIcon = action.leadingIcon,
            destructive = action.destructive,
            enabled = action.enabled,
            dragState = dragState,
            dragIndex = dragBase + index,
            vibrant = vibrant,
            contentPadding = contentPadding,
            submenu = action.submenu,
        )
    }
}

@Composable
private fun <T> MenuOptionRows(
    options: ImmutableList<MenuOption<T>>,
    selectedIndex: Int,
    onPick: (T) -> Unit,
    onDismissRequest: () -> Unit,
    itemTag: ((T) -> String)? = null,
    dragState: RowMenuState? = null,
    vibrant: Boolean = false,
    contentPadding: PaddingValues? = null,
    checkAtEnd: Boolean = false,
) {
    options.forEachIndexed { index, option ->
        AppMenuChoiceRow(
            index = index,
            count = options.size,
            label = option.label,
            selected = index == selectedIndex,
            onClick = {
                onDismissRequest()
                onPick(option.key)
            },
            modifier = itemTag?.let { tag -> Modifier.testTag(tag(option.key)) } ?: Modifier,
            supportingText = option.supportingText,
            dragState = dragState,
            dragIndex = index,
            vibrant = vibrant,
            contentPadding = contentPadding,
            checkAtEnd = checkAtEnd,
        )
    }
}

