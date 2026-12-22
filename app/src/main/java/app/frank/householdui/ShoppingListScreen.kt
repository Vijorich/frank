package app.frank.householdui

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import app.frank.ui.AppIconButton
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.frank.App
import app.frank.R
import app.frank.household.HouseholdRepository
import app.frank.household.Product
import app.frank.household.ShoppingItem
import app.frank.ui.AppActionsMenu
import app.frank.ui.AppButton
import app.frank.ui.AppFab
import app.frank.ui.AppFilledTonalButton
import app.frank.ui.AppTextButton
import app.frank.ui.AppTextField
import app.frank.ui.AnimatedValueText
import app.frank.ui.ConfirmDialog
import app.frank.ui.contentColumn
import app.frank.ui.Dimens
import app.frank.ui.EmptyState
import app.frank.ui.ExpressiveListItem
import app.frank.ui.FlatTrack
import app.frank.ui.FrankTextStyles
import app.frank.ui.HeroPanel
import app.frank.ui.LocalReducedMotion
import app.frank.ui.MenuAction
import app.frank.ui.QuantityUnitFields
import app.frank.ui.RowMenuState
import app.frank.ui.SectionHeader
import app.frank.ui.animatedListItem
import app.frank.ui.pressPosition
import app.frank.ui.rememberDragReleaseSettle
import app.frank.ui.rememberEffectSnackbarHost
import app.frank.ui.rememberEntryPulse
import app.frank.ui.rememberFabExpandState
import app.frank.ui.stackedListItemPosition
import app.frank.ui.uiLocale
import app.frank.ui.VerticalDisclosure
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class ShoppingListScreenDeps(
    val householdRepo: HouseholdRepository,
) {
    companion object {
        fun fromGraph() = ShoppingListScreenDeps(App.graph.householdRepo)
    }
}

private object ShoppingListTokens {
    /** Gap between stacked rows; also part of the drag pitch. */
    val rowGap = Dimens.stackedListGap
    val DragHandleTouch = Dimens.touchTarget
}

/**
 * Drag-reorder state held in the composition while a row is being dragged:
 * the locally reordered list under the finger and the row pitch (height + gap)
 * used for crossing thresholds — both change only at gesture start/end and
 * threshold crossings. The dragged row's per-frame visual offset lives in a
 * separate float state read only inside the row's `graphicsLayer`, so drag
 * deltas invalidate the draw phase alone instead of recomposing the pane.
 */
private data class ShoppingDragState(
    val order: List<ShoppingItem>,
    val draggedId: String,
    val pitchPx: Float,
)

