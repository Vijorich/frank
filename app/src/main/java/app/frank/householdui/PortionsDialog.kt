package app.frank.householdui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import app.frank.R
import app.frank.household.HouseholdRepository
import app.frank.ui.AppButton
import app.frank.ui.AppTextButton
import app.frank.ui.AppTextField
import app.frank.ui.Dimens
import app.frank.ui.uiLocale

/** Shared description + portions + note dialog for a menu-plan slot. */
@Composable
internal fun PortionsDialog(
    @StringRes titleRes: Int,
    slotLabel: String,
    initialDescription: String,
    @StringRes confirmRes: Int,
    tagPrefix: String,
    confirmTag: String,
    stateKey: Any,
    onConfirm: (description: String, portions: Int, note: String?) -> Unit,
    onDismiss: () -> Unit,
    maxPortions: Int? = null,
    initialPortions: String = "1",
    /** Product plan entries have no nutrition scaling: hide the portions input
     *  rather than pretending its count changes anything. */
    showPortions: Boolean = true,
    dialogTag: String? = null,
    extraAction: (@Composable () -> Unit)? = null,
) {
    val descriptionState = rememberSaveable(stateKey, saver = TextFieldState.Saver) {
        TextFieldState(initialDescription)
    }
    val portionsState = rememberSaveable(stateKey, saver = TextFieldState.Saver) {
        TextFieldState(initialPortions)
    }
    val description = descriptionState.text.toString()
    val portions = portionsState.text.toString()
    val parsed = if (showPortions) {
        portions.trim().toIntOrNull()?.takeIf {
            it >= 1 && (maxPortions == null || it <= maxPortions)
        }
    } else {
        1
    }
    val portionsInvalid = showPortions && portions.isNotBlank() && parsed == null
    val note = parsed?.takeIf { showPortions && it != 1 }?.let {
        pluralStringResource(
            R.plurals.menu_plan_ghost_portions_note,
            it,
            HouseholdRepository.formatQuantity(it.toDouble(), uiLocale()),
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(titleRes)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    slotLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(Dimens.space8))
                AppTextField(
                    state = descriptionState,
                    label = stringResource(R.string.nutrition_meal_description),
                    singleLine = true,
                    // Names a meal, like the meal dialog's description field:
                    // the keyboard starts capitalized.
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("${tagPrefix}DescriptionField"),
                )
                if (showPortions) {
                    Spacer(Modifier.height(Dimens.space8))
                    AppTextField(
                        state = portionsState,
                        label = stringResource(R.string.menu_plan_ghost_field_portions),
                        singleLine = true,
                        isError = portionsInvalid,
                        supportingText = if (portionsInvalid) {
                            stringResource(R.string.menu_plan_ghost_portions_error)
                        } else {
                            null
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("${tagPrefix}PortionsField"),
                    )
                }
                if (extraAction != null) {
                    Spacer(Modifier.height(Dimens.space8))
                    extraAction()
                }
            }
        },
        confirmButton = {
            AppButton(
                onClick = { onConfirm(description.trim(), parsed ?: 1, note) },
                enabled = description.isNotBlank() && parsed != null,
                modifier = Modifier.testTag(confirmTag),
            ) { Text(stringResource(confirmRes)) }
        },
        dismissButton = {
            AppTextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
        modifier = dialogTag?.let { Modifier.testTag(it) } ?: Modifier,
    )
}
