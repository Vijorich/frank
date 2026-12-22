package app.frank.health

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.frank.nutrition.NutritionGoals
import app.frank.nutrition.NutritionSettings
import app.frank.nutrition.maxByLoggedAt
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@Immutable
data class ProfileDetailUiState(
    val profile: HealthProfile = HealthProfile(),
    val settings: NutritionSettings = NutritionSettings(),
    val goals: NutritionGoals = NutritionGoals(),
    val currentWeightKg: Float? = null,
    /** Local custom avatar bytes as base64; null/blank means the generated identicon. */
    val avatarJpegBase64: String? = null,
    /** The form is auto-save by design, so persistence success is the only feedback
     *  channel: a failing disk write must be visible on the editor itself. */
    val writeFailed: Boolean = false,
)

class ProfileDetailViewModel(
    private val deps: ProfileDetailScreenDeps,
) : ViewModel() {

    private data class ProfileMeta(
        val profile: HealthProfile,
        val avatarJpegBase64: String?,
        val writeFailed: Boolean,
    )

    private data class ProfileData(
        val settings: NutritionSettings,
        val goals: NutritionGoals,
        val currentWeightKg: Float?,
    )

    private val meta = combine(
        deps.profileRepo.profile,
        deps.profileRepo.lastWriteFailed,
        deps.uiPrefs.lastWriteFailed,
        deps.uiPrefs.avatarJpegBase64,
    ) { profile, profileFailed, avatarFailed, avatarJpegBase64 ->
        ProfileMeta(
            profile = profile,
            avatarJpegBase64 = avatarJpegBase64,
            writeFailed = profileFailed || avatarFailed,
        )
    }

    private val data = combine(
        deps.nutritionRepo.settings,
        deps.nutritionRepo.goals,
        deps.nutritionRepo.weight,
    ) { settings, goals, weight ->
        ProfileData(
            settings = settings,
            goals = goals,
            currentWeightKg = weight.maxByLoggedAt { it.loggedAtIso }
                ?.let { (it.weightG / 1000.0).toFloat() },
        )
    }

    val state: StateFlow<ProfileDetailUiState> = combine(meta, data) { m, d ->
        ProfileDetailUiState(
            profile = m.profile,
            settings = d.settings,
            goals = d.goals,
            currentWeightKg = d.currentWeightKg,
            avatarJpegBase64 = m.avatarJpegBase64,
            writeFailed = m.writeFailed,
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        ProfileDetailUiState(
            profile = deps.profileRepo.profile.value,
            settings = deps.nutritionRepo.settings.value,
            goals = deps.nutritionRepo.goals.value,
            currentWeightKg = deps.nutritionRepo.weight.value.maxByLoggedAt { it.loggedAtIso }
                ?.let { (it.weightG / 1000.0).toFloat() },
            avatarJpegBase64 = deps.uiPrefs.avatarJpegBase64.value,
            writeFailed = deps.profileRepo.lastWriteFailed.value ||
                deps.uiPrefs.lastWriteFailed.value,
        ),
    )

    fun retryWrite() {
        viewModelScope.launch {
            deps.profileRepo.retryWrite()
            deps.uiPrefs.retryPersist()
        }
    }

    fun updateProfile(transform: (HealthProfile) -> HealthProfile) {
        deps.profileRepo.update(transform)
    }

    fun logWeight(grams: Double, loggedAtIso: String) {
        deps.nutritionRepo.logWeight(grams, loggedAtIso)
    }

    fun setAvatarJpegBase64(base64: String?) {
        deps.uiPrefs.setAvatarJpegBase64(base64)
    }

    fun clearAvatar() {
        deps.uiPrefs.setAvatarJpegBase64(null)
    }
}
