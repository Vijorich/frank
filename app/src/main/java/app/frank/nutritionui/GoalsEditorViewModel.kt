package app.frank.nutritionui

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.frank.goals.GoalForm
import app.frank.goals.GoalOpeningBaseline
import app.frank.health.HealthProfileRepository
import app.frank.nutrition.GoalLimit
import app.frank.nutrition.GoalPace
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.todayInTz
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.time.LocalDate

private val goalsEditorJson = Json { ignoreUnknownKeys = true }

@Immutable
data class GoalsEditorUiState(
    val dirty: Boolean = false,
    val saveEnabled: Boolean = true,
    val discardOpen: Boolean = false,
    val saving: Boolean = false,
    val writeFailed: Boolean = false,
)

/** One-shot events the shell renders outside the state. */
sealed interface GoalsEditorEffect {
    /** Saved or discard confirmed; the shell navigates back. */
    data object NavigateBack : GoalsEditorEffect
}

/**
 * Goals editor state: owns the [GoalForm] draft, tracks dirty/valid through a
 * [snapshotFlow] (the shared goal widgets mutate the form directly), and mirrors
 * the draft into [SavedStateHandle] so an edited form survives process death —
 * the job `remember`/`rememberSaveable` could not do for this routed screen.
 */
class GoalsEditorViewModel(
    private val repo: NutritionRepository,
    profileRepo: HealthProfileRepository,
    private val savedState: SavedStateHandle,
) : ViewModel() {

    // internal: GoalForm is an internal goals/ type that must stay out of the public API
    internal val form: GoalForm =
        GoalForm(repo, profileRepo) { LocalDate.parse(todayInTz(repo.zone())) }.apply {
            savedState.get<String>(KEY_OPENING_BASELINE)?.let { raw ->
                runCatching { goalsEditorJson.decodeFromString<GoalOpeningBaseline>(raw) }
                    .getOrNull()
                    ?.let(::restoreOpeningBaseline)
            }
        }

    private var baseline: List<String?> = emptyList()

    private val _state = MutableStateFlow(GoalsEditorUiState())
    val state: StateFlow<GoalsEditorUiState> = _state

    private val _effects = Channel<GoalsEditorEffect>(Channel.BUFFERED)

    /** One-shot events; collect with Turbine in tests, `LaunchedEffect` in the shell. */
    val effects: Flow<GoalsEditorEffect> = _effects.receiveAsFlow()

    init {
        if (!savedState.contains(KEY_OPENING_BASELINE)) {
            savedState[KEY_OPENING_BASELINE] = goalsEditorJson.encodeToString(form.openingBaseline())
        }
        form.seedIfEmpty()
        baseline = form.signature()
        restoreDraft()
        viewModelScope.launch {
            snapshotFlow { form.signature() to form.hasInvalidFields() }
                .collect { (signature, invalid) ->
                    val dirty = signature != baseline
                    _state.update {
                        it.copy(
                            dirty = dirty,
                            saveEnabled = !invalid,
                            writeFailed = if (dirty) it.writeFailed else false,
                        )
                    }
                    if (dirty) persistDraft() else clearDraft()
                }
        }
    }

    /** Back navigation: a dirty draft asks for confirmation first. */
    fun requestLeave() {
        if (_state.value.dirty) {
            _state.update { it.copy(discardOpen = true) }
        } else {
            _effects.trySend(GoalsEditorEffect.NavigateBack)
        }
    }

    fun dismissDiscard() = _state.update { it.copy(discardOpen = false) }

    fun confirmDiscard() {
        // The entry-scoped VM may be re-entered after the pop animation, and the
        // screen can also stay in the back stack behind another route: reset the
        // in-memory form, not just the saved draft, or discarded edits come back.
        form.resetToStored()
        baseline = form.signature()
        _state.update {
            it.copy(discardOpen = false, dirty = false, saveEnabled = !form.hasInvalidFields())
        }
        clearDraft()
        _effects.trySend(GoalsEditorEffect.NavigateBack)
    }

    fun save() {
        if (_state.value.saving) return
        _state.update { it.copy(saving = true, writeFailed = false) }
        viewModelScope.launch {
            try {
                form.save()
                if (!form.flushAndCheckWrites()) {
                    _state.update { it.copy(saving = false, writeFailed = true) }
                    return@launch
                }
                baseline = form.signature()
                clearDraft()
                _state.update { it.copy(dirty = false, saving = false, writeFailed = false) }
                _effects.trySend(GoalsEditorEffect.NavigateBack)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(saving = false, writeFailed = true) }
            }
        }
    }

    private fun persistDraft() {
        savedState[KEY_HAS_DRAFT] = true
        savedState[KEY_CALORIES] = form.calories
        savedState[KEY_PROTEIN] = form.protein
        savedState[KEY_CARBS] = form.carbs
        savedState[KEY_FAT] = form.fat
        savedState[KEY_FIBER] = form.fiber
        savedState[KEY_SUGAR] = form.sugar
        savedState[KEY_CAFFEINE] = form.caffeine
        savedState[KEY_SODIUM] = form.sodium
        savedState[KEY_WATER] = form.water
        savedState[KEY_TARGET_WEIGHT_G] = form.targetWeightG
        savedState[KEY_TARGET_DATE_ISO] = form.targetDate?.toString()
        savedState[KEY_PACE_MAGNITUDE] = form.paceMagnitude
        savedState[KEY_SLIDER_MAX_KG] = form.sliderMaxKg
        savedState[KEY_CALORIE_FLOOR] = form.calorieFloorKcal
        savedState[KEY_EFFECTIVE_PACE] = form.effectivePaceKg
        savedState[KEY_HARD_CEILINGS] = form.hardCeilings.joinToString(",") { it.name }
    }

    private fun restoreDraft() {
        if (savedState.get<Boolean>(KEY_HAS_DRAFT) != true) return
        savedState.get<String>(KEY_CALORIES)?.let { form.calories = it }
        savedState.get<String>(KEY_PROTEIN)?.let { form.protein = it }
        savedState.get<String>(KEY_CARBS)?.let { form.carbs = it }
        savedState.get<String>(KEY_FAT)?.let { form.fat = it }
        savedState.get<String>(KEY_FIBER)?.let { form.fiber = it }
        savedState.get<String>(KEY_SUGAR)?.let { form.sugar = it }
        savedState.get<String>(KEY_CAFFEINE)?.let { form.caffeine = it }
        savedState.get<String>(KEY_SODIUM)?.let { form.sodium = it }
        savedState.get<String>(KEY_WATER)?.let { form.water = it }
        if (savedState.contains(KEY_TARGET_WEIGHT_G)) {
            form.targetWeightG = savedState.get<Double>(KEY_TARGET_WEIGHT_G)
        }
        if (savedState.contains(KEY_TARGET_DATE_ISO)) {
            form.targetDate = savedState.get<String>(KEY_TARGET_DATE_ISO)
                ?.let { iso -> runCatching { LocalDate.parse(iso) }.getOrNull() }
        }
        savedState.get<Float>(KEY_PACE_MAGNITUDE)?.let { form.paceMagnitude = it }
        savedState.get<Float>(KEY_SLIDER_MAX_KG)?.let { form.sliderMaxKg = it }
        if (savedState.contains(KEY_CALORIE_FLOOR)) {
            form.calorieFloorKcal = savedState.get(KEY_CALORIE_FLOOR)
        }
        if (savedState.contains(KEY_EFFECTIVE_PACE)) {
            form.effectivePaceKg = savedState.get(KEY_EFFECTIVE_PACE)
        }
        savedState.get<String>(KEY_HARD_CEILINGS)?.let { raw ->
            form.hardCeilings = raw
                .split(',')
                .mapNotNull { name -> runCatching { GoalLimit.valueOf(name) }.getOrNull() }
                .toSet()
        }
        form.paceMagnitude = GoalPace.clampMagnitude(form.paceMagnitude, form.sliderMaxKg)
    }

    private fun clearDraft() {
        savedState.remove<Boolean>(KEY_HAS_DRAFT)
    }

    companion object {
        const val KEY_HAS_DRAFT = "goals.draft"
        private const val KEY_OPENING_BASELINE = "goals.openingBaseline"
        private const val KEY_CALORIES = "goals.calories"
        private const val KEY_PROTEIN = "goals.protein"
        private const val KEY_CARBS = "goals.carbs"
        private const val KEY_FAT = "goals.fat"
        private const val KEY_FIBER = "goals.fiber"
        private const val KEY_SUGAR = "goals.sugar"
        private const val KEY_CAFFEINE = "goals.caffeine"
        private const val KEY_SODIUM = "goals.sodium"
        private const val KEY_WATER = "goals.water"
        private const val KEY_TARGET_WEIGHT_G = "goals.targetWeightG"
        private const val KEY_TARGET_DATE_ISO = "goals.targetDateIso"
        private const val KEY_PACE_MAGNITUDE = "goals.paceMagnitude"
        private const val KEY_SLIDER_MAX_KG = "goals.sliderMaxKg"
        private const val KEY_CALORIE_FLOOR = "goals.calorieFloor"
        private const val KEY_EFFECTIVE_PACE = "goals.effectivePace"
        private const val KEY_HARD_CEILINGS = "goals.hardCeilings"
    }
}
