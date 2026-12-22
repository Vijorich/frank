package app.frank.householdui

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.frank.household.HouseholdActor
import app.frank.household.HouseholdRepository
import app.frank.household.MealSlot
import app.frank.household.MenuPlanSlot
import app.frank.household.NeededIngredient
import app.frank.household.PlanMealLogRequest
import app.frank.household.Product
import app.frank.household.Recipe
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.todayFlow
import app.frank.planning.PlanMealService
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import java.util.Locale

@Immutable
data class MenuPlanUiState(
    val plan: List<MenuPlanSlot> = emptyList(),
    val recipes: List<Recipe> = emptyList(),
    val products: List<Product> = emptyList(),
    /** Seven days of the selected week, in calendar order. */
    val days: List<LocalDate> = emptyList(),
    val rangeStart: String = "",
    val rangeEnd: String = "",
    val today: String = "",
    val adding: Boolean = false,
    val editingId: String? = null,
    val completingId: String? = null,
    val mergeHint: MergeHint? = null,
    /** Non-null while the stock-up preview sheet/dialog is open. */
    val stockUpPreview: List<NeededIngredient>? = null,
)

/** One-shot undo payloads for journal-undoable plan mutations; the pane hosts the
 *  snackbar that inverts them. */
sealed interface PlanUndoEffect {
    val marks: JournalMarks
}

/** A cleared entry: the journal window to invert. */
data class SlotCleared(override val marks: JournalMarks) : PlanUndoEffect

/** A completed entry ("mark only" or "log & complete"). [loggedMealId] is the diary
 *  meal a log-and-complete created — the household journal cannot roll that store
 *  back, so the undo deletes it alongside the journal rollback. Null when the log
 *  was a deduplicated retry or no diary write happened. */
data class SlotCompleted(
    override val marks: JournalMarks,
    val loggedMealId: String?,
) : PlanUndoEffect

data class SlotSkipped(override val marks: JournalMarks) : PlanUndoEffect

data class SlotReopened(override val marks: JournalMarks) : PlanUndoEffect

data class WeekCopied(override val marks: JournalMarks, val count: Int) : PlanUndoEffect

