package app.frank.nutritionui

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.frank.nutrition.DiarySearchFilter
import app.frank.nutrition.Meal
import app.frank.nutrition.MealHit
import app.frank.nutrition.MealItem
import app.frank.nutrition.NutritionSettings
import app.frank.nutrition.countDiaryHits
import app.frank.nutrition.filterDiaryHits
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import java.time.Instant
import java.time.ZoneId

/**
 * Diary search state: the query/filter trio (kept in [SavedStateHandle] so an
 * in-progress search survives process death) combined with the meal read-model.
 * Pure read screen — no store mutations, no one-shot effects.
 */
@Immutable
data class DiarySearchUiState(
    val query: String = "",
    val mealType: String = "all",
    val period: Int = 0,
    val zone: ZoneId,
    val dateFormat: String? = null,
    val hits: List<MealHit> = emptyList(),
    val total: Int = 0,
)

class DiarySearchViewModel(
    private val deps: DiarySearchScreenDeps,
    private val savedState: SavedStateHandle,
) : ViewModel() {

    private val repo = deps.repo

    private val query = MutableStateFlow(savedState.get<String>(KEY_QUERY).orEmpty())
    private val mealType = MutableStateFlow(savedState.get<String>(KEY_TYPE) ?: TYPE_ALL)
    private val period = MutableStateFlow(savedState.get<Int>(KEY_PERIOD) ?: PERIOD_ALL)

    private val mealsAndItems = combine(repo.meals, repo.mealItems) { meals, items ->
        meals to items
    }

    val state: StateFlow<DiarySearchUiState> = combine(
        mealsAndItems,
        repo.settings,
        query,
        mealType,
        period,
    ) { (meals, items), settings, query, mealType, period ->
        computeState(meals, items, settings, query, mealType, period)
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        // Every source is available synchronously (SavedStateHandle seeds the
        // filter trio, the repo read-models are loaded before the screen can
        // compose): the first frame must show the real hits — a defaulted
        // placeholder flashes an empty result list first.
        computeState(
            meals = repo.meals.value,
            items = repo.mealItems.value,
            settings = repo.settings.value,
            query = query.value,
            mealType = mealType.value,
            period = period.value,
        ),
    )

    private fun computeState(
        meals: List<Meal>,
        items: List<MealItem>,
        settings: NutritionSettings,
        query: String,
        mealType: String,
        period: Int,
    ): DiarySearchUiState {
        val filter = DiarySearchFilter(
            query = query.takeIf { it.isNotBlank() },
            mealType = mealType.takeIf { it != TYPE_ALL },
            days = period.takeIf { it != PERIOD_ALL },
        )
        val zone = repo.zone()
        val now = Instant.now()
        return DiarySearchUiState(
            query = query,
            mealType = mealType,
            period = period,
            zone = zone,
            dateFormat = settings.dateFormat,
            hits = filterDiaryHits(meals, zone, filter, now, mealItems = items),
            total = countDiaryHits(meals, zone, filter, now, mealItems = items),
        )
    }

    fun setQuery(value: String) {
        query.value = value
        savedState[KEY_QUERY] = value
    }

    fun setMealType(value: String) {
        mealType.value = value
        savedState[KEY_TYPE] = value
    }

    fun setPeriod(value: Int) {
        period.value = value
        savedState[KEY_PERIOD] = value
    }

    companion object {
        const val TYPE_ALL = "all"
        const val PERIOD_ALL = 0
        private const val KEY_QUERY = "diarySearch.query"
        private const val KEY_TYPE = "diarySearch.mealType"
        private const val KEY_PERIOD = "diarySearch.period"
    }
}
