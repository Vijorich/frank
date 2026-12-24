package app.frank.nutritionui

import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.frank.nutrition.Meal
import app.frank.nutrition.MealItem
import app.frank.nutrition.MealItemInput
import app.frank.nutrition.MealVariation
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.defaultTime
import app.frank.nutrition.generatedMealDescription
import app.frank.nutrition.logManualMeal
import app.frank.nutrition.logZone
import app.frank.ui.uiLocale
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.ZoneId
import java.util.Locale

/**
 * The saveable scalars of a meal draft. The [TextFieldState]s save themselves (they
 * carry selection and undo history), so they are not part of this payload.
 *
 * The three `initial*` values are the opened snapshot the dirty check compares
 * against. They are saved rather than recomputed because the default time is "now":
 * a recomputed baseline would mark an untouched restored draft dirty.
 */
@Serializable
internal data class MealDraftSnapshot(
    val mealType: String,
    val dateIso: String,
    val initialMealType: String,
    val initialTime: String,
    val initialDate: String,
    val touchedMacros: Int = 0,
    val items: List<MealItemInput> = emptyList(),
    val itemEditor: MealItemInput? = null,
    val itemEditorIndex: Int = -1,
    val itemsChanged: Boolean = false,
    val foodSearchOpen: Boolean = false,
    val acquireMenu: Boolean = false,
    val confirmDiscard: Boolean = false,
)

/** The outcome of [MealDraftState.save]; the dialog owns the busy flag and the
 *  snackbar copy, because only it knows how to say what happened. */
internal sealed interface MealSaveResult {
    /** The write landed. [logged] is the fresh log (the screen makes it undoable),
     *  null for an edit: an edit has no "delete the just-logged meal" action. */
    data class Saved(val logged: NutritionRepository.LoggedMeal?) : MealSaveResult

    /** The store write threw (not ready, disk). A retry can succeed, so the draft
     *  stays open with the typed values. */
    data object Failed : MealSaveResult

    /** The edited meal vanished under the dialog (coach delete, backup restore).
     *  A retry cannot succeed, so only discarding gets the user out. */
    data object Gone : MealSaveResult
}

/**
 * The full-screen meal draft: the field states, the typed-only guard over them, the
 * item rows, the recall refill and the repository write.
 *
 * [MealDialog] renders this and [rememberMealDraftState] owns its saveable slice, so
 * the save semantics and the dirty detection are exercisable without a composition.
 */