class MenuPlanViewModel(
    private val deps: MenuPlanScreenDeps,
) : ViewModel() {

    private val repo = deps.householdRepo

    private val dialogs = MutableStateFlow(PlanDialogs())
    private val weekOffset = MutableStateFlow(0)

    private val mergeHint = SingleMergeHint(repo)

    /** What one stock-up did: the repo result plus the journal window to undo it, when it changed anything. */
    data class StockUpOutcome(
        val result: HouseholdRepository.AddedPlanNeedsResult,
        val marks: JournalMarks?,
    )

    private val _stockUps = Channel<StockUpOutcome>(Channel.BUFFERED)

    /** Outcome of the last stock-up, one shot for the shell's snackbar (result text + undo). Collect with Turbine in tests, `rememberEffectSnackbarHost` in the shell. */
    val stockUps: Flow<StockUpOutcome> = _stockUps.receiveAsFlow()

    private val _effects = Channel<PlanUndoEffect>(Channel.BUFFERED)

    /** One-shot undo payloads for plan mutations; the pane hosts the snackbar. */
    val effects: Flow<PlanUndoEffect> = _effects.receiveAsFlow()

    private data class Meta(
        val hint: MergeHint?,
        val today: String,
        val weekStartSetting: Int?,
        val weekOffset: Int,
    )

    /** Diary "today" as a flow (midnight + timezone-reactive) merged into the state
     *  pipeline: a screen left open across midnight must not keep yesterday's week. */
    private val today: StateFlow<String> = deps.nutritionRepo?.todayFlow(viewModelScope)
        ?: flowOf(LocalDate.now(deps.zone()).toString())
            .stateIn(viewModelScope, SharingStarted.Eagerly, LocalDate.now(deps.zone()).toString())

    private val weekStartSetting = deps.nutritionRepo?.settings?.map { it.weekStart } ?: flowOf(null)

    private val meta = combine(mergeHint.state, today, weekStartSetting, weekOffset) {
            hint, todayStr, weekStart, offset ->
        Meta(hint, todayStr, weekStart, offset)
    }

    val state: StateFlow<MenuPlanUiState> = combine(
        repo.menuPlan,
        repo.recipes,
        repo.products,
        combine(repo.shoppingItems, dialogs, meta) { _, d, m -> d to m },
    ) { plan, recipes, products, (d, m) ->
        val todayDate = LocalDate.parse(m.today)
        val days = week(todayDate, m.weekStartSetting, m.weekOffset)
        val rangeStart = days.first().toString()
        val rangeEnd = days.last().toString()
        MenuPlanUiState(
            plan = plan,
            recipes = recipes,
            products = products,
            days = days,
            rangeStart = rangeStart,
            rangeEnd = rangeEnd,
            today = m.today,
            adding = d.adding,
            editingId = d.editingId,
            completingId = d.completingId,
            mergeHint = m.hint,
            stockUpPreview = if (d.stockUpPreview) {
                repo.computePlanNeeds(rangeStart, rangeEnd)
            } else {
                null
            },
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        run {
            val todayDate = LocalDate.now(deps.zone())
            val days = week(todayDate, weekStartSettingValue(), 0)
            MenuPlanUiState(
                plan = repo.menuPlan.value,
                recipes = repo.recipes.value,
                products = repo.products.value,
                days = days,
                rangeStart = days.first().toString(),
                rangeEnd = days.last().toString(),
                today = todayDate.toString(),
            )
        },
    )

    private fun weekStartSettingValue(): Int? = deps.nutritionRepo?.settings?.value?.weekStart

    private fun week(today: LocalDate, weekStartSetting: Int?, offset: Int): List<LocalDate> {
        val startDay = when (weekStartSetting) {
            1 -> DayOfWeek.MONDAY
            7 -> DayOfWeek.SUNDAY
            else -> WeekFields.of(Locale.getDefault()).firstDayOfWeek
        }
        val start = today
            .with(TemporalAdjusters.previousOrSame(startDay))
            .plusWeeks(offset.toLong())
        return (0..6).map { start.plusDays(it.toLong()) }
    }

    fun previousWeek() = weekOffset.update { it - 1 }
    fun nextWeek() = weekOffset.update { it + 1 }
    fun currentWeek() = weekOffset.update { 0 }

    fun startAdding() {
        dialogs.update { it.copy(adding = true) }
    }

    fun dismissAdding() = dialogs.update { it.copy(adding = false) }

    fun editSlot(id: String) {
        dialogs.update { it.copy(editingId = id) }
    }

    fun dismissEditing() = dialogs.update { it.copy(editingId = null) }

    fun addEntry(
        date: String,
        slot: MealSlot,
        recipeId: String?,
        productName: String?,
        quantity: Double,
        unit: String?,
        note: String? = null,
    ) {
        val result = try {
            if (recipeId != null) {
                repo.addPlanSlot(
                    date, slot, recipeId = recipeId,
                    quantity = quantity,
                    note = note,
                    actor = HouseholdActor.USER,
                )
            } else {
                repo.addPlanSlot(
                    date, slot,
                    productName = productName,
                    quantity = quantity,
                    unit = unit,
                    note = note,
                    actor = HouseholdActor.USER,
                )
            }
        } catch (_: IllegalArgumentException) {
            dialogs.update { it.copy(adding = false, editingId = null) }
            return
        }
        dialogs.update { it.copy(adding = false, editingId = null) }
        mergeHint.show(result)
    }

    fun updateEntry(
        id: String,
        date: String,
        slot: MealSlot,
        recipeId: String?,
        productName: String?,
        quantity: Double,
        unit: String?,
        note: String? = null,
    ) {
        val result = try {
            if (recipeId != null) {
                repo.updatePlanSlot(
                    id, date, slot, recipeId = recipeId,
                    quantity = quantity,
                    note = note,
                    actor = HouseholdActor.USER,
                )
            } else {
                repo.updatePlanSlot(
                    id, date, slot,
                    productName = productName,
                    quantity = quantity,
                    unit = unit,
                    note = note,
                    actor = HouseholdActor.USER,
                )
            }
        } catch (_: IllegalArgumentException) {
            dialogs.update { it.copy(adding = false, editingId = null) }
            return
        }
        dialogs.update { it.copy(adding = false, editingId = null) }
        mergeHint.show(result)
    }

    /** §5.7 Reversibility Law: clearing one entry is a single reversible write —
     *  it executes immediately (journal-undoable) and surfaces undo. */
    fun clearEntry(id: String) {
        val mark = journalMark(repo)
        val cleared = repo.clearPlanSlotById(id, HouseholdActor.USER)
        dialogs.update { it.copy(editingId = null) }
        if (cleared != null) {
            _effects.trySend(SlotCleared(JournalMarks(mark, journalMark(repo))))
        }
    }

    /**
     * "Mark completed" pressed in the entry editor: a dangling entry (recipe or
     * product gone) or a missing nutrition repo completes in place; a resolved
     * one opens the log-to-diary dialog.
     */
    fun completeRequested(id: String) {
        val current = state.value
        val target = current.plan.firstOrNull { it.id == id }
        if (target != null) {
            val resolved =
                (target.recipeId != null && current.recipes.any { it.id == target.recipeId }) ||
                    (target.productId != null && current.products.any { it.id == target.productId })
            if (!resolved || deps.nutritionRepo == null) {
                val mark = journalMark(repo)
                repo.completePlanSlotById(id, actor = HouseholdActor.USER)
                _effects.trySend(SlotCompleted(JournalMarks(mark, journalMark(repo)), null))
            } else {
                dialogs.update { it.copy(completingId = id) }
            }
        }
        dialogs.update { it.copy(editingId = null) }
    }

    fun logAndComplete(slotId: String, description: String, portions: Int, note: String?) {
        val nutritionRepo = deps.nutritionRepo ?: return
        val mark = journalMark(repo)
        val result = try {
            PlanMealService(repo, nutritionRepo).logSlot(
                PlanMealLogRequest(
                    slotId = slotId,
                    description = description,
                    portions = portions,
                    note = note,
                    actor = HouseholdActor.USER,
                    atIso = Instant.now().toString(),
                )
            )
        } catch (_: IllegalArgumentException) {
            // The entry was completed/skipped or deleted while the dialog was open.
            dialogs.update { it.copy(completingId = null) }
            return
        } catch (_: IllegalStateException) {
            dialogs.update { it.copy(completingId = null) }
            return
        }
        dialogs.update { it.copy(completingId = null) }
        _effects.trySend(
            SlotCompleted(
                JournalMarks(mark, journalMark(repo)),
                loggedMealId = if (result.mealCreated) result.mealId else null,
            )
        )
    }

    fun markOnly(slotId: String) {
        val mark = journalMark(repo)
        repo.completePlanSlotById(slotId, actor = HouseholdActor.USER)
        dialogs.update { it.copy(completingId = null) }
        _effects.trySend(SlotCompleted(JournalMarks(mark, journalMark(repo)), null))
    }

    fun skipEntry(slotId: String) {
        val mark = journalMark(repo)
        val skipped = repo.skipPlanSlotById(slotId, actor = HouseholdActor.USER)
        dialogs.update { it.copy(editingId = null) }
        if (skipped != null) {
            _effects.trySend(SlotSkipped(JournalMarks(mark, journalMark(repo))))
        }
    }

    fun reopenEntry(slotId: String) {
        val mark = journalMark(repo)
        val reopened = repo.reopenPlanSlotById(slotId, actor = HouseholdActor.USER)
        dialogs.update { it.copy(editingId = null) }
        if (reopened != null) {
            _effects.trySend(SlotReopened(JournalMarks(mark, journalMark(repo))))
        }
    }

    fun dismissCompleting() = dialogs.update { it.copy(completingId = null) }

    /** Opens the stock-up preview for the selected week; the dialog's confirm calls [addMissing]. */
    fun openStockUpPreview() = dialogs.update { it.copy(stockUpPreview = true) }

    fun dismissStockUpPreview() = dialogs.update { it.copy(stockUpPreview = false) }

    fun addMissing(reason: String) {
        val mark = journalMark(repo)
        val result = repo.addPlanNeedsToShoppingList(
            startDateIso = state.value.rangeStart,
            endDateIso = state.value.rangeEnd,
            actor = HouseholdActor.USER,
            reason = reason,
        )
        dialogs.update { it.copy(stockUpPreview = false) }
        val changed = result.newCount + result.mergedCount > 0
        _stockUps.trySend(
            StockUpOutcome(
                result,
                if (changed) JournalMarks(mark, journalMark(repo)) else null,
            ),
        )
    }

    /** Copies every entry of the selected week to the same weekday next week. */
    fun copyWeekToNextWeek() {
        val current = state.value
        val entries = current.plan
            .filter { it.date >= current.rangeStart && it.date <= current.rangeEnd && it.isPlanned }
            .sortedWith(compareBy({ it.date }, { it.slot.ordinal }, { it.position }, { it.id }))
        if (entries.isEmpty()) return
        val mark = journalMark(repo)
        var copied = 0
        for (entry in entries) {
            if (entry.isSkipped) continue
            val nextDate = LocalDate.parse(entry.date).plusWeeks(1).toString()
            val productName = entry.productId?.let { id -> current.products.firstOrNull { it.id == id }?.name }
            val recipeId = entry.recipeId
            if (recipeId != null && current.recipes.none { it.id == recipeId }) continue
            if (recipeId == null && productName == null) continue
            val alreadyThere = repo.menuPlan.value.any { target ->
                target.date == nextDate && target.slot == entry.slot &&
                    target.recipeId == recipeId && target.productId == entry.productId &&
                    target.quantity == entry.quantity && target.unit == entry.unit
            }
            if (alreadyThere) continue
            repo.addPlanSlot(
                dateIso = nextDate,
                slot = entry.slot,
                recipeId = recipeId,
                productName = if (recipeId == null) productName else null,
                quantity = entry.quantity,
                unit = entry.unit,
                note = entry.note,
                actor = HouseholdActor.USER,
                reason = "Menu plan copy",
            )
            copied++
        }
        if (copied > 0) {
            _effects.trySend(WeekCopied(JournalMarks(mark, journalMark(repo)), copied))
        }
    }

    fun mergeProducts(created: Product, looksLike: Product): Boolean =
        mergeHint.merge(created, looksLike)

    fun dismissMergeHint() = mergeHint.dismiss()

    private data class PlanDialogs(
        val adding: Boolean = false,
        val editingId: String? = null,
        val completingId: String? = null,
        val stockUpPreview: Boolean = false,
    )
}
