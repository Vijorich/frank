@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.frank.notify

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import app.frank.R
import app.frank.ui.AppButton
import app.frank.ui.AppTextButton
import app.frank.ui.AppTextField
import app.frank.ui.AppTimePickerDialog
import app.frank.ui.DateTimeFields
import app.frank.ui.DiaryDatePickerDialog
import app.frank.ui.Dimens
import app.frank.ui.DropdownSelector
import app.frank.ui.uiLocale
import kotlinx.collections.immutable.toImmutableList
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * The screen's one dialog slot: [RemindersUiState.dialog] names the open dialog and
 * `null` closes it, so its identity, its target row and its dismissal live in one
 * piece of state.
 */
@Composable
internal fun RemindersDialogs(
    state: RemindersUiState,
    onDismiss: () -> Unit,
    onSetChatPrompt: (String) -> Unit,
    onSetEveningPrompt: (String) -> Unit,
    onConfirmMealTime: (hour: Int, minute: Int) -> Unit,
    onConfirmAddSnack: (hour: Int, minute: Int) -> Unit,
    onConfirmEvening: (hour: Int, minute: Int) -> Unit,
    onConfirmWeekly: (hour: Int, dayOfWeek: Int) -> Unit,
    onConfirmMeasurement: (hour: Int, minute: Int, dayOfWeek: Int) -> Unit,
    onConfirmWaterWake: (hour: Int) -> Unit,
    onConfirmWaterSleep: (hour: Int) -> Unit,
    onConfirmWaterHour: (hour: Int) -> Unit,
    onAddOneShot: (date: String, hour: Int, minute: Int, message: String) -> Unit,
    onConfirmPause: (date: String) -> Unit,
    aiFeaturesEnabled: Boolean = true,
) {
    val settings = state.settings
    when (val dialog = state.dialog) {
        null -> Unit

        ReminderDialog.ChatPrompt -> if (aiFeaturesEnabled) {
            ChatPromptDialog(
                initial = settings.chatPrompt,
                onDismiss = onDismiss,
                onSave = {
                    onSetChatPrompt(it)
                    onDismiss()
                },
            )
        } else {
            // A dialog slot restored across process death while AI is off has
            // no surface: dismiss it so it does not linger in the VM state
            // and reappear when AI is switched back on.
            LaunchedEffect(Unit) { onDismiss() }
        }

        ReminderDialog.EveningPrompt -> ChatPromptDialog(
            title = stringResource(R.string.reminders_evening_prompt),
            initial = settings.eveningChatPrompt,
            onDismiss = onDismiss,
            onSave = {
                onSetEveningPrompt(it)
                onDismiss()
            },
        )

        ReminderDialog.AddOneShot -> OneShotDialog(
            zone = settings.zone(),
            onDismiss = onDismiss,
            onSave = { date, hour, minute, message ->
                onAddOneShot(date.toString(), hour, minute, message)
                onDismiss()
            },
        )

        ReminderDialog.Pause -> {
            val today = LocalDate.now(settings.zone())
            DiaryDatePickerDialog(
                // A pause resumes ON the picked date: tomorrow is the sensible first
                // choice (one quiet day), capped a year out. The floor matters as
                // much as the cap — a resume date at or before today is not a pause,
                // it is a no-op that still persists and renders as "paused".
                initialDate = today.plusDays(1),
                minDate = today.plusDays(1),
                maxDate = today.plusYears(1),
                onDateChange = { onConfirmPause(it.toString()) },
                onDismiss = onDismiss,
            )
        }

        is ReminderDialog.MealTime -> ReminderTimePicker(
            title = stringResource(
                mealReminderLabelRes(
                    settings.mealTimes.getOrNull(dialog.index)?.type ?: MealReminder.TYPE_SNACK
                )
            ),
            initialHour = dialog.hour,
            initialMinute = dialog.minute,
            onDismiss = onDismiss,
            onConfirm = onConfirmMealTime,
        )

        ReminderDialog.AddSnack -> {
            val now = LocalTime.now(ZoneId.systemDefault())
            ReminderTimePicker(
                title = stringResource(R.string.reminders_add_snack),
                initialHour = now.hour,
                initialMinute = now.minute,
                onDismiss = onDismiss,
                onConfirm = onConfirmAddSnack,
            )
        }

        ReminderDialog.EveningTime -> ReminderTimePicker(
            initialHour = settings.eveningHour,
            initialMinute = settings.eveningMinute,
            onDismiss = onDismiss,
            onConfirm = onConfirmEvening,
        )

        ReminderDialog.WeeklyTime -> ReminderTimePicker(
            initialHour = settings.weeklyHour,
            initialMinute = 0,
            initialDayOfWeek = settings.weeklyDayOfWeek,
            showDayPicker = true,
            onDismiss = onDismiss,
            onConfirmWithDay = { hour, _, day -> onConfirmWeekly(hour, day) },
        )

        ReminderDialog.MeasurementTime -> ReminderTimePicker(
            initialHour = settings.measurementHour,
            initialMinute = settings.measurementMinute,
            initialDayOfWeek = settings.measurementDayOfWeek,
            showDayPicker = true,
            onDismiss = onDismiss,
            onConfirmWithDay = onConfirmMeasurement,
        )

        ReminderDialog.WaterWake -> ReminderTimePicker(
            title = stringResource(R.string.reminders_water_wake),
            initialHour = settings.waterWakeHour,
            initialMinute = 0,
            onDismiss = onDismiss,
            onConfirm = { hour, _ -> onConfirmWaterWake(hour) },
        )

        ReminderDialog.WaterSleep -> ReminderTimePicker(
            title = stringResource(R.string.reminders_water_sleep),
            initialHour = settings.waterSleepHour,
            initialMinute = 0,
            onDismiss = onDismiss,
            onConfirm = { hour, _ -> onConfirmWaterSleep(hour) },
        )

        is ReminderDialog.WaterHour -> ReminderTimePicker(
            title = stringResource(
                if (dialog.index == null) R.string.reminders_add_time else R.string.reminders_time,
            ),
            initialHour = dialog.hour,
            initialMinute = 0,
            onDismiss = onDismiss,
            // Water reminders fire on the hour: the minute picker is ignored, like the
            // weekly digest picker's.
            onConfirm = { hour, _ -> onConfirmWaterHour(hour) },
        )
    }
}

