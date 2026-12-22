package app.frank.householdui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.frank.App
import app.frank.R
import app.frank.household.HouseholdRepository
import app.frank.household.MealSlot
import app.frank.household.MenuPlanSlot
import app.frank.household.MenuPlanSlotStatus
import app.frank.household.MenuSlotOrder
import app.frank.household.NeededIngredient
import app.frank.household.Product
import app.frank.household.Recipe
import app.frank.household.mealType
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.sortedByLoggedAt
import app.frank.settings.LocalDateFormat
import app.frank.ui.AppButton
import app.frank.ui.AppFab
import app.frank.ui.AppFilledTonalButton
import app.frank.ui.AppIconButton
import app.frank.ui.AppTextButton
import app.frank.ui.AppTextField
import app.frank.ui.ConnectedSelector
import app.frank.ui.DateFieldButton
import app.frank.ui.Dimens
import app.frank.ui.DropdownSelector
import app.frank.ui.EmptyState
import app.frank.ui.ExpressiveListItem
import app.frank.ui.ExpressiveTrailingIcon
import app.frank.ui.FlexibleSelector
import app.frank.ui.QuantityUnitFields
import app.frank.ui.RowIndicationShape
import app.frank.ui.SectionHeader
import app.frank.ui.animatedListItem
import app.frank.ui.contentColumn
import app.frank.ui.rememberEffectSnackbarHost
import app.frank.ui.rememberFabExpandState
import app.frank.ui.stackedListItemPosition
import app.frank.ui.uiLocale
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToInt

class MenuPlanScreenDeps(
    val householdRepo: HouseholdRepository,
    val nutritionRepo: NutritionRepository? = null,
    val zone: () -> ZoneId = { ZoneId.systemDefault() },
) {
    companion object {
        fun fromGraph() = MenuPlanScreenDeps(
            App.graph.householdRepo,
            nutritionRepo = App.graph.nutritionRepo,
            zone = { App.graph.nutritionRepo.zone() },
        )
    }
}

private enum class PlanContentKind { RECIPE, PRODUCT }

/**
 * Menu-plan pane: one week of planned meals, grouped by day. Days without an
 * entry remain visible, a meal slot may hold several entries, and the week
 * header moves between weeks. The plan-level stock-up action lives on the
 * hosting app bar; taps arrive via [pendingStockUp] so the preview, result and
 * undo share this pane's snackbar host.
 */
