package app.frank.householdui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import app.frank.R
import app.frank.capture.ImageEncoder
import app.frank.capture.PhotoPicker
import app.frank.household.HouseholdRepository
import app.frank.household.IngredientInput
import app.frank.household.Product
import app.frank.household.Recipe
import app.frank.household.RecipeDraft
import app.frank.nutrition.parseLocalizedNumber
import app.frank.ui.AppAdaptiveEditorDialog
import app.frank.ui.AppFilledTonalButton
import app.frank.ui.AppIconButton
import app.frank.ui.AppTextField
import app.frank.ui.ConfirmDialog
import app.frank.ui.Dimens
import app.frank.ui.DirtySaveBar
import app.frank.ui.ErrorInline
import app.frank.ui.SectionHeader
import app.frank.ui.rememberDraftTextFieldState
import app.frank.ui.requiredLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** UI-side ceilings for recipe text fields (the store layer caps nothing). */
private const val MAX_TITLE_CHARS = 150
private const val MAX_STEP_CHARS = 1_000
private const val MAX_NOTES_CHARS = 4_000

data class IngredientDraft(
    val name: String = "",
    val quantity: String = "1",
    val unit: String = "",
)

private val IngredientDraftsSaver = listSaver<List<IngredientDraft>, String>(
    save = { drafts -> drafts.flatMap { listOf(it.name, it.quantity, it.unit) } },
    restore = { flat ->
        flat.chunked(3).map {
            IngredientDraft(
                name = it.getOrElse(0) { "" },
                quantity = it.getOrElse(1) { "1" },
                unit = it.getOrElse(2) { "" },
            )
        }
    },
)

private val StringListSaver = listSaver<List<String>, String>(
    save = { it },
    restore = { it },
)

/** Saveable [TextFieldState] for the editor's scalar fields (title, servings, time,
 *  notes, macros): the dialog holds a user draft, so it survives recreation like the
 *  ingredient/step lists do. [key] separates create-mode from edit-mode instances. */
@Composable
private fun rememberRecipeField(initial: String, key: String): TextFieldState =
    rememberSaveable(key, saver = TextFieldState.Saver) { TextFieldState(initial) }

/**
 * The editor's whole form, seeded from one recipe ([recipeEditorInitial]) or from the
 * create defaults. The dialog takes this as its only initial state so a new field
 * cannot be forgotten at a call site; the seven totals travel in [nutrition] so the
 * seeded, compared and saved copies all iterate [NutritionField].
 */
data class RecipeEditorInitial(
    val title: String = "",
    val ingredients: List<IngredientDraft> = listOf(IngredientDraft()),
    val steps: List<String> = listOf(""),
    val servings: String = "",
    val time: String = "",
    val notes: String = "",
    val images: List<String> = emptyList(),
    val nutrition: Map<NutritionField, String> = emptyMap(),
)

fun recipeEditorInitial(recipe: Recipe, products: List<Product>, locale: Locale): RecipeEditorInitial =
    RecipeEditorInitial(
        title = recipe.title,
        ingredients = recipe.ingredients.map { ingredient ->
            val product = products.firstOrNull { it.id == ingredient.productId }
            IngredientDraft(
                name = product?.name.orEmpty(),
                quantity = HouseholdRepository.formatQuantity(ingredient.quantity, locale),
                unit = ingredient.unit ?: product?.defaultUnit.orEmpty(),
            )
        },
        steps = recipe.steps.ifEmpty { listOf("") },
        servings = recipe.servings?.let { HouseholdRepository.formatQuantity(it, locale) }.orEmpty(),
        time = recipe.timeMinutes?.toString().orEmpty(),
        notes = recipe.notes.orEmpty(),
        images = recipe.images,
        nutrition = NutritionField.entries.associateWith { field ->
            recipe.nutritionValue(field)
                ?.let { HouseholdRepository.formatQuantity(it, locale) }
                .orEmpty()
        },
    )

/** The stored whole-dish total behind each editor field. */
private fun Recipe.nutritionValue(field: NutritionField): Double? = when (field) {
    NutritionField.CALORIES -> caloriesKcal
    NutritionField.PROTEIN -> proteinG
    NutritionField.CARBS -> carbsG
    NutritionField.FAT -> fatG
    NutritionField.FIBER -> fiberG
    NutritionField.SUGAR -> sugarG
    NutritionField.SODIUM -> sodiumMg
}

