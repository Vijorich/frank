@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
)

package app.frank.nutritionui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.material3.SearchBarValue
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.rememberContainedSearchBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.frank.R
import app.frank.nutrition.BarcodeLookup
import app.frank.nutrition.Meal
import app.frank.nutrition.MealItemInput
import app.frank.nutrition.MealVariation
import app.frank.nutrition.NutritionLimits
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.groupMealVariations
import app.frank.settings.LocalDateFormat
import app.frank.ui.AppAdaptiveEditorDialog
import app.frank.ui.AppTextField
import app.frank.ui.AppTextFieldSize
import app.frank.ui.ConfirmDialog
import app.frank.ui.DateTimeFields
import app.frank.ui.Dimens
import app.frank.ui.DirtySaveBar
import app.frank.ui.DropdownSelector
import app.frank.ui.rememberScreenSnackbar
import app.frank.ui.requiredLabel
import app.frank.ui.uiLocale
import kotlinx.collections.immutable.toImmutableList
import java.time.LocalDate
import java.time.ZoneId

/**
 * The manual meal editor: a thin shell over [MealDraftState] that renders the form and
 * owns the dialog-level chrome (save gate, snackbars, the nested dialogs). The draft's
 * fields, dirty check, recall refill and repository write live in the holder.
 */