@Composable
private fun ReminderTimePicker(
    initialHour: Int,
    initialMinute: Int,
    onDismiss: () -> Unit,
    onConfirm: (hour: Int, minute: Int) -> Unit = { _, _ -> },
    title: String = stringResource(R.string.reminders_time),
    showDayPicker: Boolean = false,
    initialDayOfWeek: Int = 7,
    onConfirmWithDay: ((hour: Int, minute: Int, dayOfWeek: Int) -> Unit)? = null,
) {
    var day by rememberSaveable { mutableIntStateOf(initialDayOfWeek.coerceIn(1, 7)) }
    val weekdayOptions = (1..7).map { it to weekdayLabel(it, full = true) }.toImmutableList()
    AppTimePickerDialog(
        title = title,
        initialHour = initialHour,
        initialMinute = initialMinute,
        onDismiss = onDismiss,
        onConfirm = { pickedHour, pickedMinute ->
            onConfirmWithDay?.invoke(pickedHour, pickedMinute, day)
                ?: onConfirm(pickedHour, pickedMinute)
        },
        confirmTag = "reminderTimePickerConfirm",
        cancelTag = "reminderTimePickerCancel",
        leadingContent = if (showDayPicker) {
            {
                // Seven weekday options were a wrapping chip group in the picker
                // dialog; the one-line field keeps the day choice compact and
                // matches the app's other fixed-choice pickers.
                DropdownSelector(
                    options = weekdayOptions,
                    selected = day,
                    onSelect = { picked -> if (picked != null) day = picked },
                    label = stringResource(R.string.reminder_weekday_label),
                    tagFor = { "reminderWeekday-$it" },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Dimens.space16)
                        .testTag("reminderWeekdayField"),
                )
                Spacer(Modifier.height(Dimens.space16))
            }
        } else {
            null
        },
    )
}

@Composable
private fun ChatPromptDialog(
    initial: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    title: String = stringResource(R.string.reminders_chat_prompt),
) {
    val state = rememberSaveable(initial, saver = TextFieldState.Saver) {
        TextFieldState(initial)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            AppTextField(
                state = state,
                label = stringResource(R.string.reminders_chat_prompt_hint),
                inputTransformation = InputTransformation.maxLengthTrim(
                    ReminderSettings.MAX_CHAT_PROMPT_CHARS
                ),
                characterLimit = ReminderSettings.MAX_CHAT_PROMPT_CHARS,
                // The prompt is a sentence sent to the chat: it starts
                // capitalized, like the composer's own field.
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("remindersChatPromptField"),
            )
        },
        confirmButton = {
            AppButton(
                onClick = { onSave(state.text.toString()) },
                modifier = Modifier.testTag("remindersChatPromptSave"),
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = {
            AppTextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

/** Add-reminder dialog: the message plus the shared date/time fields (each opens
 *  its own picker), defaulting to today at the current time in the diary zone. */
@Composable
private fun OneShotDialog(
    zone: ZoneId,
    onDismiss: () -> Unit,
    onSave: (date: LocalDate, hour: Int, minute: Int, message: String) -> Unit,
) {
    val now = remember(zone) { java.time.ZonedDateTime.now(zone) }
    var date by remember { mutableStateOf(LocalDate.now(zone)) }
    var hour by remember { mutableIntStateOf(now.hour) }
    var minute by remember { mutableIntStateOf(now.minute) }
    val messageState = remember { TextFieldState() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.reminders_oneshot_add)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.space12)) {
                AppTextField(
                    state = messageState,
                    label = stringResource(R.string.reminders_oneshot_message_hint),
                    inputTransformation = InputTransformation.maxLengthTrim(
                        OneShotReminder.MAX_MESSAGE_CHARS
                    ),
                    characterLimit = OneShotReminder.MAX_MESSAGE_CHARS,
                    // A one-shot is a sentence about a commitment, like the
                    // coach prompt it sits next to.
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("oneshotMessageField"),
                )
                DateTimeFields(
                    date = date,
                    hour = hour,
                    minute = minute,
                    onDateChange = { date = it },
                    onTimeChange = { h, m -> hour = h; minute = m },
                    dateFormat = null,
                    locale = uiLocale(),
                )
            }
        },
        confirmButton = {
            // The message is the reminder: without it there is nothing to say
            // at the promised moment. (The coach-side add_reminder requires it
            // the same way.)
            AppButton(
                onClick = { onSave(date, hour, minute, messageState.text.toString()) },
                enabled = messageState.text.isNotBlank(),
                modifier = Modifier.testTag("oneshotSave"),
            ) { Text(stringResource(R.string.reminders_oneshot_save)) }
        },
        dismissButton = {
            AppTextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}
