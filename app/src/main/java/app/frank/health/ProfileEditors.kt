package app.frank.health

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import app.frank.R
import app.frank.nutrition.GRAMS_PER_KG
import app.frank.nutrition.NutritionFormats
import app.frank.nutrition.UNSET_WEIGHT_GRIP_G
import app.frank.nutrition.gramsToDisplay
import app.frank.nutrition.toGrams
import app.frank.nutrition.unitLabels
import app.frank.nutrition.weightUnitLabel
import app.frank.ui.AppTextField
import app.frank.ui.AppValueDialog
import app.frank.ui.DateFieldButton
import app.frank.ui.DropdownSelector
import app.frank.ui.ReadOnlySelectorField
import app.frank.ui.RulerPicker
import app.frank.ui.SelectorChevron
import app.frank.ui.WeightUnitRuler
import app.frank.ui.formatRulerValue
import app.frank.ui.rememberDraftTextFieldState
import app.frank.ui.snappedWeightDisplay
import app.frank.ui.uiLocale
import kotlinx.collections.immutable.toImmutableList
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

internal fun sexLabelRes(sex: Sex): Int = when (sex) {
    Sex.MALE -> R.string.profile_sex_male
    Sex.FEMALE -> R.string.profile_sex_female
    Sex.UNSPECIFIED -> R.string.profile_sex_unspecified
}

internal fun activityLabelRes(level: ActivityLevel): Int = when (level) {
    ActivityLevel.SEDENTARY -> R.string.profile_activity_sedentary
    ActivityLevel.LIGHTLY_ACTIVE -> R.string.profile_activity_light
    ActivityLevel.MODERATELY_ACTIVE -> R.string.profile_activity_moderate
    ActivityLevel.VERY_ACTIVE -> R.string.profile_activity_very
    ActivityLevel.EXTRA_ACTIVE -> R.string.profile_activity_extra
}

internal fun goalLabelRes(direction: GoalDirection): Int = when (direction) {
    GoalDirection.LOSE -> R.string.profile_goal_lose
    GoalDirection.MAINTAIN -> R.string.profile_goal_maintain
    GoalDirection.GAIN -> R.string.profile_goal_gain
}

internal fun dietStyleLabelRes(style: DietStyle): Int = when (style) {
    DietStyle.VEGETARIAN -> R.string.profile_diet_vegetarian
    DietStyle.VEGAN -> R.string.profile_diet_vegan
    DietStyle.PESCATARIAN -> R.string.profile_diet_pescatarian
    DietStyle.GLUTEN_FREE -> R.string.profile_diet_gluten_free
    DietStyle.LACTOSE_FREE -> R.string.profile_diet_lactose_free
}

@Composable
internal fun NameEditor(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    shape: Shape = TextFieldDefaults.roundedShape,
) {
    val focusManager = LocalFocusManager.current
    AppTextField(
        state = rememberDraftTextFieldState(value, onChange),
        label = label,
        singleLine = true,
        inputTransformation = InputTransformation.maxLengthTrim(MAX_NAME_LENGTH),
        // The field names a person: the keyboard starts each word capitalized,
        // like every other name field in the app. Only a hint — typed text is
        // never rewritten.
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Words,
            imeAction = ImeAction.Next,
        ),
        onKeyboardAction = { focusManager.moveFocus(FocusDirection.Down) },
        modifier = modifier,
        shape = shape,
    )
}

/** Ages beyond the plausible ceiling cannot be picked, and neither can today
 *  itself: a birth date of today yields no age ([HealthProfile.ageAt] rejects
 *  birth >= today), so the day grid stops at yesterday in the diary zone. */
@Composable
internal fun BirthDateEditor(
    value: LocalDate?,
    onChange: (LocalDate?) -> Unit,
    dateFormat: String?,
    zone: ZoneId,
    label: String,
    modifier: Modifier = Modifier,
    shape: Shape = TextFieldDefaults.roundedShape,
) {
    val today = LocalDate.now(zone)
    DateFieldButton(
        date = value,
        onDateChange = onChange,
        dateFormat = dateFormat,
        locale = uiLocale(),
        modifier = modifier.fillMaxWidth(),
        label = label,
        placeholder = stringResource(R.string.profile_not_set),
        minDate = today.minusYears(MAX_PLAUSIBLE_AGE.toLong()),
        maxDate = today.minusDays(1),
        shape = shape,
    )
}

