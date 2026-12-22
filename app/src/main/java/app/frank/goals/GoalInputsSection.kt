package app.frank.goals

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.frank.R
import app.frank.health.ActivityEditor
import app.frank.health.BirthDateEditor
import app.frank.health.HeightEditor
import app.frank.health.SexEditor
import app.frank.health.WeightRecordField
import app.frank.health.birthDate
import app.frank.nutrition.DisplayUnits
import app.frank.nutrition.MeasurementCatalog
import app.frank.nutrition.MeasurementEntry
import app.frank.nutrition.MeasurementFormat
import app.frank.nutrition.MetricKind
import app.frank.nutrition.NutritionFormats
import app.frank.nutrition.heightRulerStep
import app.frank.nutrition.maxByLoggedAt
import app.frank.nutrition.unitLabels
import app.frank.nutrition.weightRulerStep
import app.frank.ui.AppIconButton
import app.frank.ui.AppValueDialog
import app.frank.ui.ConnectedField
import app.frank.ui.ConnectedFieldGroup
import app.frank.ui.Dimens
import app.frank.ui.ReadOnlySelectorField
import app.frank.ui.RulerPicker
import app.frank.ui.SectionHeader
import app.frank.ui.snapToStep
import app.frank.ui.uiLocale
import kotlinx.collections.immutable.toImmutableList

/** Body inputs the goal formulas consume (goals editor and onboarding goals
 *  step). Every field writes through [GoalForm] and re-runs the suggestions, so
 *  changing any of them recalculates the goal live. */
@Composable
internal fun GoalInputsSection(
    form: GoalForm,
    modifier: Modifier = Modifier,
    onBodyFatCleared: ((entry: MeasurementEntry) -> Unit)? = null,
) {
    val profile by form.profileRepo.profile.collectAsStateWithLifecycle()
    val settings by form.repo.settings.collectAsStateWithLifecycle()
    val weight by form.repo.weight.collectAsStateWithLifecycle()
    val measurements by form.repo.measurements.collectAsStateWithLifecycle()
    val locale = uiLocale()
    val lengthUnit = NutritionFormats.lengthUnit(settings.lengthUnit, locale)
    val weightUnit = settings.weightUnit ?: "kg"
    val currentWeightKg =
        weight.maxByLoggedAt { it.loggedAtIso }?.let { (it.weightG / 1000.0).toFloat() }

    Column(
        modifier
            .fillMaxWidth()
            .testTag("goal-inputs")
    ) {
        SectionHeader(stringResource(R.string.calc_inputs_title))
        ConnectedFieldGroup(
            fields = listOf(
                ConnectedField(visible = true) { shape ->
                    SexEditor(
                        selected = profile.sex,
                        onSelect = { v -> form.updateProfile { it.copy(sex = v) } },
                        label = stringResource(R.string.profile_sex),
                        modifier = Modifier.fillMaxWidth(),
                        shape = shape,
                    )
                },
                ConnectedField(visible = true) { shape ->
                    BirthDateEditor(
                        value = birthDate(profile.birthDateIso),
                        label = stringResource(R.string.profile_birth_date),
                        onChange = { d -> form.updateProfile { it.copy(birthDateIso = d?.toString()) } },
                        dateFormat = settings.dateFormat,
                        zone = form.repo.zone(),
                        modifier = Modifier.fillMaxWidth(),
                        shape = shape,
                    )
                },
                ConnectedField(visible = true) { shape ->
                    HeightEditor(
                        value = profile.heightCm,
                        lengthUnit = lengthUnit,
                        precision = heightRulerStep(settings.heightPrecision),
                        label = stringResource(R.string.profile_height),
                        tagPrefix = "goal-height",
                        onChange = { v -> form.updateProfile { it.copy(heightCm = v) } },
                        modifier = Modifier.fillMaxWidth(),
                        shape = shape,
                    )
                },
                ConnectedField(visible = true) { shape ->
                    WeightRecordField(
                        valueKg = currentWeightKg,
                        weightUnit = weightUnit,
                        precision = weightRulerStep(settings.weightPrecision),
                        zone = form.repo.zone(),
                        locale = locale,
                        label = stringResource(R.string.profile_weight),
                        tagPrefix = "goal-weight",
                        onSave = form::logWeightRecord,
                        modifier = Modifier.fillMaxWidth(),
                        shape = shape,
                    )
                },
                ConnectedField(visible = true) { shape ->
                    BodyFatField(
                        permille = measurements
                            .filter { it.metric == MetricKind.BODY_FAT }
                            .maxByLoggedAt { it.loggedAtIso }
                            ?.value,
                        locale = locale,
                        onLog = form::logBodyFat,
                        onClear = {
                            form.clearBodyFat()?.let { removed -> onBodyFatCleared?.invoke(removed) }
                        },
                        shape = shape,
                    )
                },
                ConnectedField(visible = true) { shape ->
                    ActivityEditor(
                        selected = profile.activityLevel,
                        onSelect = { v -> form.updateProfile { it.copy(activityLevel = v) } },
                        modifier = Modifier.fillMaxWidth(),
                        shape = shape,
                    )
                },
            ).toImmutableList(),
            modifier = Modifier.padding(horizontal = Dimens.space16),
        )
    }
}

