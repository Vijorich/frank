package app.frank.goals

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.frank.R
import app.frank.nutrition.MAX_PLAUSIBLE_WEIGHT_G
import app.frank.nutrition.MIN_PLAUSIBLE_WEIGHT_G
import app.frank.nutrition.gramsToDisplay
import app.frank.nutrition.toGrams
import app.frank.ui.AppTextButton
import app.frank.ui.AppValueDialog
import app.frank.ui.DateFieldButton
import app.frank.ui.Dimens
import app.frank.ui.WeightUnitRuler
import app.frank.ui.parseSnappedRulerValue
import app.frank.ui.requiredLabel
import app.frank.ui.snappedWeightDisplay
import java.time.LocalDate
import java.util.Locale

/**
 * The target-weight goal dialog: its date field (and the clear-date action) is the
 * same block in both of its entries, so there is one dialog.
 *
 * [initialGrams] `null` means the goal is unset: with no stored target there is no
 * grip to snap to, so the value comes from a typed draft instead of the ruler
 * (DESIGN.md §6.3). A set goal keeps the ruler, seeded at its stored weight.
 */
@Composable
internal fun TargetWeightDialog(
    initialGrams: Double?,
    initialDate: LocalDate?,
    today: LocalDate,
    initialUnit: String,
    precision: Double,
    dateFormat: String?,
    locale: Locale,
    onDismiss: () -> Unit,
    onSave: (grams: Double, date: LocalDate?) -> Unit,
) {
    val typedMode = initialGrams == null
    val minValue = gramsToDisplay(MIN_PLAUSIBLE_WEIGHT_G, initialUnit)
    val maxValue = gramsToDisplay(MAX_PLAUSIBLE_WEIGHT_G, initialUnit)
    // Saveable drafts: a dialled ruler value, a typed draft or a picked date
    // survives rotation. The ruler's cell never renders in typed mode; it stays at
    // the plausible floor so it is a real value if it ever does.
    var rulerValue by rememberSaveable {
        mutableStateOf(
            initialGrams?.let { snappedWeightDisplay(it, initialUnit, precision) } ?: minValue
        )
    }
    val draft = rememberSaveable(saver = TextFieldState.Saver) { TextFieldState() }
    var dateEpochDay by rememberSaveable { mutableStateOf(initialDate?.toEpochDay()) }
    val date = dateEpochDay?.let(LocalDate::ofEpochDay)
    // The ruler clamps to the plausible window; a typed draft must read inside the
    // same window before Save arms.
    val typed = parseSnappedRulerValue(draft.text.toString(), precision, minValue, maxValue)

    AppValueDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.goal_target_weight),
        confirmLabel = stringResource(R.string.action_save),
        confirmEnabled = !typedMode || typed != null,
        confirmTag = "goal-dialog-save",
        onConfirm = {
            if (typedMode) {
                typed?.let { onSave(toGrams(it, initialUnit), date) }
            } else {
                onSave(toGrams(rulerValue, initialUnit), date)
            }
        },
    ) {
        DateFieldButton(
            date = date,
            onDateChange = { dateEpochDay = it.toEpochDay() },
            dateFormat = dateFormat,
            locale = locale,
            label = stringResource(R.string.goal_target_date),
            placeholder = stringResource(R.string.goal_target_no_date),
            minDate = today,
        )
        if (date != null) {
            AppTextButton(
                onClick = { dateEpochDay = null },
                modifier = Modifier.testTag("goal-clear-date"),
            ) { Text(stringResource(R.string.goal_target_clear_date)) }
        }
        Spacer(Modifier.height(Dimens.space8))
        if (typedMode) {
            NumericDraftField(
                state = draft,
                label = requiredLabel(R.string.goal_target_weight),
                step = precision,
                minValue = minValue,
                maxValue = maxValue,
                testTag = "goal-ruler-value",
            )
        } else {
            WeightUnitRuler(
                value = rulerValue,
                onValueChange = { rulerValue = it },
                unitChoice = initialUnit,
                precision = precision,
                tagPrefix = "goal-ruler",
                contentDescription = stringResource(R.string.goal_target_weight),
            )
        }
    }
}
