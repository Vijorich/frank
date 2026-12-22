package app.frank.goals

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import app.frank.R
import app.frank.ui.AppTextField
import app.frank.ui.formatRulerValue
import app.frank.ui.parseSnappedRulerValue
import app.frank.ui.uiLocale

/** Numeric text draft for an editor with no recorded value. Existing values keep the ruler UI. */
@Composable
internal fun NumericDraftField(
    state: TextFieldState,
    label: String,
    step: Double,
    minValue: Double,
    maxValue: Double,
    modifier: Modifier = Modifier,
    testTag: String? = null,
) {
    val text = state.text.toString()
    val valid = parseSnappedRulerValue(text, step, minValue, maxValue) != null
    val locale = uiLocale()
    AppTextField(
        state = state,
        label = label,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        isError = text.isNotBlank() && !valid,
        supportingText = when {
            text.isBlank() -> stringResource(R.string.field_value_required)
            !valid -> stringResource(
                R.string.ruler_invalid_range,
                formatRulerValue(minValue, step, locale),
                formatRulerValue(maxValue, step, locale),
            )
            else -> null
        },
        modifier = modifier.then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
    )
}