/** Shopping-list pane of the Home tab: hero, drag-reorderable rows and the add dialog. */
@Composable
fun ShoppingListPane(
    modifier: Modifier = Modifier,
    deps: ShoppingListScreenDeps = ShoppingListScreenDeps.fromGraph(),
    vm: ShoppingListViewModel = viewModel(initializer = { ShoppingListViewModel(deps) }),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val active = state.active
    val purchased = state.purchased
    val products = state.products
    // O(1) per-row product lookup: products grows unboundedly (one per distinct name
    // ever added); a firstOrNull scan per row per recomposition is O(items x products).
    val productsById = remember(products) { products.associateBy { it.id } }
    val adding = state.adding
    val editing = state.editing
    val mergeHint = state.mergeHint
    var confirmClearPurchased by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val density = LocalDensity.current

    var dragState by remember { mutableStateOf<ShoppingDragState?>(null) }
    // Written from onDragDelta, read only inside the dragged row's
    // Modifier.graphicsLayer (draw phase) — never in this composition. The
    // release settle writes the same value, so a drag that interrupts a settle
    // resumes from what is on screen.
    val dragOffsetY = remember { mutableFloatStateOf(0f) }
    val displayActive = dragState?.order ?: active
    // Only the in-place empty -> populated transition rolls the hero count in
    // from zero; remounting the screen with existing items starts committed.
    val listEntered = rememberEntryPulse(active.isNotEmpty() || purchased.isNotEmpty())
    // pointerInput launches its coroutine lazily on the first event and keeps
    // that handler instance until its key changes, so a second gesture on the
    // same handle would otherwise run the first gesture's closures; the row keeps
    // the drag callbacks fresh through rememberUpdatedState, and the animator-scale
    // flag is read through a ref.
    val reducedMotion = rememberUpdatedState(LocalReducedMotion.current)
    val dragSettle = rememberDragReleaseSettle()
    var settleJob by remember { mutableStateOf<Job?>(null) }

    val repo = deps.householdRepo
    // The release settle outlives the gesture but is not a prompt: own scope.
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val undoLabel = stringResource(R.string.action_undo)
    val undoFailedMsg = stringResource(R.string.household_undo_failed)
    val mergeFailedMsg = stringResource(R.string.merge_failed)
    val itemRemovedMsg = stringResource(R.string.shopping_item_removed_snack)

    // The VM performs the mutations; the screen only hosts the undo affordances.
    val snackbar = rememberEffectSnackbarHost(vm.effects, vm) { effect ->
        when (effect) {
            is ClearedPurchased -> offerJournalUndo(
                this,
                repo,
                effect.marks,
                clearPurchasedMessage(context, effect.removed),
                undoLabel,
                undoFailedMsg,
                destructive = true,
            )

            is ItemRemoved -> offerJournalUndo(
                this,
                repo,
                effect.marks,
                itemRemovedMsg,
                undoLabel,
                undoFailedMsg,
                destructive = true,
            )
        }
    }

    val fab = rememberFabExpandState()
    Scaffold(
        modifier = modifier.nestedScroll(fab.nestedScrollConnection),
        // Already inside the host screen Scaffold's padded content (HouseholdScreens.kt):
        // consuming bars again would double-inset the pane.
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbar.host) },
        floatingActionButton = {
            AppFab(
                label = stringResource(R.string.shopping_add),
                icon = ImageVector.vectorResource(R.drawable.add),
                onClick = { vm.setAdding(true) },
                state = fab,
                modifier = Modifier.testTag("shoppingAddButton"),
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier
                    .contentColumn(list = true)
                    .fillMaxSize()
                    .consumeWindowInsets(padding),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(ShoppingListTokens.rowGap),
                contentPadding = PaddingValues(
                    top = padding.calculateTopPadding(),
                    bottom = Dimens.scrollFabClearance + padding.calculateBottomPadding(),
                ),
            ) {
                if (active.isEmpty() && purchased.isEmpty()) {
                    item(key = "shopping_empty", contentType = "empty") {
                        EmptyState(
                            title = stringResource(R.string.shopping_empty),
                            icon = ImageVector.vectorResource(R.drawable.shopping_cart),
                            description = stringResource(R.string.shopping_empty_desc),
                            modifier = animatedListItem(),
                        )
                    }
                } else {
                    item(key = "shopping_hero", contentType = "hero") {
                        ShoppingHeroPanel(
                            activeCount = active.size,
                            purchasedCount = purchased.size,
                            enterCountFromZero = listEntered,
                            modifier = animatedListItem(),
                        )
                    }
                    if (displayActive.isNotEmpty()) {
                        item(key = "active_header", contentType = "header") {
                            // The list's 2dp item seam adds to the header's own gap:
                            // shrink it so the section reads 8dp below the title (DESIGN.md §4.5).
                            Box(animatedListItem()) {
                                SectionHeader(
                                    stringResource(R.string.shopping_section_to_buy),
                                    contentGap = Dimens.sectionHeaderGap - Dimens.stackedListGap,
                                    topSpacing = Dimens.space20,
                                )
                            }
                        }
                        itemsIndexed(
                            displayActive,
                            key = { _, it -> it.id },
                            contentType = { _, _ -> "shopping-row" },
                        ) { index, item ->
                            val product = productsById[item.productId]
                            val draggingThisRow = dragState?.draggedId == item.id
                            ShoppingTodoRow(
                                index = index,
                                count = displayActive.size,
                                item = item,
                                product = product,
                                dragging = draggingThisRow,
                                dragOffsetProvider = { dragOffsetY.floatValue },
                                modifier = animatedListItem(placement = !draggingThisRow)
                                    .padding(horizontal = Dimens.space16)
                                    .zIndex(if (draggingThisRow) 1f else 0f),
                                onDragStart = {
                                    // A settle still running on THIS row: keep its
                                    // displayed offset and continue from there. A new
                                    // gesture on ANOTHER row — a second pointer's long
                                    // press can land mid-drag or mid-settle — becomes
                                    // the drag owner: the previous row's residual offset
                                    // and ownership are dropped, and its pending order is
                                    // carried into the new drag so the rows on screen do
                                    // not snap back.
                                    settleJob?.cancel()
                                    settleJob = null
                                    if (dragState?.draggedId != item.id) {
                                        val info = listState.layoutInfo.visibleItemsInfo
                                            .firstOrNull { it.key == item.id }
                                        val sizePx = info?.size?.toFloat()
                                            ?: with(density) { Dimens.listItemTwoLineMinHeight.toPx() }
                                        val next = info?.let { row ->
                                            listState.layoutInfo.visibleItemsInfo
                                                .firstOrNull { it.index == row.index + 1 }
                                        }
                                        val gapPx = if (info != null && next != null) {
                                            (next.offset - (info.offset + info.size)).toFloat()
                                        } else {
                                            with(density) { ShoppingListTokens.rowGap.toPx() }
                                        }
                                        dragState = ShoppingDragState(
                                            // Read the live order: superseding mid-drag
                                            // uses the previous owner's current order even
                                            // before the next recomposition lands.
                                            order = dragState?.order ?: active,
                                            draggedId = item.id,
                                            pitchPx = sizePx + gapPx,
                                        )
                                        dragOffsetY.floatValue = 0f
                                    }
                                },
                                onDragDelta = { deltaY ->
                                    // Only the drag owner's gesture moves the order; a
                                    // superseded row's pointer is ignored.
                                    val current = dragState?.takeIf { it.draggedId == item.id }
                                        ?: return@ShoppingTodoRow
                                    var offset = dragOffsetY.floatValue + deltaY
                                    val from =
                                        current.order.indexOfFirst { it.id == current.draggedId }
                                    val target = (from + (offset / current.pitchPx).roundToInt())
                                        .coerceIn(0, current.order.size - 1)
                                    if (target != from) {
                                        val order = current.order.toMutableList()
                                            .apply { add(target, removeAt(from)) }
                                        offset -= (target - from) * current.pitchPx
                                        dragState = current.copy(order = order)
                                    }
                                    dragOffsetY.floatValue = offset
                                },
                                onDragEnd = {
                                    val s = dragState?.takeIf { it.draggedId == item.id }
                                        ?: return@ShoppingTodoRow
                                    settleJob?.cancel()
                                    // The list order is truth the moment the finger
                                    // lifts; only the residual visual offset settles.
                                    if (s.order.map { it.id } != active.map { it.id }) {
                                        vm.reorder(s.order.map { it.id })
                                    }
                                    val residual = dragOffsetY.floatValue
                                    if (reducedMotion.value || residual == 0f) {
                                        dragOffsetY.floatValue = 0f
                                        dragState = null
                                    } else {
                                        settleJob = scope.launch {
                                            dragSettle.animate(residual, 0f) { v ->
                                                dragOffsetY.floatValue = v
                                            }
                                            dragOffsetY.floatValue = 0f
                                            dragState = null
                                            settleJob = null
                                        }
                                    }
                                },
                                // A cancelled gesture (pointer taken over, row recycled)
                                // is not a lift: drop that row's pending order change
                                // and offset without committing a reorder. A superseded
                                // row's cancel leaves the new owner's drag untouched.
                                onDragCancel = {
                                    if (dragState?.draggedId == item.id) {
                                        settleJob?.cancel()
                                        settleJob = null
                                        dragOffsetY.floatValue = 0f
                                        dragState = null
                                    }
                                },
                                onTogglePurchased = { checked ->
                                    vm.togglePurchased(
                                        item,
                                        checked
                                    )
                                },
                                onEdit = { vm.editItem(ShoppingItemEdit(item, product)) },
                                onDelete = { vm.removeItem(item) },
                                onMoveUp = if (index > 0) {
                                    {
                                        val ids = displayActive.map { it.id }.toMutableList()
                                        ids.add(index - 1, ids.removeAt(index))
                                        vm.reorder(ids)
                                    }
                                } else {
                                    null
                                },
                                onMoveDown = if (index < displayActive.lastIndex) {
                                    {
                                        val ids = displayActive.map { it.id }.toMutableList()
                                        ids.add(index + 1, ids.removeAt(index))
                                        vm.reorder(ids)
                                    }
                                } else {
                                    null
                                },
                            )
                        }
                    }
                    if (purchased.isNotEmpty()) {
                        item(key = "purchased_header", contentType = "header") {
                            // The bought section's header settles with its rows
                            // (DESIGN.md §3.5 "Keyed list rows").
                            Row(
                                animatedListItem().fillMaxWidth(),
                                verticalAlignment = Alignment.Bottom,
                            ) {
                                // weight needs a direct Row child: SectionHeader
                                // applies its modifier to the inner Text, and a long
                                // header would otherwise measure the button at ~0
                                // width (clipped/untappable at large font scales).
                                Box(Modifier.weight(1f)) {
                                    SectionHeader(
                                        stringResource(
                                            R.string.shopping_purchased_header,
                                            purchased.size
                                        ),
                                        contentGap = Dimens.sectionHeaderGap - Dimens.stackedListGap,
                                        topSpacing = Dimens.space20,
                                    )
                                }
                                AppTextButton(
                                    onClick = { confirmClearPurchased = true },
                                    destructive = true,
                                    modifier = Modifier
                                        .padding(
                                            start = Dimens.space8,
                                            end = Dimens.space16,
                                            bottom = Dimens.space4
                                        )
                                        .testTag("shoppingClearPurchased"),
                                ) { Text(stringResource(R.string.shopping_clear_purchased)) }
                            }
                        }
                        itemsIndexed(
                            purchased,
                            key = { _, it -> it.id },
                            contentType = { _, _ -> "shopping-row" }) { index, item ->
                            val product = productsById[item.productId]
                            PurchasedRow(
                                index = index,
                                count = purchased.size,
                                item = item,
                                product = product,
                                onTogglePurchased = { checked ->
                                    vm.togglePurchased(
                                        item,
                                        checked
                                    )
                                },
                                onEdit = { vm.editItem(ShoppingItemEdit(item, product)) },
                                onDelete = { vm.removeItem(item) },
                                modifier = animatedListItem()
                                    .padding(horizontal = Dimens.space16),
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirmClearPurchased) {
        ConfirmDialog(
            title = stringResource(R.string.shopping_clear_purchased),
            text = pluralStringResource(
                R.plurals.shopping_clear_purchased_confirm,
                purchased.size,
                purchased.size,
            ),
            confirmLabel = stringResource(R.string.shopping_clear_purchased),
            confirmTag = "shoppingClearPurchasedConfirm",
            onConfirm = {
                confirmClearPurchased = false
                vm.clearPurchased()
            },
            onDismiss = { confirmClearPurchased = false },
        )
    }

    editing?.let { (item, product) ->
        QuantityEditDialog(
            initialQuantity = item.quantity,
            initialUnit = item.unit ?: product?.defaultUnit,
            onConfirm = { quantity, unit -> vm.updateQuantity(item, quantity, unit) },
            onDismiss = { vm.editItem(null) },
            onDelete = {
                vm.removeItem(item)
                vm.editItem(null)
            },
        )
    }

    if (adding) {
        ShoppingItemAddDialog(
            onConfirm = { name, quantity, unit ->
                vm.addItem(name, quantity, unit)
            },
            onDismiss = { vm.setAdding(false) },
        )
    }

    mergeHint?.let { (created, looksLike) ->
        MergeHintDialog(
            createdName = created.name,
            looksLikeName = looksLike.name,
            onMerge = {
                // The dialog stays open on a no-op merge; say why instead of dismissing.
                if (!vm.mergeProducts(created, looksLike)) snackbar.show(mergeFailedMsg, replace = true)
            },
            onKeep = vm::dismissMergeHint,
        )
    }
}

@Composable
internal fun ShoppingTodoRow(
    index: Int,
    count: Int,
    item: ShoppingItem,
    product: Product?,
    dragging: Boolean,
    dragOffsetProvider: () -> Float,
    onDragStart: () -> Unit,
    onDragDelta: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onTogglePurchased: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    interactionSource: MutableInteractionSource? = null,
    onDragCancel: () -> Unit = onDragEnd,
    onMoveUp: (() -> Unit)? = null,
    onMoveDown: (() -> Unit)? = null,
) {
    val productName = product?.name ?: stringResource(R.string.shopping_product_unavailable)
    val quantity = quantityUnitText(item, product)
    // The reason is the row's meta line and the quantity its supporting line: one
    // truncated string could only ever show the first of the two.
    val reason = item.reason?.takeIf { it.isNotBlank() }
    val reorderLabel = stringResource(R.string.shopping_reorder)
    val toggleLabel = stringResource(R.string.shopping_toggle_purchased, productName)
    val editLabel = stringResource(R.string.action_edit)
    val deleteLabel = stringResource(R.string.action_delete)
    val moreLabel = stringResource(R.string.cd_more)
    val menuState = remember { RowMenuState() }
    // M3's dragged state: while this row is lifted it is the drag source, so the
    // component takes its dragged shape, Level-4 lift and reorder-list colors.
    // `dragging` stays true through the settle, so the row does not drop back
    // before it has come to rest. The emission itself is declared after the row
    // (see below): the row's interaction collector must subscribe first.
    val interaction = interactionSource ?: remember { MutableInteractionSource() }
    val dragInteraction = remember { mutableStateOf<DragInteraction.Start?>(null) }
    val moveUpLabel = stringResource(R.string.cd_move_up)
    val moveDownLabel = stringResource(R.string.cd_move_down)
    // pointerInput launches its coroutine lazily on the first event and keeps that
    // handler instance until its key changes, so the drag callbacks read the latest
    // instances through refs: a stale start/end closure would base the reorder on an
    // old active list.
    val currentOnDragStart by rememberUpdatedState(onDragStart)
    val currentOnDragDelta by rememberUpdatedState(onDragDelta)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    val currentOnDragCancel by rememberUpdatedState(onDragCancel)
    // The 48dp touch box owns the gesture and semantics; the glyph inside stays at
    // the standard 24dp trailing size (same anatomy as the adjacent overflow).
    val dragHandleModifier = Modifier
        .size(ShoppingListTokens.DragHandleTouch)
        .testTag("shopping-drag-${item.id}")
        .pointerInput(item.id) {
            detectDragGesturesAfterLongPress(
                onDragStart = { _ -> currentOnDragStart() },
                onDrag = { change, dragAmount ->
                    change.consume()
                    currentOnDragDelta(dragAmount.y)
                },
                onDragEnd = { currentOnDragEnd() },
                onDragCancel = { currentOnDragCancel() },
            )
        }
        // The handle owns its press so the row's clickable never sees it: without
        // consuming the down, the row's combinedClickable also runs its long-press
        // and opens the action menu mid-drag. The drag detector above awaits the
        // down with requireUnconsumed = false, so it still starts normally.
        .pointerInput(item.id) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false).consume()
            }
        }
        // Touch drag is invisible to TalkBack: expose the same reorder as custom
        // actions on the handle, hidden at the list edges where the move is a no-op.
        .semantics {
            customActions = buildList {
                if (onMoveUp != null) {
                    add(CustomAccessibilityAction(moveUpLabel) { onMoveUp(); true })
                }
                if (onMoveDown != null) {
                    add(CustomAccessibilityAction(moveDownLabel) { onMoveDown(); true })
                }
            }
        }

    // The row and its popup share this unpadded anchor: the menu positions itself
    // from the anchor's window bounds plus the press offset in row-local coordinates,
    // so the popup's parent must be the row box itself. In a LazyColumn item the
    // popup would otherwise anchor to the lazy list instead and open near the top.
    Box(modifier = modifier) {
        Box(Modifier.fillMaxWidth()) {
            ExpressiveListItem(
                headline = productName,
                overlineText = reason,
                supportingText = quantity,
                selectionRole = Role.Checkbox,
                // The M3 multi-select anatomy: the component owns the display-only leading
                // checkbox, the row owns the toggle, and the row's click label keeps the
                // action named for TalkBack.
                selectionControlTag = "shopping-check-${item.id}",
                interactionSource = interaction,
                trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // One overflow owns the row's Edit + Delete, same as every other
                        // list row; the grip beside it is the reorder control, not an action.
                        AppIconButton(
                            onClick = { menuState.openAtLastPress() },
                            modifier = Modifier
                                .pressPosition(menuState)
                                .testTag("shopping-menu-${item.id}"),
                        ) {
                            Icon(
                                ImageVector.vectorResource(R.drawable.more_vert),
                                contentDescription = moreLabel,
                            )
                        }
                        Box(
                            modifier = dragHandleModifier,
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                ImageVector.vectorResource(R.drawable.drag_handle),
                                contentDescription = reorderLabel,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(Dimens.iconMedium),
                            )
                        }
                    }
                },
                onClick = { onTogglePurchased(true) },
                onClickLabel = toggleLabel,
                onLongClickLabel = moreLabel,
                menuState = menuState,
                position = stackedListItemPosition(index, count),
                modifier = Modifier
                    .graphicsLayer {
                        // Offset read deferred to the draw phase: only the dragged row
                        // (the one that calls the provider) invalidates on drag deltas.
                        if (dragging) {
                            translationY = dragOffsetProvider()
                        }
                    }
                    .testTag("shopping-row-${item.id}"),
            )
            AppActionsMenu(
                expanded = menuState.expanded,
                onDismissRequest = { menuState.close() },
                offset = menuState.offset,
                dragState = menuState,
                actions = listOf(
                    MenuAction(editLabel, tag = "shopping-edit-${item.id}") { onEdit() },
                    MenuAction(deleteLabel, destructive = true) { onDelete() },
                ).toImmutableList(),
            )
        }
    }
    // Declared after the row on purpose: effects launch in composition order and
    // MutableInteractionSource does not replay, so the row's collector must start
    // before a Start emitted on first composition could be seen.
    LaunchedEffect(dragging) {
        if (dragging) {
            val start = DragInteraction.Start()
            dragInteraction.value = start
            interaction.tryEmit(start)
        } else {
            dragInteraction.value?.let { interaction.tryEmit(DragInteraction.Stop(it)) }
            dragInteraction.value = null
        }
    }
}