@Composable
fun MenuPlanPane(
    modifier: Modifier = Modifier,
    deps: MenuPlanScreenDeps = MenuPlanScreenDeps.fromGraph(),
    vm: MenuPlanViewModel = viewModel { MenuPlanViewModel(deps) },
    pendingUndo: JournalMarks? = null,
    onPendingUndoShown: () -> Unit = {},
    pendingStockUp: Boolean = false,
    onPendingStockUpShown: () -> Unit = {},
    pendingCopyWeek: Boolean = false,
    onPendingCopyWeekShown: () -> Unit = {},
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val undoMsg = stringResource(R.string.household_undo_snack)
    val undoLabel = stringResource(R.string.action_undo)
    val undoFailedMsg = stringResource(R.string.household_undo_failed)
    val mergeFailedMsg = stringResource(R.string.merge_failed)
    val planTitle = stringResource(R.string.menu_plan_title)
    val slotClearedMsg = stringResource(R.string.menu_plan_slot_cleared_snack)
    val slotCompletedMsg = stringResource(R.string.menu_plan_slot_completed_snack)
    val slotSkippedMsg = stringResource(R.string.menu_plan_slot_skipped_snack)
    val slotReopenedMsg = stringResource(R.string.menu_plan_slot_reopened_snack)
    val context = LocalContext.current

    // §5.7 undo-first: the mutation already happened; the journal window inverts
    // exactly it if the user taps Undo (a logged diary meal goes with it only when
    // this action created that meal).
    val snackbar = rememberEffectSnackbarHost(vm.effects, vm) { effect ->
        when (effect) {
            is SlotCleared ->
                offerJournalUndo(
                    this,
                    deps.householdRepo,
                    effect.marks,
                    slotClearedMsg,
                    undoLabel,
                    undoFailedMsg,
                    destructive = true,
                )

            is SlotCompleted -> {
                val mealId = effect.loggedMealId
                offerJournalUndo(
                    this,
                    deps.householdRepo,
                    effect.marks,
                    slotCompletedMsg,
                    undoLabel,
                    undoFailedMsg,
                    extraUndo = {
                        if (mealId != null) deps.nutritionRepo?.deleteMeal(mealId)
                    },
                )
            }

            is SlotSkipped ->
                offerJournalUndo(
                    this,
                    deps.householdRepo,
                    effect.marks,
                    slotSkippedMsg,
                    undoLabel,
                    undoFailedMsg,
                )

            is SlotReopened ->
                offerJournalUndo(
                    this,
                    deps.householdRepo,
                    effect.marks,
                    slotReopenedMsg,
                    undoLabel,
                    undoFailedMsg,
                )

            is WeekCopied -> {
                val message = context.resources.getQuantityString(
                    R.plurals.menu_plan_week_copied,
                    effect.count,
                    effect.count,
                )
                offerJournalUndo(
                    this,
                    deps.householdRepo,
                    effect.marks,
                    message,
                    undoLabel,
                    undoFailedMsg,
                )
            }
        }
    }

    // A plan made on the recipe detail pops that screen, so its own snackbar host
    // dies with it: the undo is handed to this pane (the destination) instead, and
    // consumed exactly once.
    LaunchedEffect(pendingUndo) {
        val marks = pendingUndo ?: return@LaunchedEffect
        onPendingUndoShown()
        offerJournalUndo(
            snackbar,
            deps.householdRepo,
            marks,
            undoMsg,
            undoLabel,
            undoFailedMsg
        )
    }

    // The app-bar tap is raised as a flag by the hosting screen; consuming it here
    // resets the flag and opens the preview instead of mutating immediately.
    LaunchedEffect(pendingStockUp) {
        if (!pendingStockUp) return@LaunchedEffect
        onPendingStockUpShown()
        vm.openStockUpPreview()
    }

    LaunchedEffect(pendingCopyWeek) {
        if (!pendingCopyWeek) return@LaunchedEffect
        onPendingCopyWeekShown()
        vm.copyWeekToNextWeek()
    }

    // Stock-ups are the other open-ended VM subscription (the app-bar action); it
    // shares this pane's host and lifetime with the effects above.
    LaunchedEffect(vm) {
        vm.stockUps.collect { outcome ->
            val message = stockUpResultMessage(context, outcome)
            val marks = outcome.marks
            if (marks != null) {
                offerJournalUndo(
                    snackbar,
                    deps.householdRepo,
                    marks,
                    message,
                    undoLabel,
                    undoFailedMsg
                )
            } else {
                snackbar.show(message)
            }
        }
    }

    MenuPlanContent(
        state = state,
        snackbarHostState = snackbar.host,
        modifier = modifier,
        onPreviousWeek = vm::previousWeek,
        onNextWeek = vm::nextWeek,
        onCurrentWeek = vm::currentWeek,
        onAddNew = vm::startAdding,
        onDismissAdding = vm::dismissAdding,
        onEditEntry = vm::editSlot,
        onDismissEditing = vm::dismissEditing,
        onAddEntry = vm::addEntry,
        onUpdateEntry = vm::updateEntry,
        onClearEntry = vm::clearEntry,
        onCompleteRequested = vm::completeRequested,
        onLogAndComplete = vm::logAndComplete,
        onMarkOnly = vm::markOnly,
        onSkipEntry = vm::skipEntry,
        onReopenEntry = vm::reopenEntry,
        onDismissCompleting = vm::dismissCompleting,
        onConfirmStockUp = { vm.addMissing(planTitle) },
        onDismissStockUp = vm::dismissStockUpPreview,
        onMergeHint = { created, looksLike ->
            // The dialog stays open on a no-op merge; say why instead of dismissing.
            if (!vm.mergeProducts(created, looksLike)) snackbar.show(mergeFailedMsg, replace = true)
        },
        onDismissMergeHint = vm::dismissMergeHint,
    )
}

