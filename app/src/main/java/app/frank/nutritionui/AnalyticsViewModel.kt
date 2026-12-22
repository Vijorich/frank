package app.frank.nutritionui

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.frank.health.HealthProfile
import app.frank.health.HealthProfileRepository
import app.frank.nutrition.CALORIES
import app.frank.nutrition.CorrelationResult
import app.frank.nutrition.DailyBucket
import app.frank.nutrition.EnergyExpenditure
import app.frank.nutrition.GoalSuggestions
import app.frank.nutrition.Meal
import app.frank.nutrition.MeasurementEntry
import app.frank.nutrition.MetricKind
import app.frank.nutrition.NutritionGoals
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.NutritionSettings
import app.frank.nutrition.TdeeBreakdown
import app.frank.nutrition.WaterEntry
import app.frank.nutrition.WeightEntry
import app.frank.nutrition.GRAMS_PER_KG
import app.frank.nutrition.buildDailyBuckets
import app.frank.nutrition.dayCarries
import app.frank.nutrition.dayKeyOrNull
import app.frank.nutrition.diaryDayKey
import app.frank.nutrition.enabledMetricKinds
import app.frank.nutrition.maxByLoggedAt
import app.frank.nutrition.nutritionCorrelations
import app.frank.nutrition.todayFlow
import app.frank.nutrition.todayInTz
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

/** One immutable render state for the analytics screen. Text sections that need the
 *  resource locale stay in the content; everything data-heavy is computed here. */
@Immutable
data class AnalyticsUiState(
    val zone: ZoneId,
    val today: String,
    val startDate: String,
    val dateFormat: String?,
    val weekStartPref: Int?,
    val weightUnit: String?,
    val lengthUnitPref: String?,
    val enabledKinds: Set<MetricKind>,
    val buckets: List<DailyBucket>,
    val goals: NutritionGoals,
    val calorieGoal: Double?,
    val calorieDays: Int,
    val avgKcal: Int,
    val macroAverages: WindowMacroAverages,
    val correlations: List<CorrelationResult>,
    val weight: List<WeightEntry>,
    val measurements: List<MeasurementEntry>,
    val hasAnyData: Boolean,
    /** The TDEE view: formula prior blended with the adaptive weight-trend
     *  estimate and the wearable's total-calorie average. Null when there is
     *  nothing to estimate from (no height/weight, no history). */
    val expenditure: TdeeBreakdown? = null,
    /** Water is opt-in: while off the buckets carry no water and the narrative
     *  sections drop their water lines. */
    val waterTrackingEnabled: Boolean = false,
)

