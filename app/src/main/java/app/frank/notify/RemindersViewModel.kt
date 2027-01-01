package app.frank.notify

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import timber.log.Timber

sealed interface RemindersEffect {
    data class SnackDeleted(val index: Int, val reminder: MealReminder) : RemindersEffect
}

/** The screen's dialogs. Every picker carries the row it was opened from, so its
 *  `confirm` handler reads the target back from here and the screen holds no
 *  dialog state of its own. */
sealed interface ReminderDialog {
    /** Edits the meal slot at [index]; [hour]/[minute] seed the picker. */
    data class MealTime(val index: Int, val hour: Int, val minute: Int) : ReminderDialog

    /** Adds a snack; the picker starts at the current time. */
    data object AddSnack : ReminderDialog

    data object EveningTime : ReminderDialog

    data object WeeklyTime : ReminderDialog

    data object MeasurementTime : ReminderDialog

    data object WaterWake : ReminderDialog

    data object WaterSleep : ReminderDialog

    /** Editing one manual water hour: [index] null means "add a new slot". */
    data class WaterHour(val index: Int?, val hour: Int) : ReminderDialog

    /** The coach prompt sent from a meal notification. */
    data object ChatPrompt : ReminderDialog

    /** The evening-reminder body override. */
    data object EveningPrompt : ReminderDialog

    data object AddOneShot : ReminderDialog

    /** Picks the date recurring reminders resume on. */
    data object Pause : ReminderDialog
}

/**
 * The persisted encoding of [RemindersUiState.dialog] in the ViewModel's
 * [SavedStateHandle].
 *
 * A saved instance state outlives the process and the app version that wrote it, so
 * the format is a contract and starts with a schema version:
 *
 *     v1:<tag>[:<field>...]
 *
 * `<tag>` names the [ReminderDialog] variant; the positional fields are its payload
 * in declaration order, and an empty field is `null` (a new water slot has no
 * index). Anything this build cannot read — another version, an unknown tag, a
 * malformed field — decodes to no dialog: the slot is transient UI, and dropping it
 * beats failing the screen after an upgrade.
 */
internal object ReminderDialogCodec {

    private const val VERSION = "v1"
    private const val SEPARATOR = ':'

    fun encode(dialog: ReminderDialog): String = when (dialog) {
        ReminderDialog.AddSnack -> "add_snack"
        ReminderDialog.EveningTime -> "evening_time"
        ReminderDialog.WeeklyTime -> "weekly_time"
        ReminderDialog.MeasurementTime -> "measurement_time"
        ReminderDialog.WaterWake -> "water_wake"
        ReminderDialog.WaterSleep -> "water_sleep"
        ReminderDialog.ChatPrompt -> "chat_prompt"
        ReminderDialog.EveningPrompt -> "evening_prompt"
        ReminderDialog.AddOneShot -> "add_one_shot"
        ReminderDialog.Pause -> "pause"
        is ReminderDialog.MealTime ->
            "meal_time$SEPARATOR${dialog.index}$SEPARATOR${dialog.hour}$SEPARATOR${dialog.minute}"

        is ReminderDialog.WaterHour ->
            "water_hour$SEPARATOR${dialog.index ?: ""}$SEPARATOR${dialog.hour}"
    }.let { "$VERSION$SEPARATOR$it" }

    fun decode(raw: String?): ReminderDialog? {
        val parts = raw?.split(SEPARATOR) ?: return null
        if (parts.size < 2 || parts[0] != VERSION) return null
        return when (parts[1]) {
            "add_snack" -> ReminderDialog.AddSnack
            "evening_time" -> ReminderDialog.EveningTime
            "weekly_time" -> ReminderDialog.WeeklyTime
            "measurement_time" -> ReminderDialog.MeasurementTime
            "water_wake" -> ReminderDialog.WaterWake
            "water_sleep" -> ReminderDialog.WaterSleep
            "chat_prompt" -> ReminderDialog.ChatPrompt
            "evening_prompt" -> ReminderDialog.EveningPrompt
            "add_one_shot" -> ReminderDialog.AddOneShot
            "pause" -> ReminderDialog.Pause
            "meal_time" -> ReminderDialog.MealTime(
                index = parts.intAt(2) ?: return null,
                hour = parts.intAt(3) ?: return null,
                minute = parts.intAt(4) ?: return null,
            )

            "water_hour" -> {
                val indexField = parts.getOrNull(2) ?: return null
                val index = if (indexField.isEmpty()) {
                    null
                } else {
                    indexField.toIntOrNull() ?: return null
                }
                ReminderDialog.WaterHour(index = index, hour = parts.intAt(3) ?: return null)
            }

            else -> null
        }
    }