@Composable
internal fun PurchasedRow(
    index: Int,
    count: Int,
    item: ShoppingItem,
    product: Product?,
    onTogglePurchased: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val productName = product?.name ?: stringResource(R.string.shopping_product_unavailable)
    val quantity = quantityUnitText(item, product)
    val reason = item.reason?.takeIf { it.isNotBlank() }
    val toggleLabel = stringResource(R.string.shopping_toggle_not_purchased, productName)
    val editLabel = stringResource(R.string.action_edit)
    val deleteLabel = stringResource(R.string.action_delete)
    val moreLabel = stringResource(R.string.cd_more)
    val menuState = remember { RowMenuState() }
    // Same unpadded anchor as the todo rows: the popup positions from the row's
    // own window bounds plus the row-local press offset.
    Box(modifier = modifier) {
        Box(Modifier.fillMaxWidth()) {
            ExpressiveListItem(
                headline = productName,
                headlineTextDecoration = TextDecoration.LineThrough,
                overlineText = reason,
                supportingText = quantity,
                selected = true,
                selectionRole = Role.Checkbox,
                // Display-only, same anatomy as the todo rows: the whole row toggles back.
                selectionControlTag = "shopping-check-${item.id}",
                trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // Same single-overflow treatment as the todo rows; the stand-in
                        // box keeps the columns aligned with the drag grip above.
                        AppIconButton(
                            onClick = { menuState.openAtLastPress() },
                            modifier = Modifier
                                .pressPosition(menuState)
                                .testTag("shopping-menu-${item.id}"),
                        ) {
                            Icon(
                                ImageVector.vectorResource(R.drawable.more_vert),
                                contentDescription = moreLabel,
                            )
                        }
                        // Invisible stand-in for the drag handle's footprint so purchased-row
                        // texts line up with the todo rows above (no arithmetic spacers).
                        Box(Modifier.size(ShoppingListTokens.DragHandleTouch))
                    }
                },
                onClick = { onTogglePurchased(false) },
                onClickLabel = toggleLabel,
                onLongClickLabel = moreLabel,
                menuState = menuState,
                position = stackedListItemPosition(index, count),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("shopping-row-${item.id}"),
            )
            AppActionsMenu(
                expanded = menuState.expanded,
                onDismissRequest = { menuState.close() },
                offset = menuState.offset,
                dragState = menuState,
                actions = listOf(
                    MenuAction(editLabel, tag = "shopping-edit-${item.id}") { onEdit() },
                    MenuAction(deleteLabel, destructive = true) { onDelete() },
                ).toImmutableList(),
            )
        }
    }
}