class AnalyticsViewModel(
    private val repo: NutritionRepository,
    private val profileRepo: HealthProfileRepository,
) : ViewModel() {

    private data class Raw(
        val meals: List<Meal>,
        val water: List<WaterEntry>,
        val weight: List<WeightEntry>,
        val measurements: List<MeasurementEntry>,
    )

    private val today: StateFlow<String> = repo.todayFlow(viewModelScope)

    /** Data pipeline: pure aggregation over the store flows. Runs OFF the main thread
     *  ([flowOn]) and fully decoupled from [dialogs] — opening an info dialog must not
     *  re-run the full bucket/correlation computation, which at 1-2 years of data is
     *  real work per emission. */
    private val data: StateFlow<AnalyticsUiState> = combine(
        combine(repo.meals, repo.water, repo.weight, repo.measurements, ::Raw),
        repo.goals,
        repo.settings,
        profileRepo.profile,
        today,
    ) { raw, goals, settings, profile, today ->
        computeData(raw, goals, settings, profile, today)
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), computeInitial())

    /** The initial value is COMPUTED, not a placeholder: the first frame (and every
     *  Robolectric screen test's waitForIdle) must show real derived data, while
     *  RE-computations run off the main thread via [data]'s flowOn. */
    private fun computeInitial(): AnalyticsUiState = computeData(
        Raw(
            repo.meals.value,
            repo.water.value,
            repo.weight.value,
            repo.measurements.value,
        ),
        repo.goals.value,
        repo.settings.value,
        profileRepo.profile.value,
        todayInTz(repo.zone()),
    )

    private fun computeData(
        raw: Raw,
        goals: NutritionGoals,
        settings: NutritionSettings,
        profile: HealthProfile,
        today: String,
    ): AnalyticsUiState {
        val zone = repo.zone()
        // Water-free buckets while tracking is off: a water-only day must not
        // count as logged, in the averages, the streaks or the digest — nor may
        // it stretch the window's start.
        val waterForBuckets = if (settings.waterTrackingEnabled) raw.water else emptyList()
        // Meals pin their diary day at log time (Meal.diaryDayKey); water, weight and
        // measurements keep following the current profile zone.
        val mealDays = raw.meals.mapNotNull { it.diaryDayKey(zone) }
        val otherDays = (waterForBuckets.map { it.loggedAtIso } +
            raw.weight.map { it.loggedAtIso } + raw.measurements.map { it.loggedAtIso })
            .mapNotNull { dayKeyOrNull(it, zone) }
        val firstDataDate = (mealDays + otherDays).minOrNull()
        // The window always runs up to today: an entry dated after today (legacy data —
        // the diary and measurement pickers refuse future dates now) must not push the
        // start past the end, which built an empty bucket list and crashed the sections
        // that read buckets.first()/last(). Clamping keeps every window honest: averages,
        // correlations and the digest never claim a future range.
        val startDate = minOf(firstDataDate ?: today, today)
        val buckets = buildDailyBuckets(raw.meals, waterForBuckets, startDate, today, zone)
        val calorieGoal = goals.dailyCalories?.takeIf { it > 0 }
        val calorieDays = buckets.count { it.calories > 0.0 }
        val macroAverages = WindowMacroAverages.of(buckets)
        val enabledKinds = settings.enabledMetricKinds()
        // The screen is meal analytics: two logged meals are the entry bar, and
        // body records alone (weight, measurements, water) must not open it —
        // they are a different data kind with their own surfaces, and a single
        // record is an anecdote, not a trend.
        val hasAnyData = raw.meals.size >= 2
        val correlations = run {
            val dailyKcal = buckets
                .filter { dayCarries(it.meals, CALORIES) }
                .associate { b -> LocalDate.parse(b.date).toEpochDay() to b.calories }
            val series = listOf(
                MetricKind.SLEEP_MINUTES,
                MetricKind.STEPS,
                MetricKind.ACTIVE_MINUTES,
            ).associateWith { kind ->
                raw.measurements.filter { it.metric == kind }.mapNotNull { m ->
                    dayKeyOrNull(m.loggedAtIso, zone)?.let { d ->
                        LocalDate.parse(d).toEpochDay() to m.value
                    }
                }.toMap()
            }
            nutritionCorrelations(dailyKcal, series)
        }
        val expenditure = EnergyExpenditure.blend(
            GoalSuggestions.formulaTdee(
                profile,
                raw.weight.maxByLoggedAt { it.loggedAtIso }
                    ?.let { (it.weightG / GRAMS_PER_KG).toFloat() },
                LocalDate.parse(today),
            ),
            EnergyExpenditure.inputFrom(raw.meals, raw.weight, raw.measurements, zone, today),
        )
        return AnalyticsUiState(
            zone = zone,
            today = today,
            startDate = startDate,
            dateFormat = settings.dateFormat,
            weekStartPref = settings.weekStart,
            weightUnit = settings.weightUnit,
            lengthUnitPref = settings.lengthUnit,
            enabledKinds = enabledKinds,
            buckets = buckets,
            goals = goals,
            calorieGoal = calorieGoal,
            calorieDays = calorieDays,
            avgKcal = if (calorieDays > 0) (buckets.sumOf { it.calories } / calorieDays).roundToInt() else 0,
            macroAverages = macroAverages,
            correlations = correlations,
            weight = raw.weight,
            measurements = raw.measurements,
            hasAnyData = hasAnyData,
            expenditure = expenditure,
            waterTrackingEnabled = settings.waterTrackingEnabled,
        )
    }

    val state: StateFlow<AnalyticsUiState> = data
}