@Composable
internal fun MenuPlanContent(
    state: MenuPlanUiState,
    snackbarHostState: SnackbarHostState,
    onPreviousWeek: () -> Unit,
    onNextWeek: () -> Unit,
    onCurrentWeek: () -> Unit,
    onAddNew: () -> Unit,
    onDismissAdding: () -> Unit,
    onEditEntry: (id: String) -> Unit,
    onDismissEditing: () -> Unit,
    onAddEntry: (
        date: String,
        slot: MealSlot,
        recipeId: String?,
        productName: String?,
        quantity: Double,
        unit: String?,
        note: String?,
    ) -> Unit,
    onUpdateEntry: (
        id: String,
        date: String,
        slot: MealSlot,
        recipeId: String?,
        productName: String?,
        quantity: Double,
        unit: String?,
        note: String?,
    ) -> Unit,
    onClearEntry: (id: String) -> Unit,
    onCompleteRequested: (id: String) -> Unit,
    onLogAndComplete: (slotId: String, description: String, portions: Int, note: String?) -> Unit,
    onMarkOnly: (slotId: String) -> Unit,
    onSkipEntry: (id: String) -> Unit,
    onReopenEntry: (id: String) -> Unit,
    onDismissCompleting: () -> Unit,
    onConfirmStockUp: () -> Unit,
    onDismissStockUp: () -> Unit,
    onMergeHint: (created: Product, looksLike: Product) -> Unit,
    onDismissMergeHint: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val recipes = state.recipes
    val products = state.products
    val locale = uiLocale()

    val recipesById = remember(recipes) { recipes.associateBy { it.id } }
    val productsById = remember(products) { products.associateBy { it.id } }
    val rangeStart = state.rangeStart
    val rangeEnd = state.rangeEnd
    val visiblePlan = remember(state.plan, rangeStart, rangeEnd) {
        state.plan
            .filter { it.date in rangeStart..rangeEnd }
            .sortedWith(compareBy({ it.date }, { MenuSlotOrder.indexOf(it.slot) }, { it.position }, { it.id }))
    }
    val byDay = remember(visiblePlan) { visiblePlan.groupBy { it.date } }
    val slotCounts = remember(visiblePlan) {
        visiblePlan.groupingBy { it.date to it.slot }.eachCount()
    }

    val fab = rememberFabExpandState()
    Scaffold(
        modifier = modifier.nestedScroll(fab.nestedScrollConnection),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            AppFab(
                label = stringResource(R.string.menu_plan_add),
                icon = ImageVector.vectorResource(R.drawable.add),
                onClick = onAddNew,
                state = fab,
                modifier = Modifier.testTag("planAddFab"),
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier
                    .contentColumn(list = true)
                    .fillMaxSize()
                    .consumeWindowInsets(padding)
                    .testTag("menuPlanList"),
                contentPadding = PaddingValues(
                    top = padding.calculateTopPadding(),
                    bottom = Dimens.scrollFabClearance + padding.calculateBottomPadding(),
                ),
                verticalArrangement = Arrangement.spacedBy(Dimens.stackedListGap),
            ) {
                item(key = "plan-week-header", contentType = "weekheader") {
                    PlanWeekHeader(
                        state = state,
                        onPreviousWeek = onPreviousWeek,
                        onNextWeek = onNextWeek,
                        onCurrentWeek = onCurrentWeek,
                    )
                }
                val planEmpty = state.plan.isEmpty() && state.days.isNotEmpty()
                if (planEmpty) {
                    // The whole plan is empty: one full empty state replaces the
                    // seven identical per-day "Nothing planned" rows.
                    item(key = "plan-empty-hint", contentType = "empty") {
                        EmptyState(
                            title = stringResource(R.string.menu_plan_empty),
                            icon = ImageVector.vectorResource(R.drawable.calendar_month),
                            description = stringResource(R.string.menu_plan_empty_desc),
                            modifier = Modifier
                                .padding(horizontal = Dimens.space16)
                                .testTag("planEmpty"),
                        )
                    }
                }
                val visibleDays = if (planEmpty) emptyList() else state.days
                visibleDays.forEachIndexed { dayIndex, day ->
                    val date = day.toString()
                    val slots = byDay[date].orEmpty()
                    val isToday = date == state.today
                    item(key = "plan-day-$date", contentType = "dayheader") {
                        SectionHeader(
                            modifier = animatedListItem().testTag("plan-day-$date"),
                            title = if (isToday) {
                                stringResource(
                                    R.string.menu_plan_day_today,
                                    mediumDayLabel(date),
                                    stringResource(R.string.menu_plan_today),
                                )
                            } else {
                                mediumDayLabel(date)
                            },
                            contentGap = Dimens.sectionHeaderGap - Dimens.stackedListGap,
                            topSpacing = if (dayIndex == 0) {
                                Dimens.sectionHeaderTop
                            } else {
                                Dimens.sectionHeaderTop - Dimens.stackedListGap
                            },
                        )
                    }
                    if (slots.isEmpty()) {
                        item(key = "plan-day-empty-$date", contentType = "emptyday") {
                            Text(
                                text = stringResource(R.string.menu_plan_no_entries_day),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .padding(horizontal = Dimens.space16 + Dimens.space8)
                                    .testTag("plan-day-empty-$date"),
                            )
                        }
                    } else {
                        slots.forEachIndexed { index, filled ->
                            item(
                                key = "plan-entry-${filled.id}",
                                contentType = "slotrow"
                            ) {
                                val duplicateInSlot =
                                    (slotCounts[filled.date to filled.slot] ?: 1) > 1
                                val tag = if (duplicateInSlot) {
                                    "plan-entry-${filled.id}"
                                } else {
                                    "plan-slot-${filled.date}-${filled.slot.mealType}"
                                }
                                val statusText = when (filled.status) {
                                    MenuPlanSlotStatus.PLANNED -> null
                                    MenuPlanSlotStatus.COMPLETED ->
                                        stringResource(R.string.menu_plan_completed)
                                    MenuPlanSlotStatus.SKIPPED ->
                                        stringResource(R.string.menu_plan_skipped)
                                }
                                ExpressiveListItem(
                                    headline = menuSlotText(filled.slot),
                                    supportingText = listOfNotNull(
                                        slotSupporting(filled, recipesById, productsById, locale),
                                        filled.note,
                                        statusText,
                                    ).joinToString(" · ").ifEmpty { null },
                                    trailing = {
                                        ExpressiveTrailingIcon(
                                            ImageVector.vectorResource(R.drawable.edit),
                                        )
                                    },
                                    onClick = { onEditEntry(filled.id) },
                                    position = stackedListItemPosition(index, slots.size),
                                    modifier = Modifier
                                        .padding(horizontal = Dimens.space16)
                                        .testTag(tag)
                                        .then(animatedListItem()),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (state.adding) {
        PlanEntryDialog(
            days = state.days.toImmutableList(),
            recipes = recipes.sortedByLoggedAt { it.createdAtIso }.toImmutableList(),
            products = products.toImmutableList(),
            defaultDate = state.today.takeIf { d -> state.days.any { it.toString() == d } },
            onConfirm = { date, slot, kind, recipeId, productName, quantity, unit, note ->
                onAddEntry(
                    date,
                    slot,
                    if (kind == PlanContentKind.RECIPE) recipeId else null,
                    productName.takeIf { kind == PlanContentKind.PRODUCT },
                    quantity,
                    unit,
                    note,
                )
            },
            onDismiss = onDismissAdding,
        )
    }

    val editing = state.editingId?.let { id -> state.plan.firstOrNull { it.id == id } }
    if (editing != null) {
        val existingProduct = products.firstOrNull { it.id == editing.productId }
        PlanEntryDialog(
            days = state.days.toImmutableList(),
            recipes = recipes.sortedByLoggedAt { it.createdAtIso }.toImmutableList(),
            products = products.toImmutableList(),
            existing = editing,
            initialProductName = existingProduct?.name,
            initialUnit = editing.unit,
            onConfirm = { date, slot, kind, recipeId, productName, quantity, unit, note ->
                onUpdateEntry(
                    editing.id,
                    date,
                    slot,
                    if (kind == PlanContentKind.RECIPE) recipeId else null,
                    productName.takeIf { kind == PlanContentKind.PRODUCT },
                    quantity,
                    unit,
                    note,
                )
            },
            onClear = { onClearEntry(editing.id) },
            onComplete = { onCompleteRequested(editing.id) },
            onSkip = { onSkipEntry(editing.id) },
            onReopen = { onReopenEntry(editing.id) },
            canComplete = editing.isPlanned,
            canSkip = editing.isPlanned,
            canReopen = !editing.isPlanned,
            onDismiss = onDismissEditing,
        )
    }

    val completing = state.completingId?.let { id -> state.plan.firstOrNull { it.id == id } }
    if (completing != null) {
        var logToDiary by rememberSaveable(completing.id) { mutableStateOf(true) }
        val initialPortions = if (completing.recipeId != null) {
            completing.quantity.roundToInt().coerceIn(1, 100).toString()
        } else {
            "1"
        }
        PortionsDialog(
            titleRes = R.string.menu_plan_complete_title,
            slotLabel = menuSlotText(completing.slot),
            initialDescription = slotTitle(completing, recipesById, productsById),
            confirmRes = R.string.menu_plan_complete_confirm,
            tagPrefix = "complete",
            confirmTag = "completeLogAndConfirm",
            stateKey = completing.id,
            dialogTag = "completeSlotDialog",
            maxPortions = 100,
            initialPortions = initialPortions,
            showPortions = completing.recipeId != null,
            onConfirm = { description, portions, note ->
                if (logToDiary) {
                    onLogAndComplete(completing.id, description, portions, note)
                } else {
                    onMarkOnly(completing.id)
                }
            },
            onDismiss = onDismissCompleting,
            extraAction = {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = Dimens.touchTarget)
                        .clip(RowIndicationShape)
                        .toggleable(
                            value = logToDiary,
                            role = Role.Checkbox,
                            onValueChange = { logToDiary = it },
                        )
                        .testTag("completeLogToDiary"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = logToDiary, onCheckedChange = null)
                    Text(stringResource(R.string.menu_plan_log_to_diary))
                }
            },
        )
    }

    state.stockUpPreview?.let { needs ->
        StockUpPreviewDialog(
            needs = needs,
            onConfirm = onConfirmStockUp,
            onDismiss = onDismissStockUp,
        )
    }

    state.mergeHint?.let { (created, looksLike) ->
        MergeHintDialog(
            createdName = created.name,
            looksLikeName = looksLike.name,
            onMerge = { onMergeHint(created, looksLike) },
            onKeep = onDismissMergeHint,
        )
    }
}

@Composable
private fun PlanWeekHeader(
    state: MenuPlanUiState,
    onPreviousWeek: () -> Unit,
    onNextWeek: () -> Unit,
    onCurrentWeek: () -> Unit,
) {
    val start = state.days.firstOrNull()
    val end = state.days.lastOrNull()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.space16)
            .testTag("planWeekHeader")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            AppIconButton(
                onClick = onPreviousWeek,
                modifier = Modifier.testTag("planPreviousWeek"),
            ) {
                Icon(
                    ImageVector.vectorResource(R.drawable.chevron_left),
                    contentDescription = stringResource(R.string.menu_plan_week_previous),
                )
            }
            Text(
                text = if (start != null && end != null) {
                    stringResource(
                        R.string.menu_plan_week_range,
                        mediumDayLabel(start.toString()),
                        mediumDayLabel(end.toString()),
                    )
                } else {
                    ""
                },
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.testTag("planWeekRange"),
            )
            AppIconButton(
                onClick = onNextWeek,
                modifier = Modifier.testTag("planNextWeek"),
            ) {
                Icon(
                    ImageVector.vectorResource(R.drawable.chevron_right),
                    contentDescription = stringResource(R.string.menu_plan_week_next),
                )
            }
        }
        val isCurrentWeek = start != null && state.today.isNotEmpty() &&
            state.today in start.toString()..(end?.toString() ?: start.toString())
        if (!isCurrentWeek) {
            AppTextButton(
                onClick = onCurrentWeek,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .testTag("planCurrentWeek"),
            ) { Text(stringResource(R.string.menu_plan_today)) }
        }
    }
}

@Composable
private fun StockUpPreviewDialog(
    needs: List<NeededIngredient>,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val shortLines = needs.filter { it.shortfallQuantity > 1e-9 }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.menu_plan_stock_up_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (shortLines.isEmpty()) {
                    Text(stringResource(R.string.menu_plan_stock_up_empty))
                } else {
                    shortLines.forEach { line ->
                        val required = quantityText(line.quantity, line.unit)
                        val short = quantityText(line.shortfallQuantity, line.unit)
                        Text(
                            text = stringResource(
                                R.string.menu_plan_stock_up_line,
                                line.productName,
                                required,
                                short,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(vertical = Dimens.space4),
                        )
                    }
                }
            }
        },
        confirmButton = {
            AppButton(
                onClick = onConfirm,
                enabled = shortLines.isNotEmpty(),
                modifier = Modifier.testTag("planStockUpConfirm"),
            ) { Text(stringResource(R.string.menu_plan_stock_up_confirm)) }
        },
        dismissButton = {
            AppTextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
        modifier = Modifier.testTag("planStockUpDialog"),
    )
}

@Composable
private fun quantityText(quantity: Double, unit: String?): String =
    if (unit.isNullOrBlank()) {
        HouseholdRepository.formatQuantity(quantity, uiLocale())
    } else {
        stringResource(
            R.string.shopping_qty_unit,
            HouseholdRepository.formatQuantity(quantity, uiLocale()),
            unit,
        )
    }

/** Non-composable on purpose: resolves when the stock-up lands, with the live configuration
 *  (compose-lint rejects LocalContext resource queries inside composables). */
private fun stockUpResultMessage(
    context: android.content.Context,
    outcome: MenuPlanViewModel.StockUpOutcome,
): String =
    if (outcome.result.allOnList) {
        context.getString(R.string.menu_plan_add_needs_on_list)
    } else {
        context.getString(
            R.string.recipe_add_ingredients_done,
            outcome.result.newCount,
            outcome.result.mergedCount
        )
    }

private fun slotTitle(
    slot: MenuPlanSlot,
    recipesById: Map<String, Recipe>,
    productsById: Map<String, Product>,
): String =
    if (slot.recipeId != null) {
        recipesById[slot.recipeId]?.title.orEmpty()
    } else {
        productsById[slot.productId]?.name.orEmpty()
    }

@Composable
private fun slotSupporting(
    slot: MenuPlanSlot,
    recipesById: Map<String, Recipe>,
    productsById: Map<String, Product>,
    locale: Locale,
): String = run {
    if (slot.recipeId != null) {
        val recipe = recipesById[slot.recipeId]
            ?: return@run stringResource(R.string.menu_plan_recipe_removed)
        val amount = if (slot.quantity != 1.0) {
            " · x" + HouseholdRepository.formatQuantity(slot.quantity, locale)
        } else {
            ""
        }
        return@run recipe.title + amount
    }
    val product = productsById[slot.productId]
        ?: return@run stringResource(R.string.menu_plan_product_removed)
    val unit = slot.unit ?: product.defaultUnit
    val qty = if (unit.isNullOrBlank()) {
        HouseholdRepository.formatQuantity(slot.quantity, locale)
    } else {
        stringResource(
            R.string.shopping_qty_unit,
            HouseholdRepository.formatQuantity(slot.quantity, locale),
            unit,
        )
    }
    stringResource(R.string.menu_plan_slot_product, product.name, qty)
}

/**
 * Planning editor. New entries start on the selected week's first day; editing
 * an existing entry keeps its id, may move it to another day/slot, and offers
 * complete/skip/reopen/clear.
 */
@Composable
private fun PlanEntryDialog(
    days: ImmutableList<LocalDate>,
    recipes: ImmutableList<Recipe>,
    products: ImmutableList<Product>,
    onConfirm: (
        date: String,
        slot: MealSlot,
        kind: PlanContentKind,
        recipeId: String?,
        productName: String,
        quantity: Double,
        unit: String?,
        note: String?,
    ) -> Unit,
    onDismiss: () -> Unit,
    existing: MenuPlanSlot? = null,
    defaultDate: String? = null,
    initialProductName: String? = null,
    initialUnit: String? = null,
    onClear: () -> Unit = {},
    onComplete: () -> Unit = {},
    onSkip: () -> Unit = {},
    onReopen: () -> Unit = {},
    canComplete: Boolean = false,
    canSkip: Boolean = false,
    canReopen: Boolean = false,
) {
    val isNew = existing == null
    val dayFallback = defaultDate?.takeIf { d -> days.any { it.toString() == d } }
        ?: days.firstOrNull()?.toString().orEmpty()
    var dayIso by rememberSaveable(existing?.id) {
        mutableStateOf(existing?.date ?: dayFallback)
    }
    var mealSlot by rememberSaveable(existing?.id) {
        mutableStateOf(existing?.slot ?: MealSlot.DINNER)
    }
    var kind by rememberSaveable(existing?.id) {
        mutableStateOf(
            if (existing?.recipeId != null) PlanContentKind.RECIPE else PlanContentKind.PRODUCT
        )
    }
    var recipeId by rememberSaveable(existing?.id) { mutableStateOf(existing?.recipeId) }
    val initialProduct = initialProductName.orEmpty()
    val productNameState = rememberSaveable(existing?.id, initialProduct, saver = TextFieldState.Saver) {
        TextFieldState(initialProduct)
    }
    val initialQuantity = if (existing == null) {
        "1"
    } else {
        val value = existing.quantity
        if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
    }
    val quantityState = rememberSaveable(existing?.id, initialQuantity, saver = TextFieldState.Saver) {
        TextFieldState(initialQuantity)
    }
    val initialUnitText = initialUnit.orEmpty()
    val unitState = rememberSaveable(existing?.id, initialUnitText, saver = TextFieldState.Saver) {
        TextFieldState(initialUnitText)
    }
    val initialNote = existing?.note.orEmpty()
    val noteState = rememberSaveable(existing?.id, initialNote, saver = TextFieldState.Saver) {
        TextFieldState(initialNote)
    }
    val productName = productNameState.text.toString()
    val quantity = quantityState.text.toString()
    val unit = unitState.text.toString()
    val note = noteState.text.toString()
    val kinds = remember(recipes) {
        if (recipes.isEmpty()) listOf(PlanContentKind.PRODUCT) else PlanContentKind.entries
    }
    val effectiveKind = if (kind in kinds) kind else kinds.first()

    val parsedQty = parseRecipeQuantity(quantity)
    val recipeQtyValid = parsedQty != null && parsedQty <= 100.0
    val canSave = when (effectiveKind) {
        PlanContentKind.RECIPE -> recipeId != null && recipeQtyValid
        PlanContentKind.PRODUCT -> productName.isNotBlank() && parsedQty != null
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            if (isNew) {
                Text(stringResource(R.string.menu_plan_add))
            } else {
                Text(
                    stringResource(
                        R.string.menu_plan_dialog_title,
                        mediumDayLabel(dayIso),
                        menuSlotText(mealSlot)
                    )
                )
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val dayLocale = uiLocale()
                // The day is a real date: a one-line date field opening the
                // calendar picker constrained to the plan's week, matching the
                // app's date fields. The meal slot stays a one-line menu field
                // matching the Add-meal dialog's four-way choice.
                val selectedDay = remember(dayIso) {
                    runCatching { LocalDate.parse(dayIso) }.getOrNull()
                        ?: days.firstOrNull()
                }
                DateFieldButton(
                    date = selectedDay,
                    onDateChange = { picked -> dayIso = picked.toString() },
                    dateFormat = LocalDateFormat.current,
                    locale = dayLocale,
                    label = stringResource(R.string.recipe_plan_day),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("planSlotDayField"),
                    minDate = days.firstOrNull(),
                    maxDate = days.lastOrNull(),
                    confirmTag = "planSlotDatePickerConfirm",
                    cancelTag = "planSlotDatePickerCancel",
                )
                Spacer(Modifier.height(Dimens.space16))
                DropdownSelector(
                    options = MenuSlotOrder.map { it to menuSlotText(it) }.toImmutableList(),
                    selected = mealSlot,
                    onSelect = { picked -> if (picked != null) mealSlot = picked },
                    label = stringResource(R.string.recipe_plan_slot),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("planSlotSlotField"),
                    tagFor = { "planSlotSlot_${it.mealType}" },
                )
                Spacer(Modifier.height(Dimens.space16))
                if (kinds.size > 1) {
                    FlexibleSelector(
                        options = kinds.map {
                            when (it) {
                                PlanContentKind.RECIPE -> it to stringResource(R.string.menu_plan_kind_recipe)
                                PlanContentKind.PRODUCT -> it to stringResource(R.string.menu_plan_kind_product)
                            }
                        }.toImmutableList(),
                        selected = effectiveKind,
                        onSelect = { kind = it },
                        tagFor = { "planSlotKind_$it" },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(Dimens.space8))
                }
                val productsByName = remember(products) {
                    products.associateBy { it.name.trim().lowercase() }
                }
                val matchingProducts = remember(products, productName) {
                    val q = productName.trim()
                    if (q.isEmpty() || productsByName.containsKey(q.lowercase())) {
                        emptyList()
                    } else {
                        products.filter { it.name.contains(q, ignoreCase = true) }.take(4)
                    }
                }
                if (effectiveKind == PlanContentKind.RECIPE) {
                    DropdownSelector(
                        options = recipes.map { it.id to it.title }.toImmutableList(),
                        selected = recipeId,
                        onSelect = { recipeId = it },
                        label = stringResource(R.string.menu_plan_field_recipe),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("planSlotRecipePicker"),
                    )
                    Spacer(Modifier.height(Dimens.space8))
                    AppTextField(
                        state = quantityState,
                        label = stringResource(R.string.menu_plan_field_servings),
                        singleLine = true,
                        isError = !recipeQtyValid,
                        supportingText = if (!recipeQtyValid) {
                            stringResource(R.string.menu_plan_servings_error)
                        } else {
                            null
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("planSlotQtyField"),
                    )
                } else {
                    AppTextField(
                        state = productNameState,
                        label = stringResource(R.string.shopping_field_name),
                        singleLine = true,
                        inputTransformation = InputTransformation.maxLengthTrim(HouseholdRepository.MAX_ITEM_NAME_CHARS),
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Words,
                            imeAction = ImeAction.Next,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("planSlotProductField"),
                    )
                    if (matchingProducts.isNotEmpty()) {
                        Spacer(Modifier.height(Dimens.space4))
                        ConnectedSelector(
                            options = matchingProducts.map { it.id to it.name }.toImmutableList(),
                            selected = null,
                            onSelect = { pickedId ->
                                val picked = matchingProducts.firstOrNull { it.id == pickedId }
                                if (picked != null) {
                                    productNameState.edit { replace(0, length, picked.name) }
                                    if (unit.isBlank() && !picked.defaultUnit.isNullOrBlank()) {
                                        unitState.edit { replace(0, length, picked.defaultUnit) }
                                    }
                                }
                            },
                        )
                    }
                    Spacer(Modifier.height(Dimens.space8))
                    QuantityUnitFields(
                        quantityState = quantityState,
                        unitState = unitState,
                        parsedQuantity = parsedQty,
                        quantityTag = "planSlotQtyField",
                        unitTag = "planSlotUnitField",
                    )
                }
                Spacer(Modifier.height(Dimens.space8))
                AppTextField(
                    state = noteState,
                    label = stringResource(R.string.menu_plan_field_note),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("planSlotNoteField"),
                )
                if (canComplete) {
                    Spacer(Modifier.height(Dimens.space8))
                    AppFilledTonalButton(
                        onClick = onComplete,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("planSlotComplete"),
                    ) { Text(stringResource(R.string.menu_plan_mark_completed)) }
                }
                if (canSkip) {
                    Spacer(Modifier.height(Dimens.space8))
                    AppFilledTonalButton(
                        onClick = onSkip,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("planSlotSkip"),
                    ) { Text(stringResource(R.string.menu_plan_skip)) }
                }
                if (canReopen) {
                    Spacer(Modifier.height(Dimens.space8))
                    AppFilledTonalButton(
                        onClick = onReopen,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("planSlotReopen"),
                    ) { Text(stringResource(R.string.menu_plan_reopen)) }
                }
                if (!isNew) {
                    Spacer(Modifier.height(Dimens.space16))
                    AppFilledTonalButton(
                        onClick = onClear,
                        destructive = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("planSlotClear"),
                    ) { Text(stringResource(R.string.action_delete)) }
                }
            }
        },
        confirmButton = {
            AppButton(
                onClick = {
                    onConfirm(
                        dayIso,
                        mealSlot,
                        effectiveKind,
                        recipeId,
                        productName.trim(),
                        parsedQty ?: 1.0,
                        unit.trim().ifEmpty { null },
                        note.trim().ifEmpty { null },
                    )
                },
                enabled = canSave,
                modifier = Modifier.testTag("planSlotSave"),
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = {
            AppTextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
        modifier = Modifier.testTag("planSlotDialog"),
    )
}
