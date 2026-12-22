package app.frank.nutritionui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import app.frank.R
import app.frank.nutrition.parseLocalizedNumber
import app.frank.ui.AppTextField
import app.frank.ui.ConnectedField
import app.frank.ui.ConnectedFieldGroup
import app.frank.ui.Dimens
import kotlinx.collections.immutable.toImmutableList

/**
 * The eight nutrient field drafts of one meal editor, addressed by [MealMacroField]:
 * the one field-to-state mapping both editors share. A field added to [MealMacroField]
 * is therefore addressable everywhere the holder is (the groups, the item-sum refill,
 * the recall, the dirty baseline, the save) without touching any of them.
 */
internal class MealMacroFields(
    private val states: Map<MealMacroField, TextFieldState>,
) {
    operator fun get(field: MealMacroField): TextFieldState = states.getValue(field)

    /** The field's current text: what the dirty baseline and the save read. */
    fun text(field: MealMacroField): String = states.getValue(field).text.toString()

    /** Every field's text, keyed by field. */
    fun texts(): Map<MealMacroField, String> = MealMacroField.entries.associateWith(::text)

    /** A generated refill: the field is replaced wholesale, cursor at the end. */
    fun setText(field: MealMacroField, value: String) {
        states.getValue(field).setTextAndPlaceCursorAtEnd(value)
    }

    /** The field's own error: exactly the Save/Add gate's condition, so a too-high
     *  number reads as an error instead of only greying the button out. */
    fun invalid(field: MealMacroField): Boolean = mealFieldInvalid(text(field), field.spec.max)

    val hasError: Boolean get() = MealMacroField.entries.any(::invalid)

    /** True when any field's text deviates from [seeded]: the dirty baseline. Keyed
     *  by field, so reordering the groups can never change what "edited" means. */
    fun differsFrom(seeded: Map<MealMacroField, String>): Boolean =
        MealMacroField.entries.any { text(it) != seeded[it].orEmpty() }
}

/**
 * The nutrient drafts of one editor, each saveable on its own so a rotation keeps
 * text, cursor and undo history.
 *
 * The eight calls are explicit on purpose: `rememberSaveable` derives its registry
 * key from the enclosing group, so a loop (or a lambda per field) would hand every
 * iteration the same key and only the first field would restore.
 */
@Composable
internal fun rememberMealMacroFields(
    input: Any?,
    seed: (MealMacroField) -> String,
): MealMacroFields = MealMacroFields(
    mapOf(
        MealMacroField.Calories to rememberMealField(seed(MealMacroField.Calories), input),
        MealMacroField.Protein to rememberMealField(seed(MealMacroField.Protein), input),
        MealMacroField.Carbs to rememberMealField(seed(MealMacroField.Carbs), input),
        MealMacroField.Fat to rememberMealField(seed(MealMacroField.Fat), input),
        MealMacroField.Fiber to rememberMealField(seed(MealMacroField.Fiber), input),
        MealMacroField.Sugar to rememberMealField(seed(MealMacroField.Sugar), input),
        MealMacroField.Caffeine to rememberMealField(seed(MealMacroField.Caffeine), input),
        MealMacroField.Sodium to rememberMealField(seed(MealMacroField.Sodium), input),
    ),
)

/**
 * The two nutrient groups every meal editor renders, in the diary ladder's order:
 * kcal, protein, carbs, fat as one connected group, then a gap, then fiber, sugar,
 * sodium, caffeine. All eight are always on screen — the former "More nutrients"
 * disclosure hid the secondary four behind a tap while the diary ladder one scroll
 * away showed them all, so the form read as if a meal carried four numbers.
 *
 * Enter walks down the whole chain and the last field (caffeine) closes the keyboard
 * instead of committing: both forms continue below their numbers, so a keyboard Done
 * that saved mid-entry would push a half-typed draft past the Save gate.
 *
 * [tagFor] is the only thing the two editors disagree about (the meal tags name the
 * meal's totals, the item tags name one row). [inputTransformation] is optional: the
 * meal dialog marks a hand-typed field so a generated item sum cannot overwrite it,
 * and the item editor has no generated refill to protect. The error rule is not a
 * parameter: a field is in error exactly when its text is not a non-negative number
 * within the spec's bound, which is the gate's own condition in both editors.
 */