@Composable
internal fun MealDialog(
    repo: NutritionRepository,
    zone: ZoneId,
    date: String,
    existing: Meal?,
    onDismiss: () -> Unit,
    barcodeLookup: BarcodeLookup = BarcodeLookup(),
    /** Test seam: when set, both camera paths use these bytes instead of launching
     *  the camera, so the decode -> lookup -> snackbar chain and the estimate
     *  hand-off are drivable without an activity result. */
    cameraPhotoBytes: (suspend () -> ByteArray?)? = null,
    /** "Estimate by photo" hand-off into the coach chat: receives the composer
     *  draft text plus the temp camera file's URI and path. Null hides the path. */
    onEstimateByPhoto: ((draftText: String, photoUri: String, photoTempPath: String) -> Unit)? = null,
    /** Whether a coach provider is ready to answer. "Estimate by photo" only ends
     *  in a chat that can send, so the item is disabled until the gate is open: it
     *  stays listed, because the estimate path exists whether or not a provider is
     *  configured yet. Default false keeps a caller that forgets to wire it from
     *  offering a live dead end. [app.frank.nutritionui.NutritionScreen] reads the
     *  chat composer's own send predicate for this. */
    llmProviderReady: Boolean = false,
    /** Called with the logged meal after a successful manual save, before the
     *  dialog closes: the screen turns it into an undo snackbar. */
    onSaved: ((NutritionRepository.LoggedMeal) -> Unit)? = null,
) {
    // The full variation list is recomputed when the diary's meals change, so a
    // meal logged (or edited) while this dialog is open shows up in the recall
    // block immediately. The visible slice and the typing filter derive from it
    // per keystroke. Medians rather than last-instance values: a one-off portion
    // outlier must not become the refill truth for a meal logged dozens of times.
    val meals by repo.meals.collectAsStateWithLifecycle()
    val mealVariations = remember(meals, zone) { groupMealVariations(meals, zone) }

    // The whole draft is saveable and process-death safe; see rememberMealDraftState.
    val draft = rememberMealDraftState(repo = repo, existing = existing, date = date, zone = zone)
    // Shared with the invisible collapsed SearchBar anchor in MealAcquireControls
    // and the expanded product search, so the SearchBar grows from the trigger
    // (at compact widths; medium/expanded expands from the top-start corner).
    val foodSearchBarState = rememberContainedSearchBarState(
        initialValue = SearchBarValue.Collapsed,
    )
    // The shelf ranks by the type the dialog opened with or the user picked in the
    // field; a recall tap also writes draft.mealType, and must not reshuffle the
    // neighbours under the finger.
    var recallMealType by rememberSaveable { mutableStateOf(draft.mealType) }
    val snackbar = rememberScreenSnackbar()

    // Set for the duration of a save so a second tap cannot log the same draft
    // twice; cleared on every failure path, since those keep the dialog open.
    var saving by remember { mutableStateOf(false) }
    val mealGoneMsg = stringResource(R.string.nutrition_meal_gone)
    val saveFailedMsg = stringResource(R.string.nutrition_save_failed)
    val itemRemovedMsg = stringResource(R.string.meal_item_removed)
    val undoLabel = stringResource(R.string.action_undo)
    val estimateDraftMsg = stringResource(R.string.meal_estimate_draft)

    // The "Estimate by photo" item stays out of an edit dialog: it drafts a NEW meal
    // for the coach chat, it does not restyle the open one.
    val canEstimate = existing == null && onEstimateByPhoto != null
    val barcode = rememberBarcodeScan(
        lookup = barcodeLookup,
        snackbar = snackbar,
        seamBytes = cameraPhotoBytes,
        estimateHandoff = if (canEstimate) {
            onEstimateByPhoto?.let { handOff ->
                EstimateHandoff(estimateDraftMsg) { text, uri, path ->
                    handOff(text, uri, path)
                    // The estimation flow supersedes the dialog, so no discard
                    // confirm interrupts the camera round-trip.
                    onDismiss()
                }
            }
        } else {
            null
        },
    )

    // The save gate's own reads of the draft. Derived, so the bar re-arms when the
    // draft becomes (in)valid instead of on every keystroke in the description or a
    // macro field: each of those fields reads its own text.
    val canSave by remember {
        computedStateOf { draft.descriptionText.isNotBlank() && !draft.macros.hasError }
    }

    fun save() {
        if (saving) return
        saving = true
        when (val outcome = draft.save()) {
            is MealSaveResult.Saved -> {
                // Only a fresh log is undoable from the screen's snackbar.
                outcome.logged?.let { onSaved?.invoke(it) }
                onDismiss()
            }
            MealSaveResult.Failed -> {
                saving = false
                snackbar.show(saveFailedMsg, replace = true)
            }
            MealSaveResult.Gone -> {
                // The meal vanished under the dialog (coach delete, backup restore).
                // Keep it open so the typed values are not discarded silently, and say
                // why: a retry cannot succeed, so Cancel is the way out.
                saving = false
                snackbar.show(mealGoneMsg, replace = true)
            }
        }
    }

    AppAdaptiveEditorDialog(
        onDismissRequest = { if (draft.hasChanges) draft.confirmDiscard = true else onDismiss() },
        title = stringResource(if (existing == null) R.string.nutrition_meal_add_title else R.string.nutrition_meal_edit_title),
        snackbarHost = { SnackbarHost(snackbar.host) },
        bottomBar = {
            DirtySaveBar(
                visible = draft.hasChanges,
                // `saving` closes the double-tap window: the bar might not have
                // recomposed between two taps, but the second save() call is a no-op.
                enabled = !saving && canSave,
                onSave = ::save,
                applyBottomInset = false,
            )
        },
    ) {
        // Re-logging a usual meal is the shortest route to a saved entry, so the
        // recall shelf leads and the description field follows it. The block owns
        // its description read, so typing recomposes the field and its suggestions,
        // not the rest of the dialog.
        MealDescriptionBlock(
            draft = draft,
            mealVariations = mealVariations,
            isNew = existing == null,
            mealType = recallMealType,
        )
        // Meal type is a fixed four-way choice: one field that shows the current
        // selection and opens the four options in a menu. A row of chips split the
        // labels across two lines at compact width (Russian especially) and read as
        // loose tags rather than one value; a menu keeps the choice one line and
        // matches the other picker fields in this form. The time-of-day guess
        // (`defaultMealType`) is preselected silently: the field just shows it.
        DropdownSelector(
            options = MEAL_TYPES.map { it to stringResource(mealTypeLabelRes(it)) }
                .toImmutableList(),
            // A restored draft saved before the type was normalized could still
            // hold an unknown label; the field always shows a selection.
            selected = normalizedMealType(draft.mealType),
            onSelect = { t ->
                if (t != null) {
                    draft.mealType = t
                    recallMealType = t
                }
            },
            label = stringResource(R.string.nutrition_meal_type),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("mealTypeField"),
            tagFor = { "mealType-$it" },
        )
        Spacer(Modifier.height(Dimens.space8))
        // Date and time are one connected group, the same component the measurement
        // dialogs use: the day the meal lands on is now an editable field, not the
        // read-only caption this dialog used to carry.
        // No maxDate on purpose: a manual meal may be future-dated (a plan for
        // later today or a pre-logged meal), unlike a weigh-in.
        val draftDate = remember(draft.dateIso) {
            runCatching { LocalDate.parse(draft.dateIso) }.getOrNull() ?: LocalDate.now(zone)
        }
        val draftTime = draft.timeText.split(":")
        DateTimeFields(
            date = draftDate,
            hour = (draftTime.getOrNull(0)?.toIntOrNull() ?: 12).coerceIn(0, 23),
            minute = (draftTime.getOrNull(1)?.toIntOrNull() ?: 0).coerceIn(0, 59),
            onDateChange = { draft.dateIso = it.toString() },
            onTimeChange = { h, m -> draft.setTime(h, m) },
            dateFormat = LocalDateFormat.current,
            locale = uiLocale(),
            dateFieldModifier = Modifier.testTag("mealDateField"),
            timeFieldModifier = Modifier.testTag("mealTimeField"),
            datePickerConfirmTag = "mealDatePickerConfirm",
            datePickerCancelTag = "mealDatePickerCancel",
            timePickerConfirmTag = "mealTimePickerConfirm",
            timePickerCancelTag = "mealTimePickerCancel",
        )
        Spacer(Modifier.height(Dimens.space16))
        MealItemsSection(
            drafts = draft.itemDrafts,
            barcodeBusy = barcode.busy,
            acquireMenuOpen = draft.acquireMenu,
            onOpenAcquireMenu = { draft.acquireMenu = true },
            onDismissAcquireMenu = { draft.acquireMenu = false },
            onAdd = {
                draft.itemEditorIndex = -1
                draft.itemEditor = MealItemInput("")
            },
            onEdit = { index ->
                draft.itemDrafts.getOrNull(index)?.let { row ->
                    draft.itemEditorIndex = index
                    draft.itemEditor = row
                }
            },
            onDelete = { index ->
                val removed = draft.itemDrafts.getOrNull(index)
                if (removed != null) {
                    draft.applyItemDrafts(draft.itemDrafts.filterIndexed { i, _ -> i != index })
                    // A draft item is one mis-tap from the row's editor target;
                    // deleting it must be reversible.
                    snackbar.destructiveUndo(itemRemovedMsg, undoLabel) {
                        draft.applyItemDrafts(
                            draft.itemDrafts.toMutableList()
                                .apply { add(index.coerceAtMost(size), removed) },
                        )
                    }
                }
            },
            onSearch = { draft.foodSearchOpen = true },
            onScan = barcode::scan,
            onEstimate = if (canEstimate) barcode::estimate else null,
            estimateEnabled = llmProviderReady,
            searchBarState = foodSearchBarState,
        )
        Spacer(Modifier.height(Dimens.space16))
        MealMacroGroups(
            states = draft.macros,
            tagFor = { spec -> spec.tag },
            inputTransformation = draft::touchedByTyping,
        )
        Spacer(Modifier.height(Dimens.space16))
        AppTextField(
            state = draft.notes,
            label = stringResource(R.string.nutrition_notes),
            size = AppTextFieldSize.Multiline,
            inputTransformation = InputTransformation.maxLengthTrim(NutritionLimits.MAX_NOTES_CHARS),
            characterLimit = NutritionLimits.MAX_NOTES_CHARS,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Sentences,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("mealNotes"),
        )
        // Standard scroll tail: 8dp here closes the project's 24dp rest tail under
        // the last field, because the host already pads the scrolling content with
        // 16dp (AppAdaptiveEditorDialog's `.padding(vertical = space16)`), and the
        // former 24dp spacer double-counted it into 40dp of blank under the notes.
        // Both host branches place DirtySaveBar as a sibling BELOW the scroll, so the
        // bar shrinks the viewport on entry instead of covering content.
        Spacer(Modifier.height(Dimens.space8))
    }
    if (draft.confirmDiscard) {
        ConfirmDialog(
            title = stringResource(R.string.meal_discard_title),
            text = stringResource(R.string.meal_discard_text),
            confirmLabel = stringResource(R.string.action_discard_meal),
            dismissLabel = stringResource(R.string.action_keep_editing),
            onConfirm = {
                draft.confirmDiscard = false
                onDismiss()
            },
            onDismiss = { draft.confirmDiscard = false },
        )
    }
    if (draft.foodSearchOpen) {
        FoodSearchScreen(
            lookup = barcodeLookup,
            searchBarState = foodSearchBarState,
            onDismiss = { draft.foodSearchOpen = false },
            onPick = { food, grams, count ->
                draft.applyItemDrafts(draft.itemDrafts + scaledFoodItems(food, grams, count))
                draft.foodSearchOpen = false
            },
        )
    }
    barcode.food?.let { food ->
        PortionDialog(
            facts = PortionFacts.from(food),
            onDismiss = { barcode.clearFood() },
            stateKey = "portion-${food.barcode}",
            onAdd = { grams, count ->
                draft.applyItemDrafts(draft.itemDrafts + scaledFoodItems(food, grams, count))
                barcode.clearFood()
            },
        )
    }
    draft.itemEditor?.let { initial ->
        MealItemEditorDialog(
            initial = initial,
            onDismiss = { draft.itemEditor = null },
            onSave = { updated ->
                val next = if (draft.itemEditorIndex >= 0) {
                    draft.itemDrafts.toMutableList().also { it[draft.itemEditorIndex] = updated }
                } else {
                    draft.itemDrafts + updated
                }
                draft.applyItemDrafts(next)
                draft.itemEditor = null
            },
        )
    }
}