/** Non-composable on purpose: resolves at click time with the live configuration
 *  (compose-lint rejects LocalContext resource queries inside composables). */
private fun clearPurchasedMessage(context: android.content.Context, removed: Int): String =
    context.getString(R.string.shopping_clear_purchased_done, removed)

/** Summary card: how much is left to buy and how far along the trip we are. The
 *  two counts roll their digits when the trip changes and enter from zero on
 *  first appearance (DESIGN.md §3.5 "Value odometer"); the purchased line and
 *  its track unfold together when the first item is checked, and the track
 *  fills from zero instead of spawning at its committed fraction. */
@Composable
private fun ShoppingHeroPanel(
    activeCount: Int,
    purchasedCount: Int,
    modifier: Modifier = Modifier,
    enterCountFromZero: Boolean = false,
) {
    val total = activeCount + purchasedCount
    // The purchased line/track appear when the user checks the first item in
    // place; remounting the screen with already-purchased items stays committed.
    val purchasedEntered = rememberEntryPulse(purchasedCount > 0)
    val zeroCount = pluralStringResource(R.plurals.shopping_hero_to_buy, 0, 0)
    HeroPanel(
        leadingIcon = ImageVector.vectorResource(R.drawable.shopping_cart),
        modifier = modifier
            .padding(top = Dimens.space16)
            .testTag("shoppingHeroPanel"),
    ) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
            AnimatedValueText(
                value = pluralStringResource(R.plurals.shopping_hero_to_buy, activeCount, activeCount),
                style = FrankTextStyles.widgetValue(MaterialTheme.typography),
                modifier = Modifier.testTag("shoppingHeroCount"),
                enterFrom = if (enterCountFromZero) zeroCount else null,
            )
        }
        VerticalDisclosure(visible = purchasedCount > 0) {
            Column {
                CompositionLocalProvider(
                    LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant
                ) {
                    AnimatedValueText(
                        value = stringResource(
                            R.string.shopping_hero_progress,
                            purchasedCount,
                            total,
                        ),
                        style = FrankTextStyles.widgetMeta(MaterialTheme.typography),
                        enterFrom = if (purchasedEntered) {
                            stringResource(R.string.shopping_hero_progress, 0, total)
                        } else {
                            null
                        },
                    )
                }
                if (total > 0) {
                    Spacer(Modifier.height(Dimens.space16))
                    FlatTrack(
                        targetProgress = purchasedCount.toFloat() / total,
                        color = MaterialTheme.colorScheme.primary,
                        isOver = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("shoppingHeroProgress"),
                        enterFromZero = purchasedEntered,
                    )
                }
            }
        }
    }
}