@Composable
internal fun MealMacroGroups(
    states: MealMacroFields,
    tagFor: (MealFieldSpec) -> String,
    inputTransformation: ((MealMacroField) -> InputTransformation?)? = null,
) {
    // Read inside the host's own window: an outer capture would steer the window the
    // dialog replaced.
    val focusManager = LocalFocusManager.current
    val enterNext: () -> Unit = { focusManager.moveFocus(FocusDirection.Down) }
    val closeKeyboard: () -> Unit = { focusManager.clearFocus() }
    // One column, so a host that spaces its own children (the item editor's
    // `spacedBy`) cannot insert a second gap between the two groups.
    Column {
        ConnectedFieldGroup(
            fields = PRIMARY_MEAL_FIELDS.map { spec ->
                ConnectedField(visible = true) { shape ->
                    ConnectedNumberField(
                        states[spec.field], spec.labelRes,
                        states.invalid(spec.field), spec.max,
                        spec.unitRes, tagFor(spec),
                        shape, ImeAction.Next, enterNext,
                        inputTransformation = inputTransformation?.invoke(spec.field),
                    )
                }
            }.toImmutableList(),
        )
        // A separate group, not a continuation: the gap states that these are the
        // secondary numbers.
        Spacer(Modifier.height(Dimens.space12))
        ConnectedFieldGroup(
            fields = SECONDARY_MEAL_FIELDS.map { spec ->
                val last = spec.field == MealMacroField.Caffeine
                ConnectedField(visible = true) { shape ->
                    ConnectedNumberField(
                        states[spec.field], spec.labelRes,
                        states.invalid(spec.field), spec.max,
                        spec.unitRes, tagFor(spec),
                        shape,
                        if (last) ImeAction.Done else ImeAction.Next,
                        if (last) closeKeyboard else enterNext,
                        inputTransformation = inputTransformation?.invoke(spec.field),
                    )
                }
            }.toImmutableList(),
        )
    }
}

/** A saveable text-field draft. [input] follows `rememberSaveable`'s input contract:
 *  pass the draft's subject to reseed the field when the subject changes, or a constant
 *  token for a field that must never reset under a live edit. */
@Composable
internal fun rememberMealField(initial: String, input: Any?): TextFieldState =
    rememberSaveable(input, saver = TextFieldState.Saver) { TextFieldState(initial) }

@Composable
internal fun NumberField(
    state: TextFieldState,
    label: String,
    isError: Boolean,
    max: Double,
    unitRes: Int?,
    modifier: Modifier = Modifier,
    shape: Shape = TextFieldDefaults.roundedShape,
    /** Enter on the field; [ImeAction.Default] leaves the key inert. Fields
     *  inside a connected group use Next (focus to the field below) or Done
     *  (close the keyboard) — never a save. */
    imeAction: ImeAction = ImeAction.Default,
    onKeyboardAction: (() -> Unit)? = null,
    /** Runs on user edits only (programmatic `setTextAndPlaceCursorAtEnd` bypasses
     *  it), so it is the hook that tells a typed value from a generated one. */
    inputTransformation: InputTransformation? = null,
) {
    AppTextField(
        state = state,
        label = label,
        singleLine = true,
        isError = isError,
        shape = shape,
        inputTransformation = inputTransformation,
        // Trailing slot, not a suffix: M3 suffixes collapse when the field is empty
        // and unfocused, hiding the unit until the user taps the field.
        trailingIcon = unitRes?.let { res ->
            {
                Text(
                    stringResource(res),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        supportingText = if (isError) {
            val parsed = parseLocalizedNumber(state.text.toString())
            stringResource(
                if (parsed != null && parsed > max) R.string.nutrition_number_too_large
                else R.string.goal_invalid_error,
            )
        } else null,
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Decimal,
            imeAction = imeAction,
        ),
        onKeyboardAction = onKeyboardAction?.let { action -> { action() } },
        modifier = modifier.fillMaxWidth(),
    )
}

/** One nutrient field inside a [ConnectedFieldGroup]: the group's joined shape,
 *  a trailing unit and the group's Enter contract. */
@Composable
internal fun ConnectedNumberField(
    state: TextFieldState,
    labelRes: Int,
    isError: Boolean,
    max: Double,
    unitRes: Int,
    tag: String,
    shape: Shape,
    imeAction: ImeAction,
    onEnter: () -> Unit,
    inputTransformation: InputTransformation? = null,
) {
    NumberField(
        state,
        stringResource(labelRes),
        isError,
        max,
        unitRes,
        Modifier
            .fillMaxWidth()
            .testTag(tag),
        shape = shape,
        imeAction = imeAction,
        onKeyboardAction = onEnter,
        inputTransformation = inputTransformation,
    )
}
