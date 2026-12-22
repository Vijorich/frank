package app.frank.nutritionui

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.frank.health.GoalDirection
import app.frank.health.Sex
import app.frank.health.withGoal
import app.frank.household.HouseholdRepository
import app.frank.nav.NutritionOpenAction
import app.frank.nutrition.DayTotals
import app.frank.nutrition.EnergyExpenditure
import app.frank.nutrition.GoalSuggestions
import app.frank.nutrition.GoalsAdvice
import app.frank.nutrition.GoalsAdvisor
import app.frank.nutrition.Meal
import app.frank.nutrition.limitValue
import app.frank.nutrition.MealItem
import app.frank.nutrition.MetricKind
import app.frank.nutrition.NutritionGoals
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.shiftLocalDate
import app.frank.nutrition.NutritionSettings
import app.frank.nutrition.WeightEntry
import app.frank.nutrition.sumMeals
import app.frank.nutrition.todayFlow
import app.frank.nutrition.todayInTz
import app.frank.household.PlanMealLogRequest
import app.frank.planning.PlanMealService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import timber.log.Timber
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * The reference ViewModel/MVI pattern (ViewModel/MVI convention): one immutable [NutritionUiState],
 * events as methods, one-shot [NutritionEffect]s over a channel. Stores stay the
 * source of truth — the VM only combines their flows and never caches domain state;
 * the selected date is the single piece of screen state, kept in [SavedStateHandle]
 * so it survives process death like `rememberSaveable` did.
 */
@Immutable
data class NutritionUiState(
    val date: String,
    val today: String,
    val zone: ZoneId,
    val dateFormat: String?,
    val dayMeals: List<Meal>,
    val mealItems: List<MealItem> = emptyList(),
    val waterMl: Int,
    val totals: DayTotals,
    val goals: NutritionGoals,
    /** Day content for the visible pager pages: the selected day plus its
     *  neighbors, so a swipe shows real content for the page it drags into. */
    val pages: Map<String, DiaryDay> = emptyMap(),
    val advisor: GoalsAdvice? = null,
    val dialogs: NutritionDialogs = NutritionDialogs(),
    /** Water tracking is opt-in: while off the diary hides its water row, the
     *  water dialog never opens and the deep link's water action is ignored. */
    val waterTrackingEnabled: Boolean = false,
    /** The user's display weight unit, for copy the diary writes itself (the
     *  goals advice sentence). Null while the settings have not loaded. */
    val weightUnit: String? = null,
)

/** The day-scoped slice a diary pager page renders. */
@Immutable
data class DiaryDay(
    val dayMeals: List<Meal>,
    val waterMl: Int,
    val totals: DayTotals,
)

/** Transient dialog state; every field is a render-only concern of the screen. */
data class NutritionDialogs(
    val addingMeal: Boolean = false,
    val addingWater: Boolean = false,
    val editingMeal: Meal? = null,
    val breakdownSpec: BreakdownSpec? = null,
)

/** One-shot events the screen renders outside the state. */
sealed interface NutritionEffect {
    /** A ghost slot was logged; the snackbar offers to undo the log. */
    @Immutable
    data class GhostLogged(val mealDescription: String, val undo: UndoGhostLog) : NutritionEffect

    /** A meal was deleted (§5.7 undo-first); the snackbar restores it in place. */
    @Immutable
    data class MealDeleted(val meal: Meal, val items: List<MealItem>) : NutritionEffect

    /** A manual meal was logged; the snackbar offers to remove the new log. */
    @Immutable
    data class MealLogged(val meal: Meal) : NutritionEffect

    /** "Log again today"/"Duplicate" could not write the copy; the snackbar says so. */
    @Immutable
    data object MealDuplicateFailed : NutritionEffect

    /** Advice was applied; undo restores the goals captured before the write. */
    @Immutable
    data class GoalsUpdated(val prior: NutritionGoals) : NutritionEffect
}

/** Payload reverting one ghost log: delete the meal this action created and reopen the entry. */
data class UndoGhostLog(
    val mealId: String,
    val slotId: String,
)