@Composable
internal fun HeightEditor(
    value: Float?,
    lengthUnit: String,
    onChange: (Float?) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    tagPrefix: String = "height",
    precision: Double = 1.0,
    shape: Shape = TextFieldDefaults.roundedShape,
) {
    val locale = uiLocale()
    val heightValue = value?.let { NutritionFormats.heightRulerValue(it, lengthUnit, precision) }
    val display = heightValue?.let {
        NutritionFormats.formatHeightRuler(it, lengthUnit, locale, unitLabels(), precision)
    } ?: ""
    var showRuler by rememberSaveable { mutableStateOf(false) }
    RulerField(
        display = display,
        label = label,
        placeholder = stringResource(R.string.profile_not_set),
        tagPrefix = tagPrefix,
        modifier = modifier,
        shape = shape,
        expanded = showRuler,
        onOpen = { showRuler = true },
    )
    if (showRuler) {
        HeightRulerDialog(
            // An unset field has no value yet: the ruler starts at the same sensible
            // preview position it would show, but nothing is written until Done.
            value = heightValue ?: NutritionFormats.heightRulerValue(null, lengthUnit, precision),
            lengthUnit = lengthUnit,
            precision = precision,
            onChange = { v -> onChange(NutritionFormats.heightCmFromRuler(v, lengthUnit)) },
            onDismiss = { showRuler = false },
            label = label,
            tagPrefix = tagPrefix,
        )
    }
}

/** Read-only ruler trigger field: the shared [ReadOnlySelectorField] contract (single
 *  merged TalkBack button, no focusable inner field), tagged for the editor tests. */
