package app.frank.nutritionui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.frank.R
import app.frank.nutrition.FoodAmount
import app.frank.nutrition.MealItemInput
import app.frank.nutrition.NutritionLimits
import app.frank.nutrition.formatQuantity
import app.frank.nutrition.modifierPrefix
import app.frank.nutrition.parseLocalizedNumber
import app.frank.ui.AnimatedValueText
import app.frank.ui.AppButton
import app.frank.ui.AppIconButton
import app.frank.ui.AppSelectionMenu
import app.frank.ui.AppTextButton
import app.frank.ui.AppTextField
import app.frank.ui.ConfirmDialog
import app.frank.ui.Dimens
import app.frank.ui.FrankTextStyles
import app.frank.ui.MenuGeometry
import app.frank.ui.MenuOption
import app.frank.ui.ReadOnlySelectorField
import app.frank.ui.RowMenuState
import app.frank.ui.SelectorChevron
import app.frank.ui.pressPosition
import app.frank.ui.uiLocale
import kotlin.math.floor
import kotlinx.collections.immutable.toImmutableList

@Composable
internal fun MealItemEditorDialog(
    initial: MealItemInput,
    onDismiss: () -> Unit,
    onSave: (MealItemInput) -> Unit,
) {
    // Every field is saveable (the meal dialog's rememberMealField pattern): a
    // rotation mid-edit must not wipe ten typed nutrient values.
    //
    // Seeds are display numbers: same rounding as the portion dialog, so a product
    // added as "236.6 g" opens as "236.6", not as the OFF serving weight behind it.
    val locale = uiLocale()
    fun seed(value: Double?, decimals: Int = 1): String =
        value?.let { formatQuantity(it, locale, decimals) } ?: ""
    // The eight nutrient drafts, seeded from the row's own figures. The dirty baseline
    // is the same map: keyed by field, so reordering the groups can never change what
    // "edited" means (a plain 10-string list compared positionally did).
    val seeds = remember(initial) {
        MealMacroField.entries.associateWith { field ->
            field.spec.seed(initial.nutrientValue(field), locale)
        }
    }
    val macros = rememberMealMacroFields(initial) { field -> seeds.getValue(field) }
    val name = rememberMealField(initial.name, "item-name")
    val grams = rememberMealField(seed(initial.grams), "item-grams")
    val gramsError = mealFieldInvalid(grams.text.toString(), NutritionLimits.MAX_GRAMS_G)
    val hasError = gramsError || macros.hasError
    fun saveItem() {
        // Saturated fat and added sugar have no field here yet. Keeping the old
        // absolute figures after the user changes grams would store values that
        // contradict the item's own portion, so a real grams edit clears them.
        // Compare parsed values against the seeded display figure, so reformatting
        // the same weight ("100" -> "100.0") does not discard the data.
        val gramsEdited =
            parseMealNumber(grams.text.toString()) != parseMealNumber(seed(initial.grams))
        onSave(
            initial.copy(
                name = name.text.toString().trim(),
                grams = parseMealNumber(grams.text.toString()),
                calories = parseMealNumber(macros.text(MealMacroField.Calories)),
                proteinG = parseMealNumber(macros.text(MealMacroField.Protein)),
                carbsG = parseMealNumber(macros.text(MealMacroField.Carbs)),
                fatG = parseMealNumber(macros.text(MealMacroField.Fat)),
                fiberG = parseMealNumber(macros.text(MealMacroField.Fiber)),
                sugarG = parseMealNumber(macros.text(MealMacroField.Sugar)),
                caffeineMg = parseMealNumber(macros.text(MealMacroField.Caffeine)),
                sodiumMg = parseMealNumber(macros.text(MealMacroField.Sodium)),
                saturatedFatG = if (gramsEdited) null else initial.saturatedFatG,
                addedSugarG = if (gramsEdited) null else initial.addedSugarG,
            ),
        )
    }
    // A dismiss drops the whole typed item, so a changed draft asks first — the
    // same discard confirm the meal dialog itself uses. The baseline is what the
    // fields were seeded with, not the parsed values: a formatting-only edit is
    // still an edit the user made.
    val dirty = name.text.toString() != initial.name ||
        grams.text.toString() != seed(initial.grams) ||
        macros.differsFrom(seeds)
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    val requestDismiss = {
        if (dirty) confirmDiscard = true else onDismiss()
    }
    AlertDialog(
        onDismissRequest = requestDismiss,
        title = { Text(stringResource(R.string.meal_item_title)) },
        text = {
            // The same two connected groups as the meal dialog, in the diary
            // ladder's order: kcal -> protein -> carbs -> fat, then fiber ->
            // sugar -> sodium -> caffeine. Enter walks down the groups and
            // caffeine only closes the keyboard; a keyboard Done that saved
            // mid-entry (the former last-field wiring) committed a half-typed
            // item past the Save button's validation gate.
            val focusManager = LocalFocusManager.current
            val enterNext: () -> Unit = { focusManager.moveFocus(FocusDirection.Down) }
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .testTag("meal-item-editor"),
                verticalArrangement = Arrangement.spacedBy(Dimens.space12),
            ) {
                AppTextField(
                    state = name,
                    label = stringResource(R.string.meal_item_name),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        imeAction = ImeAction.Next,
                    ),
                    onKeyboardAction = { enterNext() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("meal-item-name"),
                )
                NumberField(
                    grams,
                    stringResource(R.string.meal_item_grams),
                    gramsError,
                    NutritionLimits.MAX_GRAMS_G,
                    R.string.unit_g,
                    imeAction = ImeAction.Next,
                    onKeyboardAction = { enterNext() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("meal-item-grams"),
                )
                MealMacroGroups(
                    states = macros,
                    tagFor = { spec -> spec.itemTag() },
                )
            }
        },
        confirmButton = {
            AppButton(
                onClick = { saveItem() },
                enabled = name.text.toString().isNotBlank() && !hasError,
                modifier = Modifier.testTag("meal-item-save"),
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = {
            AppTextButton(onClick = requestDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
    if (confirmDiscard) {
        ConfirmDialog(
            title = stringResource(R.string.meal_discard_title),
            text = stringResource(R.string.meal_item_discard_text),
            confirmLabel = stringResource(R.string.action_discard_meal),
            dismissLabel = stringResource(R.string.action_keep_editing),
            onConfirm = {
                confirmDiscard = false
                onDismiss()
            },
            onDismiss = { confirmDiscard = false },
        )
    }
}

/** The product preview every acquisition flow shows before a portion is added:
 *  the portion selector, a portion count, the weight of one portion and a live
 *  preview of what will be added (total weight, energy, macro grams, secondary
 *  nutrients). [facts] carries the label figures plus package geometry; the
 *  dialog writes nothing and hands the chosen per-portion grams and portion count
 *  to [onAdd]. A count above one becomes that many meal-item rows of the chosen
 *  weight, never one row with a multiplied weight. The draft is saveable — a
 *  rotation mid-entry must not reset the portion or its count.
 *
 *  Layout: the app's own dialog grammar — plain fields and plain rows on the
 *  dialog surface, no plate, no pills, no bars. "How much" is the portion
 *  selector, the per-portion weight field, and the count field; "what you get"
 *  is the total weight and energy figures followed by one row per nutrient, label on the
 *  left rail and the total's figure on the right edge. No row value carries
 *  maxLines/overflow, so a long figure wraps instead of ever showing an ellipsis
 *  (the energy figure is the odometer, single-line by its own contract).
 *
 *  Tag note: the two former dialogs carried duplicate tag sets; the merged
 *  dialog keeps the semantic set (portionDialog/…). This slice adds the preview
 *  tags (portionPresets, portionTotalGrams, portionKcal, portionMacro-*) and
 *  retires portionPresetMenu with its dropdown — the second approved tag
 *  exception, recorded beside the first. */
@Composable
internal fun PortionDialog(
    facts: PortionFacts,
    onDismiss: () -> Unit,
    onAdd: (grams: Double, count: Int) -> Unit,
    /** Saveable slot scoped to the product, not shared by every dialog. */
    stateKey: String = "portion-grams",
) {
    val basis = facts.basisGrams.takeIf { it > 0.0 } ?: 100.0
    // Product data carries more precision than a portion is worth (a serving from
    // 8 fl oz arrives as 236.588 g). Round for the user and hand the same figure
    // back through the field, so what is shown, offered and stored agree.
    val locale = uiLocale()
    val uriHandler = LocalUriHandler.current
    val attribution = stringResource(R.string.food_data_attribution)
    fun quantity(value: Double, decimals: Int = 1): String =
        formatQuantity(value, locale, decimals)
    val gramsState = rememberSaveable(stateKey, saver = TextFieldState.Saver) {
        // The offered portion defaults to one basis unit, so "1 serving" needs no
        // mental arithmetic: 100 g for per-100 g data, the serving weight otherwise.
        TextFieldState(quantity(basis))
    }
    val grams = parseLocalizedNumber(gramsState.text.toString())
        ?.takeIf { it in MIN_PORTION_GRAMS..MAX_PORTION_GRAMS }
    val countState = rememberSaveable(stateKey, saver = TextFieldState.Saver) {
        TextFieldState(quantity(1.0, decimals = 0))
    }
    // A count is a whole number of copies: each one becomes its own meal-item row,
    // so a fractional count would not name how many rows to append.
    val count = parseLocalizedNumber(countState.text.toString())
        ?.takeIf { it == floor(it) && it >= 1.0 && it <= MAX_PORTION_COUNT.toDouble() }
        ?.toInt()
    // What Add will write: every copy is scaled from the one-portion weight. A field
    // still parsing keeps its own fallback (basis grams, one copy), so the other
    // valid choice still moves the preview instead of blanking it.
    val previewGrams = (grams ?: basis) * (count ?: 1)
    val factor = previewGrams / basis
    fun setCount(value: Int) {
        countState.setTextAndPlaceCursorAtEnd(quantity(value.toDouble(), decimals = 0))
    }
    // OFF's "<"/"~" prefix belongs to the label value, so it rides the scaled
    // figure into the row ("<0.1 g", "≈0.3 g") instead of being lost at ingest.
    fun portionValue(value: Double, decimals: Int = 1, field: String? = null): String {
        val prefix = field?.let { facts.modifiers[it] }?.let(::modifierPrefix).orEmpty()
        return prefix + quantity(value * factor, decimals)
    }
    val noValue = stringResource(R.string.nutrition_no_value)
    // Two raw geometry values that round to the same displayed grams would show
    // two identical menu rows and make the selection ambiguous; keep the first.
    val presets = portionPresets(facts.servingGrams, facts.packageGrams)
        .distinctBy { quantity(it) }
    // The selector's field carries the portion's name, so it always fits one line;
    // the menu row carries the name with its grams underneath (MenuOption's
    // supporting text), which is where the portions are compared.
    val presetOptions = presets.map { presetGrams ->
        val isHundredGrams = presetGrams == 100.0
        MenuOption(
            key = presetGrams,
            label = when {
                isHundredGrams ->
                    stringResource(R.string.food_portion_grams_preset, quantity(100.0, decimals = 0))
                facts.servingGrams == presetGrams -> stringResource(R.string.food_portion_serving)
                facts.packageGrams == presetGrams -> stringResource(R.string.food_portion_package)
                else -> stringResource(R.string.food_portion_half_package)
            },
            supportingText = if (isHundredGrams) {
                null
            } else {
                stringResource(R.string.food_portion_grams_preset, quantity(presetGrams))
            },
        )
    }.toImmutableList()
    val selectedPreset = presets.firstOrNull { presetGrams ->
        // Compare what the field shows, not the raw OFF geometry: a 236.588 g
        // serving is offered and typed as "236.6", so a raw 0.001 tolerance
        // would leave the option the user just picked unselected forever.
        grams != null && quantity(presetGrams) == quantity(grams)
    }
    val selectedLabel = presetOptions.firstOrNull { it.key == selectedPreset }?.label.orEmpty()
    val menuState = remember { RowMenuState() }
    var anchorWidth by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(
                    facts.name,
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                facts.brand?.let { brand ->
                    Text(
                        brand,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        text = {
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .testTag("portionDialog"),
                verticalArrangement = Arrangement.spacedBy(Dimens.space12),
            ) {
                // The label photo is the fastest way to confirm the right product
                // was scanned; the photo licence is separate from the ODbL data.
                facts.imageUrl?.let { url ->
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        ProductImage(
                            url = url,
                            // The title and brand already name the product.
                            contentDescription = null,
                            cornerRadius = Dimens.radiusMedia,
                            size = 120.dp,
                        )
                    }
                }
                // How much: the portion shortcut, the weight of one copy, and how
                // many copies of that portion, spaced like the meal editor's own
                // fields. The selector is the app's read-only field plus its
                // selection menu, composed the way ExpressiveDropdownItem composes
                // them: DropdownSelector binds one label list to both the field and
                // the menu, and this control needs a short name in the field and
                // the grams under it in the menu.
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.space12)) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .onSizeChanged { anchorWidth = it.width }
                            .testTag("portionPresets"),
                    ) {
                        ReadOnlySelectorField(
                            value = selectedLabel,
                            label = stringResource(R.string.food_portion_preset_label),
                            // A typed weight that matches no preset is not a
                            // portion name, so the field says so instead of
                            // showing a stale option.
                            placeholder = stringResource(R.string.food_portion_custom),
                            onClick = { menuState.openAtLastPress() },
                            onLongClick = { menuState.openAtLastPress() },
                            overlayModifier = Modifier.pressPosition(menuState),
                            trailingIcon = {
                                SelectorChevron(
                                    expanded = menuState.expanded,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            },
                        )
                        AppSelectionMenu(
                            expanded = menuState.expanded,
                            onDismissRequest = { menuState.close() },
                            options = presetOptions,
                            selectedKey = selectedPreset,
                            onSelectRequest = { presetGrams ->
                                gramsState.setTextAndPlaceCursorAtEnd(quantity(presetGrams))
                            },
                            offset = menuState.offset,
                            dragState = menuState,
                            itemTag = { "portionPreset-$it" },
                            // Same field-anchored geometry as DropdownSelector:
                            // the plate matches the field width and starts on its
                            // edge, with the option text in the value's column.
                            geometry = MenuGeometry.Field,
                            menuWidth = anchorWidth.takeIf { it > 0 }?.let { width ->
                                with(density) { width.toDp() }
                            },
                        )
                    }
                    AppTextField(
                        state = gramsState,
                        label = stringResource(R.string.food_portion_grams),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        isError = grams == null,
                        supportingText = if (grams == null) stringResource(
                            R.string.ruler_invalid_range,
                            quantity(MIN_PORTION_GRAMS, decimals = 0),
                            quantity(MAX_PORTION_GRAMS, decimals = 0),
                        ) else null,
                        // Trailing unit like every other numeric field: M3 suffixes
                        // collapse when the field is empty, a trailing slot does not.
                        trailingIcon = {
                            Text(
                                stringResource(R.string.unit_g),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("portionGrams"),
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Dimens.space4),
                    ) {
                        AppIconButton(
                            onClick = {
                                setCount(if (count == null) 1 else (count - 1).coerceAtLeast(1))
                            },
                            // An unparseable draft still recovers through either button
                            // instead of leaving the stepper dead until the field is retyped.
                            enabled = count == null || count > 1,
                            modifier = Modifier.testTag("portionCountMinus"),
                        ) {
                            Icon(
                                ImageVector.vectorResource(R.drawable.remove),
                                contentDescription = stringResource(
                                    R.string.food_portion_count_decrease,
                                ),
                            )
                        }
                        AppTextField(
                            state = countState,
                            label = stringResource(R.string.food_portion_count),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            isError = count == null,
                            supportingText = if (count == null) {
                                stringResource(
                                    R.string.food_portion_count_error,
                                    1,
                                    MAX_PORTION_COUNT,
                                )
                            } else {
                                null
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("portionCount"),
                        )
                        AppIconButton(
                            onClick = {
                                setCount(
                                    if (count == null) {
                                        1
                                    } else {
                                        (count + 1).coerceAtMost(MAX_PORTION_COUNT)
                                    },
                                )
                            },
                            enabled = count == null || count < MAX_PORTION_COUNT,
                            modifier = Modifier.testTag("portionCountPlus"),
                        ) {
                            Icon(
                                ImageVector.vectorResource(R.drawable.add),
                                contentDescription = stringResource(
                                    R.string.food_portion_count_increase,
                                ),
                            )
                        }
                    }
                }
                // What you get: plain rows on the dialog surface, label on the
                // left rail and the total's figure on the right edge. Nothing
                // here caps a line or ellipsizes, so a long figure wraps instead
                // of being cut off.
                Column(
                    Modifier
                        .fillMaxWidth()
                        .testTag("portionSummary"),
                    verticalArrangement = Arrangement.spacedBy(Dimens.space8),
                ) {
                    // The total weight is what Add writes, so it makes the count's
                    // multiplication visible beside the energy it scales.
                    Text(
                        stringResource(R.string.food_portion_total_grams, quantity(previewGrams)),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("portionTotalGrams"),
                    )
                    val nutrientRow: @Composable (String, String, String?) -> Unit =
                        { label, value, tag ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .semantics(mergeDescendants = true) {}
                                    .then(tag?.let { Modifier.testTag(it) } ?: Modifier),
                            ) {
                                Text(
                                    label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    value,
                                    style = FrankTextStyles.rowValue(MaterialTheme.typography),
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    AnimatedValueText(
                        // A missing energy reads through the same value string, so
                        // the fallback carries its unit ("– kcal") instead of a
                        // lone dash the reader cannot place.
                        // Whole kcal, the app's policy for energy figures; the draft
                        // written to the meal keeps the label's full precision.
                        value = stringResource(
                            R.string.food_portion_kcal_value,
                            facts.kcal?.let {
                                portionValue(it, decimals = 0, field = FoodAmount.CALORIES)
                            } ?: noValue,
                        ),
                        // The app's emphasized value step: what a widget tile or
                        // a macro cell shows as its primary figure, and the only
                        // figure in this dialog above the row values.
                        style = FrankTextStyles.widgetValue(MaterialTheme.typography),
                        modifier = Modifier.testTag("portionKcal"),
                    )
                    // Macros are rendered when present, including a real 0 g:
                    // the row is the value, not a progress bar (a bar would show
                    // the product's own energy split, which never moves with the
                    // portion).
                    Column(verticalArrangement = Arrangement.spacedBy(Dimens.space4)) {
                        facts.proteinG?.let { protein ->
                            nutrientRow(
                                stringResource(R.string.nutrition_protein),
                                stringResource(
                                    R.string.value_grams,
                                    portionValue(protein, field = FoodAmount.PROTEIN),
                                ),
                                "portionMacro-protein",
                            )
                        }
                        facts.carbsG?.let { carbs ->
                            nutrientRow(
                                stringResource(R.string.nutrition_carbs),
                                stringResource(
                                    R.string.value_grams,
                                    portionValue(carbs, field = FoodAmount.CARBS),
                                ),
                                "portionMacro-carbs",
                            )
                        }
                        facts.fatG?.let { fat ->
                            nutrientRow(
                                stringResource(R.string.nutrition_fat),
                                stringResource(
                                    R.string.value_grams,
                                    portionValue(fat, field = FoodAmount.FAT),
                                ),
                                "portionMacro-fat",
                            )
                        }
                    }
                    // Secondary nutrients: real values only, never zero-filled, in
                    // the same row grammar without the split column.
                    val secondary = listOfNotNull(
                        facts.fiberG?.let { fiber ->
                            Triple(
                                stringResource(R.string.nutrition_fiber),
                                stringResource(
                                    R.string.value_grams,
                                    portionValue(fiber, field = FoodAmount.FIBER),
                                ),
                                null,
                            )
                        },
                        facts.sugarG?.let { sugar ->
                            Triple(
                                stringResource(R.string.nutrition_sugar),
                                stringResource(
                                    R.string.value_grams,
                                    portionValue(sugar, field = FoodAmount.SUGAR),
                                ),
                                null,
                            )
                        },
                        facts.saturatedFatG?.let { saturated ->
                            Triple(
                                stringResource(R.string.nutrition_saturated_fat),
                                stringResource(
                                    R.string.value_grams,
                                    portionValue(saturated, field = FoodAmount.SATURATED_FAT),
                                ),
                                null,
                            )
                        },
                        facts.addedSugarG?.let { added ->
                            Triple(
                                stringResource(R.string.nutrition_added_sugar),
                                stringResource(
                                    R.string.value_grams,
                                    portionValue(added, field = FoodAmount.ADDED_SUGAR),
                                ),
                                null,
                            )
                        },
                        facts.sodiumMg?.let { sodium ->
                            Triple(
                                stringResource(R.string.nutrition_sodium),
                                stringResource(
                                    R.string.value_mg,
                                    // Whole milligrams, like every other sodium figure.
                                    portionValue(sodium, decimals = 0, field = FoodAmount.SODIUM),
                                ),
                                null,
                            )
                        },
                        facts.caffeineMg?.let { caffeine ->
                            Triple(
                                stringResource(R.string.nutrition_caffeine),
                                stringResource(
                                    R.string.value_mg,
                                    // Whole milligrams, like every other caffeine figure:
                                    // a cola's 60.9 mg is 61 mg, not 60.9.
                                    portionValue(caffeine, decimals = 0, field = FoodAmount.CAFFEINE),
                                ),
                                "portionCaffeine",
                            )
                        },
                    )
                    if (secondary.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(Dimens.space4)) {
                            for ((label, value, tag) in secondary) {
                                nutrientRow(label, value, tag)
                            }
                        }
                    }
                    if (!facts.isComplete) {
                        Text(
                            stringResource(R.string.food_portion_partial),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                // One compact footer for both the source and the photo licence:
                // the terms page names ODbL and CC BY-SA, so the dialog does not
                // repeat a separate line under the image. Full text stays in About;
                // the full-width 48 dp row is the tap target, the text may wrap.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable(onClickLabel = attribution) {
                            uriHandler.openUri("https://world.openfoodfacts.org/terms-of-use")
                        }
                        .testTag("portionSource"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = attribution,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            AppButton(
                onClick = {
                    if (grams != null && count != null) onAdd(grams, count)
                },
                enabled = grams != null && count != null,
                modifier = Modifier.testTag("portionAdd"),
            ) { Text(stringResource(R.string.action_add)) }
        },
        dismissButton = {
            AppTextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}