internal class MealDraftState(
    private val repo: NutritionRepository,
    private val existing: Meal?,
    private val editZone: ZoneId,
    private val locale: Locale,
    val macros: MealMacroFields,
    val description: TextFieldState,
    val time: TextFieldState,
    val notes: TextFieldState,
    snapshot: MealDraftSnapshot,
) {
    var mealType by mutableStateOf(snapshot.mealType)
    var dateIso by mutableStateOf(snapshot.dateIso)

    /** The meal's food rows before they are written. */
    var itemDrafts by mutableStateOf(snapshot.items)
        private set

    /** The row open in the item editor (null: closed) and its index (-1: a new row). */
    var itemEditor by mutableStateOf(snapshot.itemEditor)
    var itemEditorIndex by mutableStateOf(snapshot.itemEditorIndex)

    private var itemsChanged by mutableStateOf(snapshot.itemsChanged)
    var foodSearchOpen by mutableStateOf(snapshot.foodSearchOpen)
    var acquireMenu by mutableStateOf(snapshot.acquireMenu)
    var confirmDiscard by mutableStateOf(snapshot.confirmDiscard)

    // Bitmask of the macro fields the user typed into. Item sums and recall only
    // refill the rest: a hand-typed kcal must survive adding a food row. The mask is
    // saveable so the protection survives a process death too.
    private var touchedMacros by mutableStateOf(snapshot.touchedMacros)

    // The opened snapshot: the text each field was seeded with, not the parsed
    // values, so only a real edit reads as dirty.
    private val initialMealType = snapshot.initialMealType
    private val initialTime = snapshot.initialTime
    private val initialDate = snapshot.initialDate
    private val openedDraft: MealDraft =
        openedMealDraft(existing, initialMealType, initialTime, initialDate, locale)

    val descriptionText: String get() = description.text.toString()
    val timeText: String get() = time.text.toString()

    /** The typed text of the whole draft: the discard check and the save read it. */
    val draft: MealDraft
        get() = MealDraft(
            description = descriptionText,
            mealType = mealType,
            time = timeText,
            date = dateIso,
            notes = notes.text.toString(),
            nutrients = macros.texts(),
            itemsChanged = itemsChanged,
        )

    /** Closing the full-screen editor is the easiest way to lose a long draft, so any
     *  deviation from the opened snapshot asks before discarding. */
    val hasChanges: Boolean get() = draft.hasChanges(openedDraft)

    private fun isTouched(field: MealMacroField): Boolean =
        touchedMacros and (1 shl field.ordinal) != 0

    private fun markTouched(field: MealMacroField) {
        touchedMacros = touchedMacros or (1 shl field.ordinal)
    }

    /** InputTransformation runs on user edits only — programmatic writes go through
     *  `TextFieldState.setTextAndPlaceCursorAtEnd` and bypass it — so it is the exact
     *  signal for "the user typed here". */
    fun touchedByTyping(field: MealMacroField): InputTransformation =
        InputTransformation { markTouched(field) }

    private fun fillIfUntouched(field: MealMacroField, value: String) {
        if (!isTouched(field)) macros.setText(field, value)
    }

    /** The draft's own day, clock and zone: one zone for what is shown and what is
     *  written, so an untouched edit cannot land on a different instant. */
    fun setTime(hour: Int, minute: Int) {
        time.setTextAndPlaceCursorAtEnd("%02d:%02d".format(hour, minute))
    }

    /** Replace the draft's food rows and refill the untouched nutrient fields from
     *  their sums; a description the user has not written yet follows the row names. */
    fun applyItemDrafts(next: List<MealItemInput>) {
        val previousGenerated = generatedMealDescription(itemDrafts)
        // Meals logged before counted folding carry "A, A" auto descriptions; an
        // item edit keeps following those instead of treating them as hand-written.
        val previousRepeated = itemDrafts.joinToString(", ") { it.name }.trim()
        itemDrafts = next
        itemsChanged = true
        if (next.isEmpty()) return
        next.fieldSums(locale).forEach { (field, value) -> fillIfUntouched(field, value) }
        val currentDesc = descriptionText.trim()
        if (currentDesc.isBlank() || currentDesc == previousGenerated || currentDesc == previousRepeated) {
            val generated = generatedMealDescription(next)
            if (generated.isNotBlank()) description.setTextAndPlaceCursorAtEnd(generated)
        }
    }

    /** Fill a NEW entry's draft from a past meal. Add-only by design: an edit must not
     *  be restyled into a different variant, so the dialog offers the recall only for
     *  a new meal. */
    fun applyRecall(variation: MealVariation) {
        description.setTextAndPlaceCursorAtEnd(variation.display)
        mealType = normalizedMealType(variation.mealType)
        // The recall carries the secondary nutrients too: a variation was grouped from
        // meals that recorded them, and re-logging it must not silently zero the day's
        // fiber, sugar, caffeine or sodium.
        MealMacroField.entries.forEach { field ->
            fillIfUntouched(field, variation.fieldText(field, locale))
        }
    }

    /** The repository write. A store write can fail (not ready, disk); the caller
     *  reports it and keeps the typed values, because closing on a failed write would
     *  lose them silently. */
    fun save(): MealSaveResult {
        val fields = draft.toMealFields(existing, itemDrafts)
        val iso = draft.loggedAtIso(editZone)
        return runCatching {
            if (existing == null) {
                MealSaveResult.Saved(logManualMeal(repo, fields, iso))
            } else {
                val updated = repo.updateMeal(existing.id) { meal ->
                    meal.copy(
                        description = fields.description,
                        mealType = fields.mealType,
                        calories = fields.calories,
                        proteinG = fields.proteinG,
                        carbsG = fields.carbsG,
                        fatG = fields.fatG,
                        fiberG = fields.fiberG,
                        sugarG = fields.sugarG,
                        caffeineMg = fields.caffeineMg,
                        sodiumMg = fields.sodiumMg,
                        saturatedFatG = fields.saturatedFatG,
                        addedSugarG = fields.addedSugarG,
                        loggedAtIso = iso,
                        notes = fields.notes,
                    )
                } != null
                if (updated && itemsChanged) repo.replaceMealItems(existing.id, itemDrafts)
                if (updated) MealSaveResult.Saved(null) else MealSaveResult.Gone
            }
        }.getOrElse { MealSaveResult.Failed }
    }

    fun snapshot(): MealDraftSnapshot = MealDraftSnapshot(
        mealType = mealType,
        dateIso = dateIso,
        initialMealType = initialMealType,
        initialTime = initialTime,
        initialDate = initialDate,
        touchedMacros = touchedMacros,
        items = itemDrafts,
        itemEditor = itemEditor,
        itemEditorIndex = itemEditorIndex,
        itemsChanged = itemsChanged,
        foodSearchOpen = foodSearchOpen,
        acquireMenu = acquireMenu,
        confirmDiscard = confirmDiscard,
    )

    companion object {
        /**
         * The saveable slice of the draft: one serialized [MealDraftSnapshot], so a
         * nutrient added to the item model is carried by the same change instead of a
         * hand-written key that can silently restore as null.
         *
         * The field states are parameters, not payload: each is restored by its own
         * `TextFieldState.Saver` before this holder is restored.
         */
        fun saver(
            repo: NutritionRepository,
            existing: Meal?,
            editZone: ZoneId,
            locale: Locale,
            macros: MealMacroFields,
            description: TextFieldState,
            time: TextFieldState,
            notes: TextFieldState,
        ): Saver<MealDraftState, String> = Saver(
            save = { state ->
                mealDraftJson.encodeToString(MealDraftSnapshot.serializer(), state.snapshot())
            },
            restore = { encoded ->
                decodeDraft(encoded)?.let { snapshot ->
                    MealDraftState(
                        repo, existing, editZone, locale,
                        macros, description, time, notes,
                        snapshot,
                    )
                }
            },
        )
    }
}