class NutritionViewModel(
    private val deps: NutritionScreenDeps,
    private val savedState: SavedStateHandle,
) : ViewModel() {

    private val repo: NutritionRepository = deps.repo
    private val householdRepo: HouseholdRepository? = deps.householdRepo

    private val selectedDate = MutableStateFlow(sanitizedDate(savedState.get<String>(KEY_DATE)))

    // Every dialog's open state is one saved key and the state derives the render model
    // from it, so no mutator writes the same fact twice. Process death restores the
    // same draft instead of leaving it to leak into the next opening (the dialog's
    // `rememberSaveable` state is per composition position and is not validated
    // against its inputs on restore).
    private val addingMealOpen = savedState.getStateFlow(
        KEY_ADDING_MEAL,
        // Reminder deep links land straight in the matching logger dialog.
        savedState.get<String>(KEY_OPEN_ACTION) == NutritionOpenAction.MEAL,
    )
    private val addingWaterOpen = savedState.getStateFlow(
        KEY_ADDING_WATER,
        savedState.get<String>(KEY_OPEN_ACTION) == NutritionOpenAction.WATER,
    )
    private val editingMealId = savedState.getStateFlow<String?>(KEY_EDITING_MEAL_ID, null)

    /** The breakdown sheet holds no draft, so it is render-only and not saved. */
    private val breakdownSpec = MutableStateFlow<BreakdownSpec?>(null)

    /** Which dialogs are open, before the edited-meal id is resolved against the diary. */
    private data class DialogKeys(
        val addingMeal: Boolean,
        val addingWater: Boolean,
        val editedMealId: String?,
        val breakdown: BreakdownSpec?,
    )

    private val dialogKeys: Flow<DialogKeys> = combine(
        addingMealOpen,
        addingWaterOpen,
        editingMealId,
        breakdownSpec,
    ) { addingMeal, addingWater, editId, breakdown ->
        DialogKeys(addingMeal, addingWater, editId, breakdown)
    }

    /** Resolves the keys against the SAME diary snapshot the diary renders: the open
     *  editor always shows the meal the list shows, and a restored process — which has
     *  only the id — recovers the draft's entry from the store. */
    private fun DialogKeys.toDialogs(diary: DiaryData): NutritionDialogs = NutritionDialogs(
        addingMeal = addingMeal,
        // The water dialog is a tracking surface: with tracking off it never opens,
        // not even from a stale deep link or a restore taken before the toggle moved.
        addingWater = addingWater && diary.settings.waterTrackingEnabled,
        editingMeal = editedMealId?.let { id -> diary.meals.firstOrNull { it.id == id } },
        breakdownSpec = breakdown,
    )

    /** Synchronous snapshot of [dialogKeys]; it reads no store, so the initial value
     *  needs no loaded data of its own. */
    private fun currentDialogKeys(): DialogKeys = DialogKeys(
        addingMeal = addingMealOpen.value,
        addingWater = addingWaterOpen.value,
        editedMealId = editingMealId.value,
        breakdown = breakdownSpec.value,
    )

    /** Tracks the calendar day, rolling over at the zone's midnight. */
    private val today: StateFlow<String> = repo.todayFlow(viewModelScope)

    private data class DiaryCore(
        val meals: List<Meal>,
        val mealItems: List<MealItem>,
        val weight: List<WeightEntry>,
    )

    private data class DiaryData(
        val meals: List<Meal>,
        val mealItems: List<MealItem>,
        val weight: List<WeightEntry>,
        val goals: NutritionGoals,
        val settings: NutritionSettings,
    )

    val writeFailed: StateFlow<Boolean> = repo.lastWriteFailed

    fun retryWrite() {
        viewModelScope.launch { repo.retryWrite() }
    }

    val state: StateFlow<NutritionUiState> = combine(
        // repo.water is in the combine only as a CHANGE TRIGGER: the value below is
        // read fresh per emission via repo.waterOn(date) (the selected day's water,
        // not all water ever logged).
        combine(
            combine(
                repo.meals,
                repo.water,
                repo.weight,
                repo.mealItems,
            ) { meals, _, weight, items ->
                DiaryCore(meals, items, weight)
            },
            repo.goals,
            repo.settings,
        ) { core, goals, settings ->
            DiaryData(
                meals = core.meals,
                mealItems = core.mealItems,
                weight = core.weight,
                goals = goals,
                settings = settings,
            )
        },
        today,
        selectedDate,
        dialogKeys,
    ) { diary, today, selected, keys ->
        buildState(diary, today, selected, keys.toDialogs(diary))
    }
        // The day slices and the advice evaluation aggregate the full meal and
        // weight history on every data change: run them off the main thread, the
        // same pipeline MeasurementsViewModel uses. The stateIn initial value
        // below computes the SAME full state synchronously (buildState), so the
        // first frame — and the first emission a subscriber sees — carries real
        // advice and dialogs, not a partial placeholder.
        .flowOn(Dispatchers.Default)
        .stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        run {
            val diary = DiaryData(
                meals = repo.meals.value,
                mealItems = repo.mealItems.value,
                weight = repo.weight.value,
                goals = repo.goals.value,
                settings = repo.settings.value,
            )
            buildState(
                diary,
                todayInTz(repo.zone()),
                selectedDate.value,
                currentDialogKeys().toDialogs(diary),
            )
        },
    )

    private fun buildState(
        diary: DiaryData,
        today: String,
        selected: String,
        dialogs: NutritionDialogs,
    ): NutritionUiState {
        val date = selected.ifEmpty { today }
        val dayMeals = repo.mealsOn(date)
        val advice = diary.goals.takeIf { !it.isEmpty }?.let { goals ->
            runCatching {
                GoalsAdvisor.evaluate(
                    goals,
                    diary.weight,
                    diary.meals,
                    diary.settings,
                    repo.zone(),
                    LocalDate.parse(today)
                )
            }.getOrNull()
        }?.takeIf { advice ->
            adviceCycleKey(
                advice,
                diary.goals
            ) != diary.settings.advisorMutedSignature
        }
        return NutritionUiState(
            date = date,
            today = today,
            zone = repo.zone(),
            dateFormat = diary.settings.dateFormat,
            dayMeals = dayMeals,
            mealItems = diary.mealItems,
            waterMl = repo.waterOn(date).sumOf { it.amountMl },
            totals = sumMeals(dayMeals).copy(waterMl = 0),
            goals = diary.goals,
            pages = dayPages(date, today),
            advisor = advice,
            dialogs = dialogs,
            waterTrackingEnabled = diary.settings.waterTrackingEnabled,
            weightUnit = diary.settings.weightUnit,
        )
    }

    /** Day slices for the selected date and the two days beyond it on each side:
     *  the pager keeps one neighbor per side pre-composed, and flipping past a
     *  neighbor immediately exposes the next one — the page being dragged into
     *  must always carry its real content, not an empty fallback. */
    private fun dayPages(date: String, today: String): Map<String, DiaryDay> =
        (-2..2).map { shiftLocalDate(date, it.toLong()) }
            .filter { it <= today }
            .associate { d ->
                val m = repo.mealsOn(d)
                d to DiaryDay(
                    dayMeals = m,
                    waterMl = repo.waterOn(d).sumOf { it.amountMl },
                    totals = sumMeals(m).copy(waterMl = 0),
                )
            }

    private val _effects = Channel<NutritionEffect>(Channel.BUFFERED)

    /** One-shot events; collect with Turbine in tests, `LaunchedEffect` in the screen. */
    val effects: Flow<NutritionEffect> = _effects.receiveAsFlow()

    /** The selected date survives process death, like the previous `rememberSaveable`.
     *  A date can also arrive from a deep link (a widget payload's `date`, a
     *  shortcut) and is untrusted text there: a calendar-invalid value would crash
     *  every `LocalDate.parse` behind the day navigation and the picker, so it
     *  falls back to "" = today. */
    fun setDate(date: String) {
        val safe = sanitizedDate(date)
        selectedDate.value = safe
        savedState[KEY_DATE] = safe
    }

    private fun sanitizedDate(raw: String?): String =
        raw?.let { runCatching { LocalDate.parse(it).toString() }.getOrNull() } ?: ""

    // Closing consumes the saved deep-link action: a dismissed notification dialog
    // must not resurrect after process death. Keeping it open still survives.
    fun setAddingMeal(on: Boolean) {
        if (!on) savedState.remove<String>(KEY_OPEN_ACTION)
        savedState[KEY_ADDING_MEAL] = on
    }

    fun setAddingWater(on: Boolean) {
        if (!on) savedState.remove<String>(KEY_OPEN_ACTION)
        savedState[KEY_ADDING_WATER] = on
    }

    fun editMeal(meal: Meal?) {
        savedState[KEY_EDITING_MEAL_ID] = meal?.id
    }

    fun showBreakdown(spec: BreakdownSpec?) {
        breakdownSpec.value = spec
    }

    /** §5.7 Reversibility Law: a single reversible delete executes immediately
     *  and surfaces undo — never a blocking confirmation dialog. */
    fun deleteMeal(meal: Meal) {
        val items = repo.mealItemsFor(meal.id)
        if (repo.deleteMeal(meal.id)) {
            _effects.trySend(NutritionEffect.MealDeleted(meal, items))
        }
    }

    /** Delete-undo: the meal returns with its original id, values and timestamp. */
    fun undoDeleteMeal(meal: Meal, items: List<MealItem> = emptyList()) {
        repo.restoreMeal(meal, items)
    }

    /** A manual save just landed; offer undo by deleting that same log. A
     *  deduplicated write already existed before the save, so it is not undone. */
    fun onManualMealSaved(logged: NutritionRepository.LoggedMeal) {
        if (!logged.deduplicated) {
            _effects.trySend(NutritionEffect.MealLogged(logged.meal))
        }
    }

    /** "Log again today" / "Duplicate" on a diary meal row: logs a fresh copy of
     *  the meal's description, meal type, macros, secondary nutrients, notes and
     *  item rows for today at the current time in the diary zone, preserving the
     *  source row's stored parent nutrient values verbatim. The original meal and
     *  its items stay untouched; the [NutritionEffect.MealLogged] undo removes only
     *  the copy. A failed write surfaces [NutritionEffect.MealDuplicateFailed]. */
    fun duplicateMeal(meal: Meal) {
        val copy = runCatching {
            repo.duplicateMeal(meal, Instant.now().toString())
        }.onFailure {
            Timber.w(it, "duplicateMeal failed for meal %s", meal.id)
        }.getOrNull()
        if (copy == null) {
            _effects.trySend(NutritionEffect.MealDuplicateFailed)
            return
        }
        _effects.trySend(NutritionEffect.MealLogged(copy))
    }

    /** Called by [PlanGhostSection] through the shared plan-meal logging path. */
    fun logGhost(slotId: String, description: String, portions: Int, note: String?) {
        val household = householdRepo ?: return
        val result = try {
            PlanMealService(household, repo).logSlot(
                PlanMealLogRequest(
                    slotId = slotId,
                    description = description,
                    portions = portions,
                    note = note,
                    actor = app.frank.household.HouseholdActor.USER,
                    atIso = java.time.Instant.now().toString(),
                )
            )
        } catch (_: IllegalArgumentException) {
            // The entry was completed/skipped or deleted concurrently; the ghost exits.
            return
        } catch (_: IllegalStateException) {
            return
        }
        // A deduplicated retry of the same entry/attempt already has a diary meal and
        // must not offer to delete that pre-existing meal.
        if (result.mealCreated) {
            _effects.trySend(
                NutritionEffect.GhostLogged(
                    mealDescription = description,
                    undo = UndoGhostLog(result.mealId, result.before.id),
                ),
            )
        }
    }

    fun undoGhostLog(undo: UndoGhostLog) {
        repo.deleteMeal(undo.mealId)
        householdRepo?.reopenPlanSlotById(undo.slotId)
    }

    /** Applies the dashboard advice: recalibration reruns the science-based
     *  suggestions against current data; a plateau nudges calories by ±125 kcal
     *  with carbs absorbing the delta. Both reset the goal's anchor date. The
     *  goals captured before the write ride the effect so the snackbar can undo. */
    fun applyAdvice() {
        val advice = state.value.advisor ?: return
        val goals = repo.goals.value
        val prior = goals
        when (advice) {
            is GoalsAdvice.Recalibrate -> {
                val profileRepo = deps.profileRepo ?: return
                val pace = goals.weeklyWeightChangeKg
                // The profile usually carries the direction; fall back to the sign
                // of the stored pace so protein multipliers match the real goal.
                val direction = profileRepo.profile.value.goalDirection ?: when {
                    pace == null -> null
                    pace < 0.0 -> GoalDirection.LOSE
                    pace > 0.0 -> GoalDirection.GAIN
                    else -> GoalDirection.MAINTAIN
                }
                val zone = repo.zone()
                val suggested = GoalSuggestions.calculate(
                    profile = profileRepo.profile.value.withGoal(direction),
                    currentWeightKg = repo.currentWeightKg()?.toFloat(),
                    today = LocalDate.now(zone),
                    targetWeightKg = goals.targetWeightG?.let { (it / 1000.0).toFloat() },
                    weeklyWeightChangeKg = pace,
                    bodyFatPermille = repo.latestMeasurement(MetricKind.BODY_FAT)?.value,
                    expenditure = EnergyExpenditure.inputFrom(
                        repo.meals.value,
                        repo.weight.value,
                        repo.measurements.value,
                        zone,
                        todayInTz(zone),
                    ),
                )
                if (suggested.isEmpty) return
                repo.setGoals { current ->
                    val next = suggested.copy(
                        targetWeightG = current.targetWeightG,
                        targetDateIso = current.targetDateIso,
                        targetSetDateIso = todayInTz(repo.zone()),
                        weeklyWeightChangeKg = current.weeklyWeightChangeKg,
                        hardCeilings = current.hardCeilings,
                    )
                    next.copy(
                        hardCeilings = next.hardCeilings.filter { next.limitValue(it) != null },
                    )
                }
            }

            is GoalsAdvice.Plateau -> {
                val calories = goals.dailyCalories ?: return
                val protein = goals.dailyProteinG ?: 0.0
                val fat = goals.dailyFatG ?: 0.0
                // Same guard as GoalSuggestions: a nudge must never push carbs
                // under the 130 g RDA or calories under the sex-specific floor.
                val floor = maxOf(
                    if (deps.profileRepo?.profile?.value?.sex == Sex.MALE) 1500.0 else 1200.0,
                    protein * 4 + fat * 9 + CARBS_RDA_G * 4,
                )
                val newCalories = (calories + advice.suggestedKcalDelta).coerceAtLeast(floor)
                val carbs = ((newCalories - protein * 4 - fat * 9) / 4.0).coerceAtLeast(CARBS_RDA_G)
                repo.setGoals { current ->
                    current.copy(
                        dailyCalories = newCalories,
                        dailyCarbsG = carbs,
                        targetSetDateIso = todayInTz(repo.zone()),
                    )
                }
            }
        }
        repo.updateSettings { it.copy(advisorMutedSignature = null) }
        _effects.trySend(NutritionEffect.GoalsUpdated(prior))
    }

    /** Advice-undo: puts back the exact goals captured before [applyAdvice]. */
    fun undoApplyAdvice(prior: NutritionGoals) {
        repo.setGoals { prior }
    }

    /** Hides the card until the advice cycle changes (goal anchor date). */
    fun dismissAdvice() {
        val advice = state.value.advisor ?: return
        val key = adviceCycleKey(advice, repo.goals.value) ?: return
        repo.updateSettings { it.copy(advisorMutedSignature = key) }
    }

    private fun adviceCycleKey(advice: GoalsAdvice, goals: NutritionGoals): String? =
        goals.targetSetDateIso?.let { "${if (advice is GoalsAdvice.Plateau) "plateau" else "recalibrate"}:$it" }

    companion object {
        const val KEY_DATE = "nutrition.date"
        const val KEY_OPEN_ACTION = "nutrition.openAction"
        private const val KEY_ADDING_MEAL = "nutrition.addingMeal"
        private const val KEY_ADDING_WATER = "nutrition.addingWater"
        private const val KEY_EDITING_MEAL_ID = "nutrition.editingMealId"

        /** IOM carbohydrate RDA — the brain's minimum glucose supply. */
        private const val CARBS_RDA_G = 130.0
    }
}