@Composable
fun RecipeEditorDialog(
    onConfirm: (RecipeDraft) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    initial: RecipeEditorInitial = RecipeEditorInitial(),
    editing: Boolean = false,
    photoEncoder: suspend (Context, Uri) -> String? = { context, uri ->
        withContext(Dispatchers.Default) {
            ImageEncoder.encode(context, uri).getOrNull()?.dataUrl
        }
    },
) {
    // Every text field is saveable (same pattern as the ingredient/step lists above):
    // a rotation mid-edit must not wipe the typed recipe.
    val titleState = rememberRecipeField(initial.title, "recipe-title")
    var ingredients by rememberSaveable(stateSaver = IngredientDraftsSaver) {
        mutableStateOf<List<IngredientDraft>>(initial.ingredients)
    }
    var steps by rememberSaveable(stateSaver = StringListSaver) {
        mutableStateOf<List<String>>(initial.steps)
    }
    val servingsState = rememberRecipeField(initial.servings, "recipe-servings")
    val timeState = rememberRecipeField(initial.time, "recipe-time")
    val notesState = rememberRecipeField(initial.notes, "recipe-notes")
    var originalImages by remember { mutableStateOf<List<String>>(initial.images) }
    // Only picked URIs enter saved state. Their encoded data URLs stay in memory and
    // are rebuilt after recreation, including URIs whose first encode was in flight.
    var pickedPhotoUris by rememberSaveable(stateSaver = StringListSaver) {
        mutableStateOf<List<String>>(emptyList())
    }
    var encodedPhotos by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var photoError by remember { mutableStateOf(false) }
    val completedPhotoUris = pickedPhotoUris.filter { it in encodedPhotos }
    val images = originalImages + completedPhotoUris.mapNotNull { encodedPhotos[it] }
    val pendingPhotos = pickedPhotoUris.size - completedPhotoUris.size
    // One list drives seeding, validation, rendering and saving below.
    val nutrition = NutritionField.entries.map { field ->
        NutritionFieldSpec(
            field = field,
            state = rememberRecipeField(
                initial.nutrition[field].orEmpty(),
                "recipe-${field.name.lowercase()}",
            ),
        )
    }

    // A field component reads its own text, so this scope keeps only the validity
    // booleans the form needs, each derived from the states it checks: a keystroke
    // flips a flag instead of rebuilding the dialog. The save payload is assembled in
    // the confirm handler for the same reason. These are cheap reads of fast-changing
    // input, so computedStateOf (no cached value to write back) is the cheaper
    // derivation; only the dirty compare below keeps derivedStateOf.
    val titleFilled by remember { computedStateOf { titleState.text.isNotBlank() } }
    val servingsValid by remember {
        computedStateOf {
            val text = servingsState.text.toString()
            text.isBlank() || parseRecipeServings(text.trim()) != null
        }
    }
    val timeValid by remember {
        computedStateOf {
            val text = timeState.text.toString()
            text.isBlank() || text.trim().toIntOrNull()?.takeIf { v -> v > 0 } != null
        }
    }
    val parsedIngredients = ingredients.map { parseRecipeQuantity(it.quantity) }
    val ingredientsValid by remember {
        computedStateOf {
            ingredients.isNotEmpty() && ingredients.all { draft ->
                draft.name.isNotBlank() && parseRecipeQuantity(draft.quantity) != null
            }
        }
    }
    val stepsValid by remember {
        computedStateOf {
            steps.all { it.isBlank() } || steps.map { it.trim() }.all { it.isNotEmpty() }
        }
    }
    val nutritionValid by remember { computedStateOf { nutrition.all { it.valid } } }
    // `pendingPhotos` is a plain per-composition value, not snapshot state, so it keys
    // the derivation instead of being captured inside it.
    val canSave by remember(pendingPhotos) {
        computedStateOf {
            pendingPhotos == 0 &&
                titleFilled && ingredientsValid && stepsValid && servingsValid &&
                timeValid && nutritionValid
        }
    }

    // Dirty = any field drifted from the loaded recipe (or from the empty create
    // defaults); text fields are compared raw so even a reverted-looking edit that
    // differs by whitespace still counts as unsaved work. The baseline is snapshotted
    // ONCE: call sites recompute `initial` from live store flows on every
    // recomposition, so comparing against the parameter itself would flip dirty when
    // a background change (coach update_recipe, a product merge) lands with no user
    // edit and nag with a spurious discard prompt.
    val baseline = remember {
        // Fill every nutrition key: the live state always carries all seven, and a
        // caller's partial (or absent) map must not read as a changed total on open.
        initial.copy(
            nutrition = NutritionField.entries.associateWith {
                initial.nutrition[it].orEmpty()
            },
        )
    }
    // One data-class compare instead of an 11-term chain: a new editor field added
    // to the form must not also be added here (forgetting the second copy silently
    // drops unsaved-change protection for that field). pendingPhotos counts too —
    // picked photos are only appended on encode success, so without it a close
    // during encoding would discard them with no prompt. The compare reads the field
    // states, so it is derived: the body and the save bar flip a boolean instead of
    // rebuilding per keystroke. `images`/`pendingPhotos` are plain per-composition
    // values, so they key the derivation rather than being captured inside it.
    val dirty by remember(images, pendingPhotos) {
        derivedStateOf {
            pendingPhotos > 0 ||
                RecipeEditorInitial(
                    title = titleState.text.toString(),
                    ingredients = ingredients,
                    steps = steps,
                    servings = servingsState.text.toString(),
                    time = timeState.text.toString(),
                    notes = notesState.text.toString(),
                    images = images,
                    nutrition = nutrition.associate { it.field to it.state.text.toString() },
                ) != baseline
        }
    }
    var discardOpen by rememberSaveable { mutableStateOf(false) }
    // The fullscreen Dialog routes back press into onDismissRequest too, so this one
    // gate covers the close button, back and outside dismissal; Save bypasses it.
    val requestDismiss: () -> Unit = { if (dirty) discardOpen = true else onDismiss() }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    fun removePickedPhoto(uriKey: String) {
        pickedPhotoUris = pickedPhotoUris - uriKey
        encodedPhotos = encodedPhotos - uriKey
    }

    fun startEncoding(uriKey: String) {
        scope.launch {
            val dataUrl = photoEncoder(context, uriKey.toUri())
            if (uriKey !in pickedPhotoUris) return@launch
            when {
                dataUrl == null -> {
                    removePickedPhoto(uriKey)
                    photoError = true
                }
                dataUrl in originalImages || dataUrl in encodedPhotos.values -> {
                    removePickedPhoto(uriKey)
                    photoError = false
                }
                else -> {
                    encodedPhotos = encodedPhotos + (uriKey to dataUrl)
                    photoError = false
                }
            }
        }
    }

    // Restored URIs have no encoded map, whether their previous encode had finished or not.
    LaunchedEffect(Unit) {
        pickedPhotoUris.filter { it !in encodedPhotos }.forEach(::startEncoding)
    }

    val addPhotos = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MAX_RECIPE_PHOTOS),
    ) { uris ->
        val slots = (MAX_RECIPE_PHOTOS - originalImages.size - pickedPhotoUris.size)
            .coerceAtLeast(0)
        uris.take(slots).forEach { uri ->
            val uriKey = uri.toString()
            if (uriKey in pickedPhotoUris) return@forEach
            pickedPhotoUris = pickedPhotoUris + uriKey
            startEncoding(uriKey)
        }
    }

    fun saveRecipe() {
        if (!canSave) return
        // The field text is read here, not held in composition state: this runs on the
        // confirm tap, so reading it costs nothing outside it.
        val title = titleState.text.toString()
        val servings = servingsState.text.toString()
        val time = timeState.text.toString()
        val notes = notesState.text.toString()
        val cleanSteps = steps.map { it.trim() }
        val parsedServings = servings.trim().ifEmpty { null }?.let { parseRecipeServings(it) }
        val parsedTime = time.trim().ifEmpty { null }?.let { it.toIntOrNull()?.takeIf { v -> v > 0 } }
        val inputs = ingredients.mapIndexed { i, draft ->
            IngredientInput(
                name = draft.name.trim(),
                quantity = parsedIngredients[i] ?: 1.0,
                unit = draft.unit.trim().ifBlank { null },
            )
        }
        val parsedNutrition = nutrition.associate { it.field to it.parsed }
        onConfirm(
            RecipeDraft(
                title = title.trim(),
                ingredients = inputs,
                steps = cleanSteps.filter { it.isNotEmpty() },
                servings = parsedServings,
                timeMinutes = parsedTime,
                notes = notes.trim().ifBlank { null },
                images = images,
                caloriesKcal = parsedNutrition[NutritionField.CALORIES],
                proteinG = parsedNutrition[NutritionField.PROTEIN],
                carbsG = parsedNutrition[NutritionField.CARBS],
                fatG = parsedNutrition[NutritionField.FAT],
                fiberG = parsedNutrition[NutritionField.FIBER],
                sugarG = parsedNutrition[NutritionField.SUGAR],
                sodiumMg = parsedNutrition[NutritionField.SODIUM],
            )
        )
    }

    AppAdaptiveEditorDialog(
        onDismissRequest = requestDismiss,
        title = stringResource(if (editing) R.string.recipe_edit else R.string.recipe_add),
        modifier = modifier,
        // Save lives in the thumb-zone DirtySaveBar, not a top-right text button
        // half a screen away from the fields being edited (§5.3).
        bottomBar = {
            DirtySaveBar(
                visible = dirty,
                enabled = canSave,
                onSave = { saveRecipe() },
                // The full-screen dialog already applies the bottom safe-drawing
                // inset; the bar must not add a second nav/IME band.
                applyBottomInset = false,
            )
        },
    ) {
        Column(Modifier.fillMaxWidth()) {
            AppTextField(
                state = titleState,
                label = requiredLabel(R.string.recipe_field_title),
                singleLine = true,
                inputTransformation = InputTransformation.maxLengthTrim(MAX_TITLE_CHARS),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Words,
                    imeAction = ImeAction.Next,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("recipeTitleField"),
            )
            EditorSectionHeader(stringResource(R.string.recipe_field_photos))
            EditorPanel {
                if (photoError) {
                    ErrorInline(
                        stringResource(R.string.photos_add_failed),
                        // Concentric inside the 28dp EditorPanel: 28 − 20 = 8.
                        shape = RoundedCornerShape(Dimens.radiusPanelContent),
                    )
                }
                RecipePhotosSection(
                    images = images,
                    pending = pendingPhotos,
                    onAdd = {
                        photoError = false
                        addPhotos.launch(PhotoPicker.pickMultiVisual())
                    },
                    onRemove = { index ->
                        if (index < originalImages.size) {
                            originalImages = originalImages.filterIndexed { i, _ -> i != index }
                        } else {
                            removePickedPhoto(completedPhotoUris[index - originalImages.size])
                        }
                    },
                )
            }
            EditorSectionHeader(stringResource(R.string.recipe_field_ingredients))
            EditorPanel {
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(Dimens.space8),
                ) {
                    ingredients.forEachIndexed { index, draft ->
                        IngredientRow(
                            index = index,
                            draft = draft,
                            parsedQuantity = parsedIngredients[index],
                            canRemove = ingredients.size > 1,
                            onChange = { next ->
                                ingredients = ingredients.toMutableList().also { it[index] = next }
                            },
                            onRemove = {
                                ingredients =
                                    ingredients.toMutableList().also { it.removeAt(index) }
                            },
                        )
                    }
                    AppFilledTonalButton(
                        onClick = { ingredients = ingredients + IngredientDraft() },
                        leadingIcon = ImageVector.vectorResource(R.drawable.add),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("recipeIngredientAdd"),
                    ) { Text(stringResource(R.string.recipe_add_ingredient)) }
                }
            }
            EditorSectionHeader(stringResource(R.string.recipe_field_steps))
            EditorPanel {
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(Dimens.space8),
                ) {
                    steps.forEachIndexed { index, step ->
                        val stepState = rememberDraftTextFieldState(step) { next ->
                            steps = steps.toMutableList().also { it[index] = next }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            AppTextField(
                                state = stepState,
                                label = stringResource(R.string.recipe_field_step, index + 1),
                                singleLine = false,
                                inputTransformation = InputTransformation.maxLengthTrim(MAX_STEP_CHARS),
                                keyboardOptions = KeyboardOptions(
                                    capitalization = KeyboardCapitalization.Sentences,
                                ),
                                // radiusPanelContent: concentric inside the 28dp EditorPanel (28 − 20).
                                shape = RoundedCornerShape(Dimens.radiusPanelContent),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("recipeStep-$index"),
                            )
                            if (steps.size > 1) {
                                AppIconButton(
                                    onClick = {
                                        steps = steps.toMutableList().also { it.removeAt(index) }
                                    },
                                    modifier = Modifier.testTag("recipeStepRemove-$index"),
                                ) {
                                    Icon(
                                        ImageVector.vectorResource(R.drawable.close),
                                        contentDescription = stringResource(
                                            R.string.recipe_remove_step,
                                            index + 1
                                        ),
                                    )
                                }
                            }
                        }
                    }
                    AppFilledTonalButton(
                        onClick = { steps = steps + "" },
                        leadingIcon = ImageVector.vectorResource(R.drawable.add),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("recipeStepAdd"),
                    ) { Text(stringResource(R.string.recipe_add_step)) }
                }
            }
            Spacer(Modifier.height(Dimens.space16))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Dimens.space8),
            ) {
                AppTextField(
                    state = servingsState,
                    label = stringResource(R.string.recipe_field_servings),
                    singleLine = true,
                    isError = !servingsValid,
                    supportingText = if (!servingsValid) stringResource(R.string.recipe_servings_error) else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("recipeServingsField"),
                )
                AppTextField(
                    state = timeState,
                    label = stringResource(R.string.recipe_field_time),
                    trailingIcon = { UnitTrailing(R.string.unit_min) },
                    singleLine = true,
                    isError = !timeValid,
                    supportingText = if (!timeValid) stringResource(R.string.recipe_time_error) else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("recipeTimeField"),
                )
            }
            EditorSectionHeader(stringResource(R.string.recipe_field_nutrition))
            EditorPanel {
                NutritionFields(nutrition)
            }
            Spacer(Modifier.height(Dimens.space16))
            AppTextField(
                state = notesState,
                label = stringResource(R.string.recipe_field_notes),
                singleLine = false,
                inputTransformation = InputTransformation.maxLengthTrim(MAX_NOTES_CHARS),
                characterLimit = MAX_NOTES_CHARS,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("recipeNotesField"),
            )
            if (dirty) {
                // The DirtySaveBar floats over this column: the tail keeps the last
                // field reachable above it.
                Spacer(Modifier.height(Dimens.dirtySaveBarClearance))
            } else {
                Spacer(Modifier.height(Dimens.space24))
            }
        }
    }

    if (discardOpen) {
        ConfirmDialog(
            title = stringResource(R.string.goals_discard_title),
            text = stringResource(R.string.recipe_discard_text),
            confirmLabel = stringResource(R.string.action_discard),
            confirmTag = "recipeDiscardConfirm",
            destructive = true,
            onConfirm = onDismiss,
            onDismiss = { discardOpen = false },
        )
    }
}