/**
 * The full-screen meal draft, restored through [MealDraftState.saver] so rotation and
 * process death reopen the same values: the ViewModel persists the dialog's open
 * state (addingMeal / editingMealId), and the editing call site is keyed by meal id,
 * so another meal's abandoned draft can never be consumed.
 */
@Composable
internal fun rememberMealDraftState(
    repo: NutritionRepository,
    existing: Meal?,
    date: String,
    zone: ZoneId,
): MealDraftState {
    val stateKey = existing?.id
    // An edit stays in the meal's own log-time zone: the day it is shown under, the
    // clock prefilled here and the instant the save writes must be one zone, or
    // opening an edit after a profile-zone change and saving it untouched would
    // rewrite the timestamp to a different instant (and could move it a day).
    val editZone = existing?.let { it.logZone(zone) } ?: zone
    val locale = uiLocale()
    val initialMealType = rememberSaveable(stateKey) {
        normalizedMealType(existing?.mealType ?: defaultMealType(date, zone))
    }
    val initialTime = rememberSaveable(stateKey) {
        // The field's seed is the draft's own `HH:mm` model (MealDraftState saves and
        // parses it as `hour:minute`), so it stays on the 24-hour clock; the field
        // and the picker render it with the system 12/24-hour setting.
        existing?.let { timeOf(it.loggedAtIso, editZone, is24Hour = true, locale = locale) }
            ?: defaultTime(zone)
    }
    // The dialog opens on a diary day, and that day used to be a read-only caption. It
    // is now an editable field, so the opened day is the saveable dirty baseline
    // exactly like the type and the time above.
    val initialDate = rememberSaveable(stateKey) { date }
    // Field seeds are display numbers: the spec's own precision, written in the app
    // language's separator, so an untouched field reads the figure the diary shows.
    // `hasChanges` and the recall refill compare against the same seeds.
    val macros = rememberMealMacroFields(stateKey) { field ->
        field.spec.seed(existing?.nutrientValue(field), locale)
    }
    val description = rememberMealField(existing?.description ?: "", stateKey)
    val time = rememberMealField(initialTime, stateKey)
    val notes = rememberMealField(existing?.notes ?: "", stateKey)
    val opened = remember(stateKey) {
        MealDraftSnapshot(
            mealType = initialMealType,
            dateIso = initialDate,
            initialMealType = initialMealType,
            initialTime = initialTime,
            initialDate = initialDate,
            // A logged meal's own rows are the draft's starting rows.
            items = existing
                ?.let { meal -> repo.mealItemsFor(meal.id).map { it.toInput() } }
                .orEmpty(),
        )
    }
    return rememberSaveable(
        stateKey,
        saver = MealDraftState.saver(
            repo, existing, editZone, locale, macros, description, time, notes,
        ),
    ) {
        MealDraftState(repo, existing, editZone, locale, macros, description, time, notes, opened)
    }
}

/** A logged meal row as the editable draft row it opens as: one field each, no id and
 *  no sort index (both belong to the parent meal). */
internal fun MealItem.toInput(): MealItemInput = MealItemInput(
    name = name,
    quantity = quantity,
    unit = unit,
    grams = grams,
    calories = calories,
    proteinG = proteinG,
    carbsG = carbsG,
    fatG = fatG,
    fiberG = fiberG,
    sugarG = sugarG,
    caffeineMg = caffeineMg,
    sodiumMg = sodiumMg,
    saturatedFatG = saturatedFatG,
    addedSugarG = addedSugarG,
    source = source,
    sourceId = sourceId,
)

/** Tolerant of keys another build wrote: a restored draft must not be dropped because
 *  one nutrient was added or removed between the save and the restore. */
private val mealDraftJson = Json { ignoreUnknownKeys = true }

private fun decodeDraft(encoded: String): MealDraftSnapshot? = runCatching {
    mealDraftJson.decodeFromString(MealDraftSnapshot.serializer(), encoded)
}.getOrNull()
