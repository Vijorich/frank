package app.frank.health

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import app.frank.R
import app.frank.nutrition.NutritionFormats
import app.frank.nutrition.NutritionGoals
import app.frank.nutrition.NutritionSettings
import app.frank.nutrition.formatWeight
import app.frank.nutrition.heightRulerStep
import app.frank.nutrition.unitLabels
import app.frank.nutrition.weightRulerStep
import app.frank.nutrition.MAX_PLAUSIBLE_WEIGHT_G
import app.frank.nutrition.MIN_PLAUSIBLE_WEIGHT_G
import app.frank.nutrition.WeightStats
import app.frank.ui.CalloutInline
import app.frank.ui.ConnectedField
import app.frank.ui.ConnectedFieldGroup
import app.frank.ui.Dimens
import app.frank.ui.ReadOnlySelectorField
import app.frank.ui.uiLocale
import kotlinx.collections.immutable.toImmutableList
import java.time.ZoneId
import java.util.Locale

/** Shared profile field sections — the single wiring of profile editors to the
 *  store transform. Both the profile screen and the onboarding profile step
 *  render these; the screen adds section headers and the Goal link row
 *  (onboarding passes [ProfileBodySection] no goal data).
 *
 *  Every field writes through [onProfileChange] immediately (the store debounces
 *  persistence); there is no draft state by design. Weight is the read-only
 *  trigger field that opens the shared log dialog everywhere. */

@Composable
internal fun ProfileIdentitySection(
    profile: HealthProfile,
    dateFormat: String?,
    zone: ZoneId,
    onProfileChange: ((HealthProfile) -> HealthProfile) -> Unit,
    modifier: Modifier = Modifier,
    required: Boolean = false,
    /** The profile screen edits the name from the header's overflow menu; onboarding
     *  keeps the inline name field as its first step. */
    includeName: Boolean = true,
) {
    val requiredSuffix = if (required) stringResource(R.string.field_required) else ""
    ConnectedFieldGroup(
        fields = buildList {
            if (includeName) {
                add(
                    ConnectedField(visible = true) { shape ->
                        NameEditor(
                            value = profile.name,
                            label = stringResource(R.string.profile_name) + requiredSuffix,
                            onChange = { v -> onProfileChange { it.copy(name = v) } },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("profileNameField"),
                            shape = shape,
                        )
                    }
                )
            }
            add(
                ConnectedField(visible = true) { shape ->
                    BirthDateEditor(
                        value = birthDate(profile.birthDateIso),
                        label = stringResource(R.string.profile_birth_date) + requiredSuffix,
                        onChange = { d -> onProfileChange { it.copy(birthDateIso = d?.toString()) } },
                        dateFormat = dateFormat,
                        zone = zone,
                        modifier = Modifier.fillMaxWidth(),
                        shape = shape,
                    )
                }
            )
            add(
                ConnectedField(visible = true) { shape ->
                    SexEditor(
                        selected = profile.sex,
                        onSelect = { v -> onProfileChange { it.copy(sex = v) } },
                        label = stringResource(R.string.profile_sex) + requiredSuffix,
                        required = required,
                        modifier = Modifier.fillMaxWidth(),
                        shape = shape,
                    )
                }
            )
        }.toImmutableList(),
        modifier = modifier,
    )
}

@Composable
internal fun ProfileBodySection(
    profile: HealthProfile,
    settings: NutritionSettings,
    currentWeightKg: Float?,
    zone: ZoneId,
    onProfileChange: ((HealthProfile) -> HealthProfile) -> Unit,
    onLogWeight: (grams: Double, iso: String) -> Unit,
    modifier: Modifier = Modifier,
    goals: NutritionGoals? = null,
    onOpenGoals: () -> Unit = {},
    required: Boolean = false,
) {
    val locale = uiLocale()
    val lengthUnit = NutritionFormats.lengthUnit(settings.lengthUnit, locale)
    val weightUnit = settings.weightUnit ?: "kg"
    val requiredSuffix = if (required) stringResource(R.string.field_required) else ""
    // The body-value warnings live here: inline, tertiary accent (never error: a
    // stated goal the numbers contradict is a heads-up, not a failure; DESIGN.md
    // §3.1). The decision is the pure [bodyWarnings]; the composable only renders it.
    val warnings = bodyWarnings(profile, currentWeightKg)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Dimens.space12)) {
        if (BodyWarning.UNDERWEIGHT_LOSE_GOAL in warnings) {
            CalloutInline(
                message = stringResource(R.string.profile_warn_underweight_lose),
                modifier = Modifier.testTag("profileWarnUnderweightLose"),
            )
        }
        if (BodyWarning.IMPLAUSIBLE in warnings) {
            CalloutInline(
                message = stringResource(R.string.profile_warn_implausible),
                modifier = Modifier.testTag("profileWarnImplausible"),
            )
        }
        ConnectedFieldGroup(
            fields = buildList {
                add(
                    ConnectedField(visible = true) { shape ->
                        HeightEditor(
                            value = profile.heightCm,
                            lengthUnit = lengthUnit,
                            precision = heightRulerStep(settings.heightPrecision),
                            label = stringResource(R.string.profile_height) + requiredSuffix,
                            onChange = { v -> onProfileChange { it.copy(heightCm = v) } },
                            modifier = Modifier.fillMaxWidth(),
                            shape = shape,
                        )
                    }
                )
                add(
                    ConnectedField(visible = true) { shape ->
                        WeightRecordField(
                            valueKg = currentWeightKg,
                            weightUnit = weightUnit,
                            precision = weightRulerStep(settings.weightPrecision),
                            zone = zone,
                            locale = locale,
                            label = stringResource(R.string.profile_weight) + requiredSuffix,
                            onSave = onLogWeight,
                            modifier = Modifier.fillMaxWidth(),
                            shape = shape,
                        )
                    }
                )
                add(
                    ConnectedField(visible = true) { shape ->
                        ActivityEditor(
                            selected = profile.activityLevel,
                            onSelect = { v -> onProfileChange { it.copy(activityLevel = v) } },
                            required = required,
                            modifier = Modifier.fillMaxWidth(),
                            shape = shape,
                        )
                    }
                )
                // Showcase row: the goal is edited on its own screen (the form
                // recomputes suggestions) — here it is a read-only link with a chevron.
                if (goals != null) {
                    add(
                        ConnectedField(visible = true) { shape ->
                            GoalLinkRow(
                                profile = profile,
                                goals = goals,
                                weightUnit = weightUnit,
                                weightPrecision = settings.weightPrecision,
                                locale = locale,
                                onOpen = onOpenGoals,
                                shape = shape,
                            )
                        }
                    )
                }
            }.toImmutableList(),
            modifier = Modifier,
        )
    }
}

