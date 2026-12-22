package app.frank.goals

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.frank.R
import app.frank.health.FieldLabel
import app.frank.health.GoalDirection
import app.frank.nutrition.GoalLimit
import app.frank.nutrition.GRAMS_PER_KG
import app.frank.nutrition.NutritionFormats
import app.frank.nutrition.WeightPace
import app.frank.nutrition.formatQuantity
import app.frank.nutrition.formatWeight
import app.frank.nutrition.gramsToDisplay
import app.frank.nutrition.unitLabels
import app.frank.nutrition.weightRulerStep
import app.frank.nutrition.weightUnitLabel
import app.frank.ui.AppTextField
import app.frank.ui.CalloutInline
import app.frank.ui.ConnectedField
import app.frank.ui.ConnectedFieldGroup
import app.frank.ui.Dimens
import app.frank.ui.ReadOnlySelectorField
import app.frank.ui.SectionHeader
import app.frank.ui.VerticalDisclosure
import app.frank.ui.rememberDraftTextFieldState
import app.frank.ui.uiLocale
import kotlinx.collections.immutable.toImmutableList
import java.util.Locale
import kotlin.math.abs

@Composable
internal fun GoalWeightSection(form: GoalForm, modifier: Modifier = Modifier) {
    val profile by form.profileRepo.profile.collectAsStateWithLifecycle()
    val settings by form.repo.settings.collectAsStateWithLifecycle()
    val dateFormat = settings.dateFormat
    val locale = uiLocale()
    val labels = unitLabels()
    val weightUnit = settings.weightUnit ?: "kg"
    val goal = profile.goalDirection
    val weightGoal = goal == GoalDirection.LOSE || goal == GoalDirection.GAIN
    var dialogOpen by rememberSaveable { mutableStateOf(false) }

    Column(modifier.fillMaxWidth()) {
        ConnectedFieldGroup(
            fields = listOf(
                ConnectedField(visible = true) { shape ->
                    GoalEditor(
                        selected = profile.goalDirection,
                        onSelect = form::selectDirection,
                        shape = shape,
                    )
                },
                ConnectedField(visible = weightGoal) { shape ->
                    ReadOnlySelectorField(
                        value = form.targetWeightG?.let {
                            formatWeight(
                                it,
                                settings.weightUnit ?: "kg",
                                locale,
                                labels,
                                settings.weightPrecision,
                            )
                        } ?: "",
                        label = stringResource(R.string.goal_target_weight),
                        onClick = { dialogOpen = true },
                        overlayModifier = Modifier.testTag("goal-target-weight-row"),
                        trailingIcon = {
                            Icon(
                                ImageVector.vectorResource(R.drawable.edit),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = shape,
                    )
                },
            ).toImmutableList(),
        )
        if (weightGoal) {
            Column(Modifier.fillMaxWidth()) {
                Spacer(Modifier.height(Dimens.space8))
                FieldLabel(R.string.profile_goal_pace)
                WeightPaceEditor(
                    magnitudeKg = form.paceForSlider(),
                    onMagnitudeChange = form::setPace,
                    maxKg = form.sliderMaxKg,
                )
                val targetDate = form.targetDate
                if (targetDate != null) {
                    Text(
                        stringResource(
                            R.string.goal_target_date_value,
                            NutritionFormats.formatDate(targetDate.toString(), dateFormat, locale),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("goal-target-date-line"),
                    )
                }
                VerticalDisclosure(visible = form.hasRiskyPace()) {
                    Spacer(Modifier.height(Dimens.space8))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .testTag("goal-pace-warning")
                    ) {
                        // A chosen-but-risky pace is a warning, not an error: red is
                        // reserved for real errors and exceeded ceilings (DESIGN.md §3.1).
                        // The threshold is the same constant the check uses, written
                        // like the pace figure beside it.
                        PaceNoticeCard(
                            title = stringResource(R.string.goal_pace_risky_title),
                            message = stringResource(
                                R.string.goal_pace_risky_warning,
                                paceLimitText(form.maxWeeklyKg, weightUnit, locale),
                                weightUnitLabel(weightUnit, labels),
                            ),
                        )
                    }
                }
                // The pace slider must never look dead: when the calorie floor
                // overrides the selected pace, say so instead of silently
                // freezing every suggested field.
                val floorKcal = form.calorieFloorKcal
                val effective = form.effectivePaceKg?.let { abs(it) }
                val floorNote = if (floorKcal != null && effective != null) {
                    stringResource(
                        R.string.goal_pace_floor_note,
                        formatQuantity(floorKcal, locale, decimals = 0),
                        formatQuantity(effective, locale, decimals = 2),
                        stringResource(R.string.unit_kg),
                    )
                } else {
                    null
                }
                val floorTitle = if (floorKcal != null && effective != null) {
                    stringResource(R.string.goal_pace_floor_title)
                } else {
                    null
                }
                // Retain the last notice while the disclosure shrinks: a live null
                // would collapse an empty strip instead of fading the real card out.
                val retainedNotice = remember { mutableStateOf<Pair<String, String>?>(null) }
                if (floorTitle != null && floorNote != null) {
                    retainedNotice.value = floorTitle to floorNote
                }
                VerticalDisclosure(visible = floorNote != null) {
                    retainedNotice.value?.let { (title, message) ->
                        PaceNoticeCard(
                            title = title,
                            message = message,
                            modifier = Modifier
                                .padding(top = Dimens.space8)
                                .testTag("goal-pace-floor-note"),
                        )
                    }
                }
            }
        }

        if (form.isMinor && form.isWeightGoal) {
            Spacer(Modifier.height(Dimens.space8))
            Box(
                Modifier
                    .fillMaxWidth()
                    .testTag("goal-minor-warning")
            ) {
                CalloutInline(
                    stringResource(
                        R.string.goal_minor_warning,
                        paceLimitText(WeightPace.MAX_WEEKLY_KG_MINOR, weightUnit, locale),
                        weightUnitLabel(weightUnit, labels),
                    ),
                    container = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }
        }
    }

    if (dialogOpen) {
        // A stored target edits through the ruler; a goal with no weight yet opens
        // the typed draft — the dialog picks its editor from a null seed.
        TargetWeightDialog(
            initialGrams = form.targetWeightG ?: form.latestWeightG(),
            initialDate = form.targetDate,
            today = form.todayValue(),
            initialUnit = settings.weightUnit ?: "kg",
            precision = weightRulerStep(settings.weightPrecision),
            dateFormat = dateFormat,
            locale = locale,
            onDismiss = { dialogOpen = false },
            onSave = { grams, date ->
                form.commitTarget(grams, date)
                dialogOpen = false
            },
        )
    }
}

@Composable
internal fun GoalFieldsColumn(form: GoalForm, modifier: Modifier = Modifier) {
    // Water is opt-in: its goal field collapses out of the group while tracking
    // is off, and the stored value rides along untouched.
    val settings by form.repo.settings.collectAsStateWithLifecycle()
    Column(modifier) {
        ConnectedFieldGroup(
            fields = listOf(
                ConnectedField(visible = true) { shape ->
                    GoalField(
                        R.string.nutrition_calories,
                        R.string.unit_kcal,
                        value = { form.calories },
                        isError = { form.fieldInvalid(form.calories) },
                        shape = shape,
                        testTag = "goal-field-calories",
                    ) { form.setGoalField(GoalLimit.CALORIES, it) }
                },
                ConnectedField(visible = true) { shape ->
                    GoalField(
                        R.string.nutrition_protein,
                        R.string.unit_g,
                        value = { form.protein },
                        isError = { form.fieldInvalid(form.protein) },
                        shape = shape,
                        testTag = "goal-field-protein",
                    ) { form.protein = it }
                },
                ConnectedField(visible = true) { shape ->
                    GoalField(
                        R.string.nutrition_carbs,
                        R.string.unit_g,
                        value = { form.carbs },
                        isError = { form.fieldInvalid(form.carbs) },
                        shape = shape,
                    ) { form.carbs = it }
                },
                ConnectedField(visible = true) { shape ->
                    GoalField(
                        R.string.nutrition_fat,
                        R.string.unit_g,
                        value = { form.fat },
                        isError = { form.fieldInvalid(form.fat) },
                        shape = shape,
                        testTag = "goal-field-fat",
                    ) { form.fat = it }
                },
                ConnectedField(visible = true) { shape ->
                    GoalField(
                        R.string.nutrition_fiber,
                        R.string.unit_g,
                        value = { form.fiber },
                        isError = { form.fieldInvalid(form.fiber) },
                        shape = shape,
                    ) { form.fiber = it }
                },
                // Water is opt-in: the goal field is a tracking surface, so with
                // tracking off it collapses out of the group and the stored value
                // rides along untouched.
                ConnectedField(visible = settings.waterTrackingEnabled) { shape ->
                    GoalField(
                        R.string.nutrition_water,
                        R.string.unit_ml,
                        value = { form.water },
                        isError = { form.fieldInvalid(form.water) },
                        shape = shape,
                    ) { form.water = it }
                },
            ).toImmutableList(),
            modifier = Modifier.padding(horizontal = Dimens.space16),
        )
        SectionHeader(stringResource(R.string.nutrition_limits_title))
        ConnectedFieldGroup(
            fields = listOf(
                ConnectedField(visible = true) { shape ->
                    GoalField(
                        R.string.nutrition_sugar,
                        R.string.unit_g,
                        value = { form.sugar },
                        isError = { form.fieldInvalid(form.sugar) },
                        shape = shape,
                    ) { form.setGoalField(GoalLimit.SUGAR, it) }
                },
                ConnectedField(visible = true) { shape ->
                    GoalField(
                        R.string.nutrition_caffeine,
                        R.string.unit_mg,
                        value = { form.caffeine },
                        isError = { form.fieldInvalid(form.caffeine) },
                        shape = shape,
                    ) { form.setGoalField(GoalLimit.CAFFEINE, it) }
                },
                ConnectedField(visible = true) { shape ->
                    GoalField(
                        R.string.nutrition_sodium,
                        R.string.unit_mg,
                        value = { form.sodium },
                        isError = { form.fieldInvalid(form.sodium) },
                        shape = shape,
                    ) { form.setGoalField(GoalLimit.SODIUM, it) }
                },
            ).toImmutableList(),
            modifier = Modifier.padding(horizontal = Dimens.space16),
        )
    }
}

@Composable
private fun GoalField(
    labelRes: Int,
    unitRes: Int,
    // The draft and its validity are read by this field, so a keystroke
    // recomposes this field and not the column that lays the nine of them out.
    value: () -> String,
    isError: () -> Boolean,
    shape: androidx.compose.ui.graphics.Shape = androidx.compose.material3.TextFieldDefaults.roundedShape,
    testTag: String? = null,
    onChange: (String) -> Unit,
) {
    val invalid = isError()
    AppTextField(
        state = rememberDraftTextFieldState(value(), onChange),
        label = stringResource(labelRes),
        shape = shape,
        // Trailing slot, not a suffix: M3 suffixes collapse when the field is empty
        // and unfocused, which left e.g. an untouched Sodium card with no unit at all.
        trailingIcon = {
            Text(
                stringResource(unitRes),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        isError = invalid,
        supportingText = if (invalid) stringResource(R.string.goal_invalid_error) else null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier
            .fillMaxWidth()
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
    )
}

/** A weekly-pace threshold, stored in kg, converted to the user's weight unit and
 *  written like the pace figure beside it: at most two decimals, trailing zeros
 *  dropped, the locale's separator. The unit label is a separate argument to the
 *  sentence. */
private fun paceLimitText(limitKg: Float, unit: String, locale: Locale): String =
    formatQuantity(gramsToDisplay(limitKg.toDouble() * GRAMS_PER_KG, unit), locale, decimals = 2)