@Composable
private fun RulerField(
    display: String,
    label: String,
    tagPrefix: String,
    expanded: Boolean,
    modifier: Modifier = Modifier,
    shape: Shape = TextFieldDefaults.roundedShape,
    placeholder: String? = null,
    onOpen: () -> Unit,
) {
    ReadOnlySelectorField(
        value = display,
        label = label,
        onClick = onOpen,
        placeholder = placeholder,
        shape = shape,
        modifier = modifier,
        overlayModifier = if (tagPrefix.isNotEmpty()) {
            Modifier.testTag("$tagPrefix-trigger")
        } else {
            Modifier
        },
        fieldModifier = if (tagPrefix.isNotEmpty()) {
            Modifier.testTag("$tagPrefix-field")
        } else {
            Modifier
        },
        trailingIcon = {
            SelectorChevron(
                expanded = expanded,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
    )
}

@Composable
private fun HeightRulerDialog(
    value: Double,
    lengthUnit: String,
    onChange: (Double) -> Unit,
    onDismiss: () -> Unit,
    label: String,
    tagPrefix: String,
    precision: Double = 1.0,
) {
    val locale = uiLocale()
    var pending by rememberSaveable { mutableDoubleStateOf(value) }
    AppValueDialog(
        onDismissRequest = onDismiss,
        title = label,
        confirmLabel = stringResource(R.string.action_done),
        onConfirm = { onChange(pending); onDismiss() },
    ) {
        RulerPicker(
            value = pending,
            onValueChange = { pending = it },
            step = precision,
            minValue = NutritionFormats.heightRulerRange(lengthUnit).start,
            maxValue = NutritionFormats.heightRulerRange(lengthUnit).endInclusive,
            tagPrefix = tagPrefix,
            parseValue = { t -> NutritionFormats.parseHeightRuler(t, lengthUnit) },
            editValue = { v ->
                NutritionFormats.formatHeightRulerEdit(
                    v,
                    lengthUnit,
                    locale,
                    precision
                )
            },
            contentDescription = label,
        )
    }
}

@Composable
internal fun WeightRecordField(
    valueKg: Float?,
    weightUnit: String,
    precision: Double,
    zone: ZoneId,
    locale: Locale,
    onSave: (grams: Double, iso: String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    tagPrefix: String = "weight",
    shape: Shape = TextFieldDefaults.roundedShape,
) {
    val display = valueKg?.let { kg ->
        "${
            formatRulerValue(
                gramsToDisplay(kg.toDouble() * 1000.0, weightUnit),
                precision,
                locale,
                pad = true
            )
        } ${weightUnitLabel(weightUnit, unitLabels())}"
    } ?: ""
    var showDialog by rememberSaveable { mutableStateOf(false) }
    RulerField(
        display = display,
        label = label,
        placeholder = stringResource(R.string.profile_not_set),
        tagPrefix = tagPrefix,
        modifier = modifier,
        shape = shape,
        expanded = showDialog,
        onOpen = { showDialog = true },
    )
    if (showDialog) {
        WeightRulerDialog(
            valueKg = valueKg?.toDouble(),
            weightUnit = weightUnit,
            precision = precision,
            zone = zone,
            label = label,
            tagPrefix = tagPrefix,
            onDismiss = { showDialog = false },
            onSave = { grams, iso ->
                onSave(grams, iso)
                showDialog = false
            },
        )
    }
}

/** The current-weight seed dialog: the shared ruler picker with no date or time —
 *  the seed row logs "now", and history add/edit with back-dating stays on the
 *  measurements screen's full editor. */
@Composable
private fun WeightRulerDialog(
    valueKg: Double?,
    weightUnit: String,
    precision: Double,
    zone: ZoneId,
    label: String,
    tagPrefix: String,
    onDismiss: () -> Unit,
    onSave: (grams: Double, iso: String) -> Unit,
) {
    // An unset weight starts at the typical-adult grip, nothing is written until
    // Save (the height contract).
    var pending by rememberSaveable {
        mutableStateOf(
            snappedWeightDisplay(
                valueKg?.times(GRAMS_PER_KG) ?: UNSET_WEIGHT_GRIP_G,
                weightUnit,
                precision,
            )
        )
    }
    AppValueDialog(
        onDismissRequest = onDismiss,
        title = label,
        confirmLabel = stringResource(R.string.action_save),
        onConfirm = {
            val iso = LocalDateTime.now(zone).atZone(zone).toInstant().toString()
            onSave(toGrams(pending, weightUnit), iso)
            onDismiss()
        },
    ) {
        WeightUnitRuler(
            value = pending,
            onValueChange = { pending = it },
            unitChoice = weightUnit,
            precision = precision,
            tagPrefix = "$tagPrefix-ruler",
            contentDescription = label,
        )
    }
}

@Composable
internal fun SexEditor(
    selected: Sex?,
    onSelect: (Sex?) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    shape: Shape = TextFieldDefaults.roundedShape,
    /** Required (onboarding): the field starts visually empty ("Not set" placeholder)
     *  and the menu offers only values the wizard gate accepts. The optional
     *  "Prefer not to say" entry stays on the profile screen, where sex is optional. */
    required: Boolean = false,
) {
    DropdownSelector(
        options = listOf(Sex.MALE, Sex.FEMALE).map { it to stringResource(sexLabelRes(it)) }
            .toImmutableList(),
        selected = selected?.takeIf { it != Sex.UNSPECIFIED },
        onSelect = onSelect,
        modifier = modifier.fillMaxWidth(),
        label = label,
        noneLabel = if (required) null else stringResource(sexLabelRes(Sex.UNSPECIFIED)),
        placeholder = if (required) stringResource(R.string.profile_not_set) else null,
        shape = shape,
    )
}

@Composable
internal fun ActivityEditor(
    selected: ActivityLevel?,
    onSelect: (ActivityLevel?) -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = TextFieldDefaults.roundedShape,
    required: Boolean = false,
) {
    DropdownSelector(
        options = ActivityLevel.entries.map { it to stringResource(activityLabelRes(it)) }
            .toImmutableList(),
        selected = selected,
        onSelect = onSelect,
        modifier = modifier.fillMaxWidth(),
        label = stringResource(R.string.profile_activity) +
            if (required) stringResource(R.string.field_required) else "",
        noneLabel = stringResource(R.string.profile_not_set),
        shape = shape,
    )
}

@Composable
internal fun DietStyleEditor(
    selected: DietStyle?,
    onSelect: (DietStyle?) -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = TextFieldDefaults.roundedShape,
) {
    DropdownSelector(
        options = DietStyle.entries.map { it to stringResource(dietStyleLabelRes(it)) }
            .toImmutableList(),
        selected = selected,
        onSelect = onSelect,
        modifier = modifier.fillMaxWidth(),
        label = stringResource(R.string.profile_diet),
        // Own "none" copy: the shared profile_not_set ("Not set") reads here as
        // "the person does not eat at all"; the field is about chosen
        // restrictions, so the blank value is "no restrictions".
        noneLabel = stringResource(R.string.profile_diet_none),
        shape = shape,
    )
}
