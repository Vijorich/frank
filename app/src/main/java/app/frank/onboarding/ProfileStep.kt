package app.frank.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.frank.R
import app.frank.health.HealthProfileRepository
import app.frank.health.ProfileAvatarSection
import app.frank.health.ProfileBodySection
import app.frank.health.ProfileIdentitySection
import app.frank.health.ProfilePreferencesSection
import app.frank.health.rememberAvatarPicker
import app.frank.nutrition.NutritionFormats
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.NutritionSettings
import app.frank.nutrition.maxByLoggedAt
import app.frank.settings.UiPrefs
import app.frank.ui.ConnectedField
import app.frank.ui.ConnectedFieldGroup
import app.frank.ui.Dimens
import app.frank.ui.DropdownSelector
import app.frank.ui.heading
import app.frank.ui.uiLocale
import kotlinx.collections.immutable.toImmutableList

/** Onboarding's You page: profile photo actions plus the shared identity fields.
 *  Every edit writes through immediately, the same contract as Profile detail. */
@Composable
internal fun YouStep(
    profileRepo: HealthProfileRepository,
    nutritionRepo: NutritionRepository,
    uiPrefs: UiPrefs,
    onAvatarFailed: () -> Unit,
) {
    val profile by profileRepo.profile.collectAsStateWithLifecycle()
    val settings by nutritionRepo.settings.collectAsStateWithLifecycle()
    val avatarBase64 by uiPrefs.avatarJpegBase64.collectAsStateWithLifecycle()
    val pickAvatar = rememberAvatarPicker(
        onPicked = { encoded -> uiPrefs.setAvatarJpegBase64(encoded) },
        onError = onAvatarFailed,
    )

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.space16)
    ) {
        Text(
            stringResource(R.string.onb_profile_title),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.heading(),
        )
        Spacer(Modifier.height(Dimens.space8))
        Text(
            stringResource(R.string.onb_profile_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(Dimens.space16))
        ProfileAvatarSection(
            name = profile.name,
            imageBase64 = avatarBase64,
            onPick = pickAvatar,
            onRemove = { uiPrefs.setAvatarJpegBase64(null) },
            avatarSize = 64.dp,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(Dimens.space16))
        ProfileIdentitySection(
            profile = profile,
            dateFormat = settings.dateFormat,
            zone = nutritionRepo.zone(),
            onProfileChange = { transform -> profileRepo.update(transform) },
            modifier = Modifier.fillMaxWidth(),
            required = true,
        )
    }
}

/** Onboarding's Body page: unit pickers and the shared body fields/warnings. */
@Composable
internal fun BodyStep(
    profileRepo: HealthProfileRepository,
    nutritionRepo: NutritionRepository,
) {
    val profile by profileRepo.profile.collectAsStateWithLifecycle()
    val weight by nutritionRepo.weight.collectAsStateWithLifecycle()
    val settings by nutritionRepo.settings.collectAsStateWithLifecycle()
    val currentWeightKg =
        weight.maxByLoggedAt { it.loggedAtIso }?.let { (it.weightG / 1000.0).toFloat() }

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.space16)
    ) {
        Text(
            stringResource(R.string.onb_body_title),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.heading(),
        )
        Spacer(Modifier.height(Dimens.space8))
        Text(
            stringResource(R.string.onb_body_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(Dimens.space16))
        SubStepColumn {
            UnitPickers(nutritionRepo, settings)
            ProfileBodySection(
                profile = profile,
                settings = settings,
                currentWeightKg = currentWeightKg,
                zone = nutritionRepo.zone(),
                onProfileChange = { transform -> profileRepo.update(transform) },
                onLogWeight = { grams, iso -> nutritionRepo.logOnboardingWeight(grams, iso) },
                modifier = Modifier.fillMaxWidth(),
                required = true,
            )
        }
    }
}

/** Onboarding's Food preferences page: the shared diet/allergy/condition/like list
 *  editors. Allergies and conditions stay visible and override every preference. */
@Composable
internal fun FoodStep(
    profileRepo: HealthProfileRepository,
) {
    val profile by profileRepo.profile.collectAsStateWithLifecycle()

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.space16)
    ) {
        Text(
            stringResource(R.string.onb_food_title),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.heading(),
        )
        Spacer(Modifier.height(Dimens.space8))
        Text(
            stringResource(R.string.onb_food_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(Dimens.space16))
        ProfilePreferencesSection(
            profile = profile,
            onProfileChange = { transform -> profileRepo.update(transform) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** The wizard's only unit pickers: length and weight, one merged pair of fields
 *  above the body numbers they govern. The profile screen has none — units live
 *  in Diary settings there. */
@Composable
private fun UnitPickers(
    repo: NutritionRepository,
    settings: NutritionSettings,
) {
    val lengthUnit = NutritionFormats.lengthUnit(settings.lengthUnit, uiLocale())
    val weightUnit = settings.weightUnit ?: "kg"
    ConnectedFieldGroup(
        fields = listOf(
            ConnectedField(visible = true) { shape ->
                DropdownSelector(
                    options = listOf(
                        "cm" to stringResource(R.string.settings_length_cm),
                        "in" to stringResource(R.string.settings_length_in),
                    ).toImmutableList(),
                    selected = lengthUnit,
                    onSelect = { v ->
                        if (v != null) repo.updateSettings { it.copy(lengthUnit = v) }
                    },
                    label = stringResource(R.string.settings_length_unit),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("onb-length-unit"),
                    shape = shape,
                )
            },
            ConnectedField(visible = true) { shape ->
                DropdownSelector(
                    options = listOf(
                        "kg" to stringResource(R.string.settings_weight_unit_kg),
                        "lb" to stringResource(R.string.settings_weight_unit_lb),
                    ).toImmutableList(),
                    selected = weightUnit,
                    onSelect = { v ->
                        if (v != null) repo.updateSettings { it.copy(weightUnit = v) }
                    },
                    label = stringResource(R.string.weight_unit),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("onb-weight-unit"),
                    shape = shape,
                )
            },
        ).toImmutableList(),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun SubStepColumn(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Dimens.space16),
        content = { content() },
    )
}