/** Read-only body-fat field: shows the latest measurement and opens the shared
 *  value dialog. Removal is the field's trailing icon, so the row stays a single
 *  connected field with no stray action under it. */
@Composable
private fun BodyFatField(
    permille: Double?,
    locale: java.util.Locale,
    onLog: (Double) -> Unit,
    onClear: (Double) -> Unit,
    shape: Shape,
) {
    var dialogOpen by rememberSaveable { mutableStateOf(false) }
    val spec = MeasurementCatalog.spec(MetricKind.BODY_FAT)
    // Body fat is a percentage — the length/weight halves of DisplayUnits are
    // irrelevant for it, they only matter for the mm/g metrics.
    val units = DisplayUnits(length = "cm", weight = "kg")

    ReadOnlySelectorField(
        value = permille?.let {
            MeasurementFormat.format(spec, it, units, locale, unitLabels())
        } ?: "",
        label = stringResource(R.string.metric_body_fat),
        placeholder = stringResource(R.string.profile_not_set),
        onClick = { dialogOpen = true },
        trailingIcon = {
            Icon(
                ImageVector.vectorResource(R.drawable.edit),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        trailingAction = if (permille != null) {
            {
                AppIconButton(
                    onClick = { onClear(permille) },
                    modifier = Modifier.testTag("goal-body-fat-remove"),
                ) {
                    Icon(
                        ImageVector.vectorResource(R.drawable.close),
                        contentDescription = stringResource(R.string.calc_body_fat_remove),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else null,
        overlayModifier = Modifier.testTag("goal-body-fat-row"),
        shape = shape,
        modifier = Modifier.fillMaxWidth(),
    )

    if (dialogOpen) {
        BodyFatDialog(
            initialPermille = permille,
            onDismiss = { dialogOpen = false },
            onSave = {
                onLog(it)
                dialogOpen = false
            },
        )
    }
}

@Composable
private fun BodyFatDialog(
    initialPermille: Double?,
    onDismiss: () -> Unit,
    onSave: (permille: Double) -> Unit,
) {
    val spec = MeasurementCatalog.spec(MetricKind.BODY_FAT)
    val units = DisplayUnits(length = "cm", weight = "kg")
    val step = MeasurementFormat.displayStep(spec, units)
    val minValue = MeasurementFormat.toDisplay(spec, spec.minValue, units)
    val maxValue = MeasurementFormat.toDisplay(spec, spec.maxValue, units)
    // An unset field has no value yet: the ruler starts at the typical-adult
    // preview grip, but nothing is written until Save (the height contract).
    var value by rememberSaveable {
        mutableStateOf(
            snapToStep(
                MeasurementFormat.toDisplay(
                    spec,
                    initialPermille ?: UNSET_BODY_FAT_GRIP_PERMILLE,
                    units,
                ),
                step,
                minValue,
                maxValue,
            ),
        )
    }

    AppValueDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.metric_body_fat),
        confirmLabel = stringResource(R.string.action_save),
        onConfirm = { onSave(MeasurementFormat.fromDisplay(spec, value, units)) },
    ) {
        RulerPicker(
            value = value,
            onValueChange = { value = it },
            step = step,
            minValue = minValue,
            maxValue = maxValue,
            tagPrefix = "goal-body-fat-ruler",
            contentDescription = stringResource(R.string.metric_body_fat),
        )
    }
}

/** Typical-adult preview grip for an unset body fat: shown only, never persisted
 *  until the dialog's Save. */
private const val UNSET_BODY_FAT_GRIP_PERMILLE = 250.0
