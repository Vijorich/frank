package app.frank.health

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import app.frank.R
import app.frank.ui.AppTextButton
import app.frank.ui.AppTextField
import app.frank.ui.Dimens
import kotlinx.collections.immutable.ImmutableList

@Composable
internal fun FieldLabel(labelRes: Int) {
    // Single emitter container: label row plus the fixed spacing below it.
    Column {
        Text(stringResource(labelRes), style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(Dimens.space8))
    }
}

@Composable
internal fun ListEditor(
    titleRes: Int,
    items: ImmutableList<String>,
    modifier: Modifier = Modifier,
    /** Notified with each removed item so the host can offer an undo; the chip
     *  body is a familiar deselect gesture and must stay reversible. */
    onRemoved: ((item: String) -> Unit)? = null,
    onChange: (List<String>) -> Unit,
) {
    val input = rememberTextFieldState("")
    val removeLabel = stringResource(R.string.profile_remove_action)

    val atLimit = items.size >= MAX_PROFILE_LIST

    fun add() {
        if (atLimit) return
        val v = input.text.toString().trim().take(MAX_PROFILE_ITEM)
        if (v.isNotBlank() && items.none { it.equals(v, ignoreCase = true) }) onChange(items + v)
        input.clearText()
    }

    Column(modifier) {
        if (items.isNotEmpty()) {
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Dimens.space8),
            ) {
                items.forEach { item ->
                    InputChip(
                        selected = true,
                        onClick = {
                            onChange(items - item)
                            onRemoved?.invoke(item)
                        },
                        label = { Text(item) },
                        shapes = InputChipDefaults.shapes(),
                        trailingIcon = {
                            Icon(
                                ImageVector.vectorResource(R.drawable.close),
                                contentDescription = removeLabel,
                                modifier = Modifier.size(Dimens.iconSmall),
                            )
                        },
                        modifier = Modifier.minimumInteractiveComponentSize(),
                    )
                }
            }
            Spacer(Modifier.height(Dimens.space8))
        }
        val stackAddAction = LocalDensity.current.fontScale > 1.3f
        val addAction: @Composable (Modifier) -> Unit = { modifier ->
            // Containerless on purpose: the field's trailing slot is a low-emphasis
            // affordance, and a resting container there competes with the field
            // itself (M3 gives text buttons no resting container for exactly this).
            // The slot places wider-than-48dp content flush with the field's edge, so
            // [modifier] carries an end inset for the in-slot variant: without it the
            // ripple/state layer runs into the field's rounded corner (icons dodge
            // this only because the slot centers them inside a 48dp touch box).
            AppTextButton(
                onClick = { add() },
                enabled = !atLimit && input.text.isNotBlank(),
                modifier = modifier,
            ) { Text(stringResource(R.string.action_add)) }
        }
        AppTextField(
            state = input,
            singleLine = true,
            enabled = !atLimit,
            label = stringResource(titleRes),
            supportingText = if (atLimit) {
                stringResource(R.string.profile_list_limit, MAX_PROFILE_LIST)
            } else {
                null
            },
            inputTransformation = InputTransformation.maxLengthTrim(MAX_PROFILE_ITEM),
            // Each entry names a thing (an allergy, a food), so the keyboard
            // starts capitalized like the app's other name fields.
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Words,
                imeAction = ImeAction.Done,
            ),
            onKeyboardAction = { add() },
            // Inset the ripple from the field's rounded corner (the slot places
            // wider-than-48dp content flush with the field's edge otherwise).
            trailingIcon = if (stackAddAction) {
                null
            } else {
                { addAction(Modifier.padding(end = Dimens.space8)) }
            },
            // With a label on the field the placeholder only shows on focus; tests
            // (and any future caller) select the editor through this stable tag.
            modifier = Modifier
                .fillMaxWidth()
                .testTag("profileListField"),
        )
        if (stackAddAction) {
            Spacer(Modifier.height(Dimens.space4))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                addAction(Modifier)
            }
        }
    }
}