    private fun List<String>.intAt(position: Int): Int? =
        getOrNull(position)?.toIntOrNull()
}

@Immutable
data class RemindersUiState(
    val settings: ReminderSettings = ReminderSettings(),
    val dailyWaterMl: Int? = null,
    /** Water tracking is opt-in: while off the water reminder section is hidden. */
    val waterTrackingEnabled: Boolean = false,
    /** The one open dialog, null when none. A cadence picker being open also
     *  previews its toggle ON (see [CadenceRemindersSection]). */
    val dialog: ReminderDialog? = null,
    val writeFailed: Boolean = false,
)

class RemindersViewModel(
    private val deps: RemindersScreenDeps,
    private val savedState: SavedStateHandle,
) : ViewModel() {

    private val store = deps.reminderStore

    /** The open dialog, restored from [savedState] so a process death brings the
     *  screen back to the same dialog (the screen keeps no dialog flag of its own). */
    private val dialog = MutableStateFlow(
        ReminderDialogCodec.decode(savedState.get<String>(KEY_DIALOG)),
    )

    private val _effects = Channel<RemindersEffect>(Channel.BUFFERED)
    val effects: Flow<RemindersEffect> = _effects.receiveAsFlow()

    val state: StateFlow<RemindersUiState> = combine(
        store.settings,
        deps.goals,
        deps.nutritionSettings,
        dialog,
        store.lastWriteFailed,
    ) { settings, goals, nutritionSettings, openDialog, writeFailed ->
        RemindersUiState(
            settings = settings,
            dailyWaterMl = goals.dailyWaterMl?.takeIf { it > 0 },
            waterTrackingEnabled = nutritionSettings.waterTrackingEnabled,
            dialog = openDialog,
            writeFailed = writeFailed,
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        // The restored dialog rides the initial value: a process-death restore shows
        // the same dialog on the first frame, before the stores' first emission.
        RemindersUiState(settings = store.settings.value, dialog = dialog.value),
    )

    /** Opens [next]; opening another dialog replaces the current one. The saved state
     *  carries the slot, so process death restores it. */
    fun open(next: ReminderDialog) {
        dialog.value = next
        savedState[KEY_DIALOG] = ReminderDialogCodec.encode(next)
    }

    fun dismiss() {
        dialog.value = null
        savedState.remove<String>(KEY_DIALOG)
    }

    fun retryPersist() = store.retryPersist()

    fun setMealEnabled(on: Boolean) = store.setMealEnabled(on)

    fun confirmMealTime(hour: Int, minute: Int) {
        val edit = dialog.value as? ReminderDialog.MealTime ?: return
        store.setMealTime(edit.index, hour, minute)
        dismiss()
    }

    fun confirmAddSnack(hour: Int, minute: Int) {
        store.addSnack(hour, minute)
        dismiss()
    }

    /** §5.7 undo-first: deletes a snack reminder immediately and emits an undo effect. */
    fun deleteSnack(index: Int) {
        val reminder = state.value.settings.mealTimes.getOrNull(index) ?: return
        store.removeMealTime(index)
        _effects.trySend(RemindersEffect.SnackDeleted(index, reminder))
    }

    fun undoDeleteSnack(index: Int, reminder: MealReminder) {
        store.insertMealTime(index, reminder)
    }

    fun setWater(on: Boolean) {
        val s = state.value.settings
        val hours = when {
            s.waterSmartEnabled && on ->
                smartWaterHours(state.value.dailyWaterMl, s.waterWakeHour, s.waterSleepHour)
                    .ifEmpty { s.waterHours.ifEmpty { DEFAULT_WATER_HOURS } }

            else -> s.waterHours.ifEmpty { DEFAULT_WATER_HOURS }
        }
        store.setWater(on, hours)
    }

    fun applyWaterSmart(enabled: Boolean, wakeHour: Int, sleepHour: Int) {
        store.setWaterSmart(enabled, wakeHour, sleepHour)
        if (enabled) {
            smartWaterHours(state.value.dailyWaterMl, wakeHour, sleepHour)
                .takeIf { it.isNotEmpty() }
                ?.let { store.setWater(true, it) }
        } else {
            // Smart mode may have scheduled hours outside the manual 8..22 chip range
            // (wake 5 → hour 6): without trimming, an orphan alarm keeps firing with no
            // chip left to deselect it. Trim back to the manual range; the store's
            // default hours cover the all-outside case. Water's own on/off is untouched.
            val s = state.value.settings
            val manual = s.waterHours.filter { it in MANUAL_WATER_HOUR_RANGE }
                .ifEmpty { DEFAULT_WATER_HOURS }
            if (manual != s.waterHours) store.setWater(s.waterEnabled, manual)
        }
    }

    fun toggleWaterHour(hour: Int) {
        val s = state.value.settings
        val hours = s.waterHours.toMutableList()
        if (hour in hours) hours.remove(hour) else hours.add(hour)
        val next = hours.distinct().sorted()
        if (next.isEmpty()) return
        store.setWater(true, next)
    }

    /** Opens the editor for one manual hour; the hour itself is passed (not a list
     *  index) so the row and the stored list cannot disagree about which slot it is.
     *  Null means "add a new slot". */
    fun openWaterHourEdit(hour: Int?) {
        val hours = state.value.settings.waterHours
        if (hour == null) {
            val newHour = MANUAL_WATER_HOUR_RANGE.firstOrNull { it !in hours }
                ?: MANUAL_WATER_HOUR_RANGE.first
            open(ReminderDialog.WaterHour(index = null, hour = newHour))
            return
        }
        val index = hours.indexOf(hour)
        if (index < 0) {
            // The row that raised this is rendered from the same settings snapshot, so
            // a miss means the store moved under the tap: keep the old no-op, but make
            // it visible instead of swallowing the tap silently.
            Timber.w("openWaterHourEdit: hour %d is no longer in the stored list", hour)
            return
        }
        open(ReminderDialog.WaterHour(index = index, hour = hour))
    }

    fun confirmWaterHourEdit(hour: Int) {
        val edit = dialog.value as? ReminderDialog.WaterHour ?: return
        val hours = state.value.settings.waterHours.toMutableList()
        if (edit.index == null) hours.add(hour) else if (edit.index in hours.indices) hours[edit.index] =
            hour
        store.setWater(true, hours.distinct().sorted())
        dismiss()
    }

    fun eveningToggled(on: Boolean) {
        val s = state.value.settings
        if (on) open(ReminderDialog.EveningTime)
        else store.setEvening(false, s.eveningHour, s.eveningMinute)
    }

    fun confirmEvening(hour: Int, minute: Int) {
        store.setEvening(true, hour, minute)
        dismiss()
    }

    fun weeklyToggled(on: Boolean) {
        val s = state.value.settings
        if (on) open(ReminderDialog.WeeklyTime)
        else store.setWeekly(false, s.weeklyHour, s.weeklyDayOfWeek)
    }

    fun confirmWeekly(hour: Int, dayOfWeek: Int) {
        store.setWeekly(true, hour, dayOfWeek)
        dismiss()
    }

    fun setChatPrompt(text: String) = store.setChatPrompt(text)

    /** Body override for the evening-reminder notification. */
    fun setEveningPrompt(text: String) = store.setEveningChatPrompt(text)

    /** Same picker contract as the weekly toggle: ON previews immediately but
     *  persists only once a day and time are confirmed. */
    fun measurementToggled(on: Boolean) {
        val s = state.value.settings
        if (on) open(ReminderDialog.MeasurementTime)
        else store.setMeasurement(false, s.measurementHour, s.measurementMinute)
    }

    fun confirmMeasurement(hour: Int, minute: Int, dayOfWeek: Int) {
        store.setMeasurement(true, hour, minute, dayOfWeek)
        dismiss()
    }

    /** A dated one-shot from the add dialog: the date is a valid ISO string by
     *  construction, and the store converts it in the diary zone. */
    fun confirmAddOneShot(date: String, hour: Int, minute: Int, message: String) =
        store.addOneShotAt(date, hour, minute, message)

    fun deleteOneShot(id: String) = store.removeOneShot(id)

    /** Pauses recurring reminders through the day before [date]. */
    fun confirmPause(date: String) = store.setPausedUntil(date)

    fun resumeNow() = store.setPausedUntil(null)

    fun confirmWaterWake(hour: Int) {
        applyWaterSmart(true, hour, state.value.settings.waterSleepHour)
        dismiss()
    }

    fun confirmWaterSleep(hour: Int) {
        applyWaterSmart(true, state.value.settings.waterWakeHour, hour)
        dismiss()
    }

    companion object {
        /** Saved-state key of the open dialog; the value is [ReminderDialogCodec]'s string. */
        const val KEY_DIALOG = "reminders.dialog"
    }
}
