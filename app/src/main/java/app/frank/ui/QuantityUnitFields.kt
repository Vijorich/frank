package app.frank.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import app.frank.R
import app.frank.household.HouseholdRepository

/** How the pair sits in its host. */
enum class QuantityUnitLayout {
    /** Two full-width fields as a column: the form-dialog default. */
    STACKED,

    /** Two weighted columns in one row (the recipe ingredient editor). */
    SIDE_BY_SIDE,
}

/**
 * The quantity + unit pair every household editor asks for, with the one rule set
 * they were each restating: a decimal quantity field whose only error is an
 * unparseable entry (an empty field is a draft, not an error), and a free-text unit
 * capped by `MAX_UNIT_CHARS`.
 *
 * [parsedQuantity] is the host's own parse of [quantityState]'s text: the component
 * does not know how a quantity is read, only how the pair must react to it.
 */
@Composable
fun QuantityUnitFields(
    quantityState: TextFieldState,
    unitState: TextFieldState,
    parsedQuantity: Double?,
    modifier: Modifier = Modifier,
    quantityLabel: String = stringResource(R.string.shopping_field_quantity),
    unitLabel: String = stringResource(R.string.shopping_field_unit),
    quantityTag: String? = null,
    unitTag: String? = null,
    layout: QuantityUnitLayout = QuantityUnitLayout.STACKED,
    fieldShape: Shape = TextFieldDefaults.roundedShape,
) {
    val invalid = parsedQuantity == null && quantityState.text.isNotBlank()
    val error = if (invalid) stringResource(R.string.shopping_quantity_error) else null
    when (layout) {
        QuantityUnitLayout.STACKED -> Column(
            modifier,
            verticalArrangement = Arrangement.spacedBy(Dimens.space8),
        ) {
            QuantityField(
                state = quantityState,
                label = quantityLabel,
                tag = quantityTag,
                isError = invalid,
                errorText = error,
                shape = fieldShape,
                modifier = Modifier.fillMaxWidth(),
            )
            UnitField(
                state = unitState,
                label = unitLabel,
                tag = unitTag,
                shape = fieldShape,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        QuantityUnitLayout.SIDE_BY_SIDE -> Row(
            modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Dimens.space8),
        ) {
            QuantityField(
                state = quantityState,
                label = quantityLabel,
                tag = quantityTag,
                isError = invalid,
                errorText = error,
                shape = fieldShape,
                modifier = Modifier.weight(1f),
            )
            UnitField(
                state = unitState,
                label = unitLabel,
                tag = unitTag,
                shape = fieldShape,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun QuantityField(
    state: TextFieldState,
    label: String,
    tag: String?,
    isError: Boolean,
    errorText: String?,
    shape: Shape,
    modifier: Modifier = Modifier,
) {
    AppTextField(
        state = state,
        label = label,
        singleLine = true,
        isError = isError,
        supportingText = errorText,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        shape = shape,
        modifier = modifier.tagged(tag),
    )
}

@Composable
private fun UnitField(
    state: TextFieldState,
    label: String,
    tag: String?,
    shape: Shape,
    modifier: Modifier = Modifier,
) {
    AppTextField(
        state = state,
        label = label,
        singleLine = true,
        inputTransformation = InputTransformation.maxLengthTrim(HouseholdRepository.MAX_UNIT_CHARS),
        shape = shape,
        modifier = modifier.tagged(tag),
    )
}

private fun Modifier.tagged(tag: String?): Modifier =
    if (tag != null) testTag(tag) else this