internal val recipeEditorPanelShape = RoundedCornerShape(Dimens.radiusStackedOuter)

/** Quiet grouped card the editor stacks its sections into. */
@Composable
private fun EditorPanel(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = recipeEditorPanelShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                // 20dp inside the 28dp card (0.71); children at radiusPanelContent
                // (28 − 20 = 8) stay concentric with it.
                .padding(Dimens.space20),
            verticalArrangement = Arrangement.spacedBy(Dimens.space8),
            content = content,
        )
    }
}

/** Section title inside the editor: the shared floating-header treatment (24dp above,
 *  8dp below, emphasized, heading semantics). The editor column owns no spacing of its
 *  own, so the header's rhythm is exact; the dialog already supplies the horizontal
 *  gutter. */
@Composable
private fun EditorSectionHeader(title: String) {
    SectionHeader(title, horizontalPadding = 0.dp)
}

/** Upper bound for hand-typed quantities, matching the coach tools' cap: keeps a
 *  "1e400"-style paste finite-rejected and two summed slots from overflowing. */
internal const val MAX_UI_QUANTITY = 100_000.0

internal fun parseRecipeQuantity(text: String): Double? =
    parseLocalizedNumber(text)
        ?.takeIf { it > 0.0 && it <= MAX_UI_QUANTITY }

/** Servings are at least 1: a fractional value rescaled every logged portion through
 *  the macro math, so the field's existing error state rejects it up front. */
internal fun parseRecipeServings(text: String): Double? =
    parseRecipeQuantity(text)?.takeIf { it >= 1.0 }

internal fun parseNutritionValue(text: String): Double? =
    parseLocalizedNumber(text)
        ?.takeIf { it >= 0.0 && it <= MAX_UI_QUANTITY }