/** The description field and its recall suggestions, in their own scope: the text
 *  is read here, so typing recomposes this block and not the dialog form. */
// Four siblings emitted straight into the dialog's column: the dialog owns the gaps.
@Suppress("ComposeMultipleContentEmitters")
@Composable
private fun MealDescriptionBlock(
    draft: MealDraftState,
    mealVariations: List<MealVariation>,
    isNew: Boolean,
    /** The dialog's initial/default meal type, or the last one the user picked in
     *  the meal-type field. Kept apart from [draft]'s live type so a recall tap
     *  (which sets `draft.mealType`) never reshuffles the shelf after the tap. */
    mealType: String,
) {
    val recall = remember(mealVariations, draft.descriptionText, isNew, mealType) {
        mealRecall(
            mealVariations,
            draft.descriptionText,
            isNew = isNew,
            mealType = mealType,
        )
    }
    if (recall.frequent.isNotEmpty()) {
        MealRecallShelf(recall.frequent, onPick = draft::applyRecall)
    }
    AppTextField(
        state = draft.description,
        label = requiredLabel(R.string.nutrition_meal_description),
        singleLine = true,
        // The store caps imported descriptions at the same limit; hand-typed
        // ones now obey it too.
        inputTransformation = InputTransformation.maxLengthTrim(NutritionLimits.MAX_DESCRIPTION_CHARS),
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Words,
            imeAction = ImeAction.Next,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("mealDescription"),
    )
    if (recall.matches.isNotEmpty()) {
        MealRecallMatches(recall.matches, onPick = draft::applyRecall)
    }
    // 8dp above keeps the suggestions attached to the field they answer; the
    // section gap below keeps them from reading as a block of their own next to
    // the meal-type field.
    Spacer(Modifier.height(if (recall.matches.isNotEmpty()) Dimens.space16 else Dimens.space8))
}
