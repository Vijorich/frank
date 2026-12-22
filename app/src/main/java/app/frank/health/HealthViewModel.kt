package app.frank.health

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.frank.nutrition.DayTotals
import app.frank.nutrition.Meal
import app.frank.nutrition.NutritionGoals
import app.frank.nutrition.NutritionSettings
import app.frank.nutrition.WeightEntry
import app.frank.nutrition.maxByLoggedAt
import app.frank.nutrition.sumMeals
import app.frank.nutrition.todayFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

@Immutable
data class HealthUiState(
    val profileName: String = "",
    val goals: NutritionGoals = NutritionGoals(),
    val latestWeight: WeightEntry? = null,
    val settings: NutritionSettings = NutritionSettings(),
    val today: String = "",
    val todayTotals: DayTotals = DayTotals(),
    val todayMealCount: Int = 0,
    val todayMeals: List<Meal> = emptyList(),
    val todayWaterMl: Int = 0,
    val nutritionWriteFailed: Boolean = false,
    val profileWriteFailed: Boolean = false,
    val avatarJpegBase64: String? = null,
)

class HealthViewModel(
    private val deps: HealthScreenDeps,
) : ViewModel() {

    private val nutritionRepo = deps.nutritionRepo
    private val today = nutritionRepo.todayFlow(viewModelScope)

    private val nutritionData = combine(
        deps.profileRepo.profile,
        nutritionRepo.weight,
        nutritionRepo.goals,
        nutritionRepo.settings,
    ) { profile, weight, goals, settings ->
        HealthNutritionData(profile, weight, goals, settings)
    }

    private val todayNutrition = combine(
        nutritionRepo.meals,
        nutritionRepo.water,
        today,
    ) { _, _, date ->
        val meals = nutritionRepo.mealsOn(date)
        val water = nutritionRepo.waterOn(date).sumOf { it.amountMl }
        HealthTodayData(
            date = date,
            totals = sumMeals(meals),
            mealCount = meals.size,
            meals = meals,
            waterMl = water,
        )
    }

    private val profileUi = combine(
        deps.uiPrefs.avatarJpegBase64,
        deps.uiPrefs.lastWriteFailed,
    ) { avatar, failed -> avatar to failed }

    val state: StateFlow<HealthUiState> = combine(
        nutritionData,
        todayNutrition,
        nutritionRepo.lastWriteFailed,
        deps.profileRepo.lastWriteFailed,
        profileUi,
    ) { n, t, nutritionFailed, profileFailed, (avatarJpegBase64, avatarFailed) ->
        HealthUiState(
            profileName = n.profile.name,
            goals = n.goals,
            latestWeight = n.weight.maxByLoggedAt { it.loggedAtIso },
            settings = n.settings,
            today = t.date,
            todayTotals = t.totals,
            todayMealCount = t.mealCount,
            todayMeals = t.meals,
            todayWaterMl = t.waterMl,
            nutritionWriteFailed = nutritionFailed,
            profileWriteFailed = profileFailed || avatarFailed,
            avatarJpegBase64 = avatarJpegBase64,
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),

        HealthUiState(
            profileName = deps.profileRepo.profile.value.name,
            goals = nutritionRepo.goals.value,
            latestWeight = nutritionRepo.weight.value.maxByLoggedAt { it.loggedAtIso },
            settings = nutritionRepo.settings.value,
            today = today.value,
            profileWriteFailed = deps.profileRepo.lastWriteFailed.value ||
                deps.uiPrefs.lastWriteFailed.value,
            avatarJpegBase64 = deps.uiPrefs.avatarJpegBase64.value,
        ),
    )

    suspend fun retryWrites() {
        nutritionRepo.retryWrite()
        deps.profileRepo.retryWrite()
        deps.uiPrefs.retryPersist()
    }
}

private data class HealthNutritionData(
    val profile: HealthProfile,
    val weight: List<WeightEntry>,
    val goals: NutritionGoals,
    val settings: NutritionSettings,
)

private data class HealthTodayData(
    val date: String,
    val totals: DayTotals,
    val mealCount: Int,
    val meals: List<Meal>,
    val waterMl: Int,
)