@Composable
private fun ShoppingItemAddDialog(
    onConfirm: (name: String, quantity: Double, unit: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val nameState = rememberSaveable(saver = TextFieldState.Saver) { TextFieldState() }
    val quantityState = rememberSaveable(saver = TextFieldState.Saver) { TextFieldState("1") }
    val unitState = rememberSaveable(saver = TextFieldState.Saver) { TextFieldState() }
    val name = nameState.text.toString()
    val quantity = quantityState.text.toString()
    val parsedQuantity = parseRecipeQuantity(quantity)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.shopping_add)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Dimens.space8),
            ) {
                AppTextField(
                    state = nameState,
                    label = stringResource(R.string.shopping_field_name),
                    singleLine = true,
                    inputTransformation = InputTransformation.maxLengthTrim(HouseholdRepository.MAX_ITEM_NAME_CHARS),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("shoppingNameField"),
                )
                QuantityUnitFields(
                    quantityState = quantityState,
                    unitState = unitState,
                    parsedQuantity = parsedQuantity,
                    quantityTag = "shoppingQuantityField",
                    unitTag = "shoppingUnitField",
                )
            }
        },
        confirmButton = {
            AppButton(
                onClick = {
                    val q = parsedQuantity ?: 1.0
                    onConfirm(name.trim(), q, unitState.text.toString().trim().ifBlank { null })
                },
                enabled = name.isNotBlank() && quantityValid(parsedQuantity, quantity),
                modifier = Modifier.testTag("shoppingAddConfirm"),
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { AppTextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun QuantityEditDialog(
    initialQuantity: Double,
    initialUnit: String?,
    onConfirm: (quantity: Double, unit: String?) -> Unit,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
) {
    val locale = uiLocale()
    val quantityState = rememberSaveable(saver = TextFieldState.Saver) {
        TextFieldState(HouseholdRepository.formatQuantity(initialQuantity, locale))
    }
    val unitState = rememberSaveable(saver = TextFieldState.Saver) {
        TextFieldState(initialUnit ?: "")
    }
    val quantity = quantityState.text.toString()
    val parsedQuantity = parseRecipeQuantity(quantity)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.shopping_edit_quantity)) },
        text = {
            // Scrollable: two fields plus their supporting lines must stay reachable
            // at large font scales (§7).
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Dimens.space8),
            ) {
                QuantityUnitFields(
                    quantityState = quantityState,
                    unitState = unitState,
                    parsedQuantity = parsedQuantity,
                    quantityTag = "shoppingQuantityField",
                    unitTag = "shoppingUnitField",
                )
                AppFilledTonalButton(
                    onClick = onDelete,
                    destructive = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("shoppingDeleteItem"),
                ) { Text(stringResource(R.string.action_delete)) }
            }
        },
        confirmButton = {
            AppButton(
                onClick = {
                    val q = parsedQuantity ?: initialQuantity
                    onConfirm(q, unitState.text.toString().trim().ifBlank { null })
                },
                enabled = quantityValid(parsedQuantity, quantity),
                modifier = Modifier.testTag("shoppingQuantityConfirm"),
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { AppTextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

private fun quantityValid(parsed: Double?, raw: String): Boolean =
    parsed != null || raw.isBlank()