/** The body-value warnings, as a pure decision so a test pins both behaviours
 *  without rendering the section. */
internal enum class BodyWarning { UNDERWEIGHT_LOSE_GOAL, IMPLAUSIBLE }

internal fun bodyWarnings(
    profile: HealthProfile,
    currentWeightKg: Float?,
): Set<BodyWarning> {
    val warnings = mutableSetOf<BodyWarning>()
    val bmi = currentWeightKg?.let {
        WeightStats.bmi(it.toDouble() * 1000.0, profile.heightCm?.toDouble())
    }
    if (profile.goalDirection == app.frank.health.GoalDirection.LOSE &&
        bmi != null && WeightStats.bmiCategory(bmi) == WeightStats.BmiCategory.UNDER
    ) {
        warnings += BodyWarning.UNDERWEIGHT_LOSE_GOAL
    }
    val heightBad = profile.heightCm?.let {
        it < NutritionFormats.HEIGHT_RULER_CM_MIN || it > NutritionFormats.HEIGHT_RULER_CM_MAX
    } == true
    val weightBad = currentWeightKg?.let {
        val grams = it * 1000.0
        grams < MIN_PLAUSIBLE_WEIGHT_G || grams > MAX_PLAUSIBLE_WEIGHT_G
    } == true
    if (heightBad || weightBad) warnings += BodyWarning.IMPLAUSIBLE
    return warnings
}

@Composable
internal fun ProfilePreferencesSection(
    profile: HealthProfile,
    onProfileChange: ((HealthProfile) -> HealthProfile) -> Unit,
    modifier: Modifier = Modifier,
    /** The screen's undo surface: invoked with the removed item and a closure that
     *  re-adds it (reads the live profile, so nothing added meanwhile is lost). */
    onItemRemoved: ((item: String, undo: () -> Unit) -> Unit)? = null,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Dimens.space16)) {
        DietStyleEditor(
            selected = profile.dietStyle,
            onSelect = { v -> onProfileChange { it.copy(dietStyle = v) } },
            modifier = Modifier.fillMaxWidth(),
        )
        profileListFields.forEach { field ->
            ListEditor(
                field.labelRes,
                items = field.select(profile).toImmutableList(),
                modifier = Modifier.fillMaxWidth(),
                onRemoved = { item ->
                    // The undo re-reads the live profile, so nothing added
                    // meanwhile is lost with the restored item.
                    onItemRemoved?.invoke(item) {
                        onProfileChange { p -> field.update(p, field.select(p) + item) }
                    }
                },
            ) { items ->
                onProfileChange { field.update(it, items) }
            }
        }
    }
}

@Composable
private fun GoalLinkRow(
    profile: HealthProfile,
    goals: NutritionGoals,
    weightUnit: String,
    weightPrecision: Double?,
    locale: Locale,
    onOpen: () -> Unit,
    shape: Shape,
) {
    val direction = profile.goalDirection?.let { stringResource(goalLabelRes(it)) } ?: ""
    val labels = unitLabels()
    val target = goals.targetWeightG?.let {
        formatWeight(it, weightUnit, locale, labels, weightPrecision)
    }
    val value = when {
        direction.isBlank() -> ""
        target != null -> stringResource(R.string.profile_goal_value_with_target, direction, target)
        else -> direction
    }
    ReadOnlySelectorField(
        value = value,
        label = stringResource(R.string.profile_goal),
        onClick = onOpen,
        placeholder = stringResource(R.string.profile_not_set),
        overlayModifier = Modifier.testTag("profile-goal-row"),
        trailingIcon = {
            Icon(
                ImageVector.vectorResource(R.drawable.chevron_right),
                contentDescription = null,
            )
        },
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
    )
}

