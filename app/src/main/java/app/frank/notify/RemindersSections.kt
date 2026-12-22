@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.frank.notify

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import app.frank.R
import app.frank.nutrition.NutritionFormats
import app.frank.settings.LocalDateFormat
import app.frank.ui.AppActionsMenu
import app.frank.ui.AppButton
import app.frank.ui.AppIconButton
import app.frank.ui.CalloutInline
import app.frank.ui.Dimens
import app.frank.ui.ExpressiveListItem
import app.frank.ui.ExpressiveStackedGroup
import app.frank.ui.ExpressiveToggleItem
import app.frank.ui.ExpressiveTrailingIcon
import app.frank.ui.FrankTextStyles
import app.frank.ui.MenuAction
import app.frank.ui.RowMenuState
import app.frank.ui.VerticalDisclosure
import app.frank.ui.pressPosition
import app.frank.ui.rememberIs24Hour
import app.frank.ui.screenGutter
import app.frank.ui.stackedListItemPosition
import app.frank.ui.uiLocale
import kotlinx.collections.immutable.toImmutableList
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** One time formatter for every row: building a DateTimeFormatter per row per
 *  recomposition is a heavy allocation on a screen that re-renders its rows on
 *  every toggle. [NutritionFormats.timeFormatter] is the one clock rule the app
 *  shares: `HH:mm` on a 24-hour system, `h:mm a` on a 12-hour one, exactly what
 *  `rememberTimePickerState`'s `is24HourFormat` gives the picker beside it. */
internal class TimeLabels(private val formatter: DateTimeFormatter) {

    fun at(hour: Int, minute: Int): String = formatter.format(LocalTime.of(hour, minute))

    fun hour(hour: Int): String = at(hour, 0)
}

@Composable
internal fun rememberTimeLabels(): TimeLabels {
    val locale = uiLocale()
    val is24Hour = rememberIs24Hour()
    return remember(locale, is24Hour) {
        TimeLabels(NutritionFormats.timeFormatter(locale, is24Hour))
    }
}

@Composable
internal fun weekdayLabel(dayOfWeek: Int, full: Boolean = false): String =
    java.time.DayOfWeek.of(dayOfWeek.coerceIn(1, 7)).getDisplayName(
        if (full) java.time.format.TextStyle.FULL else java.time.format.TextStyle.SHORT,
        uiLocale(),
    )

internal fun mealReminderLabelRes(type: String): Int = when (type) {
    MealReminder.TYPE_BREAKFAST -> R.string.meal_type_breakfast
    MealReminder.TYPE_LUNCH -> R.string.meal_type_lunch
    MealReminder.TYPE_DINNER -> R.string.meal_type_dinner
    else -> R.string.meal_type_snack
}

@Composable
internal fun TimeMeta(text: String) {
    Text(
        text,
        // The row's primary datum: the time is why a reminder row exists (§5.2).
        style = FrankTextStyles.rowValue(MaterialTheme.typography),
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
    )
}

@Composable
internal fun PermissionCard(
    title: String,
    message: String,
    buttonLabel: String,
    onGrant: () -> Unit,
    buttonTag: String? = null,
) {
    val container = MaterialTheme.colorScheme.secondaryContainer
    val contentColor = MaterialTheme.colorScheme.onSecondaryContainer
    CalloutInline(
        message = message,
        container = container,
        contentColor = contentColor,
        leading = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = contentColor,
            )
        },
        modifier = Modifier
            .padding(horizontal = screenGutter()),
    ) {
        AppButton(
            onClick = onGrant,
            modifier = Modifier
                .fillMaxWidth()
                .let { m -> if (buttonTag != null) m.testTag(buttonTag) else m },
        ) {
            Text(buttonLabel)
        }
    }
}

@Composable
internal fun MealRemindersSection(
    settings: ReminderSettings,
    timeLabels: TimeLabels,
    onSetMealEnabled: (Boolean) -> Unit,
    onRequestDeleteSnack: (Int) -> Unit,
    onOpenDialog: (ReminderDialog) -> Unit,
) {
    val mealCount = if (settings.mealEnabled) settings.mealTimes.size + 2 else 1
    ExpressiveStackedGroup(
        Modifier.padding(horizontal = screenGutter()),
        // Conditional rows ride outside the seamed rows column, with the
        // seam inside the clipped bounds (phantom-padding fix, DESIGN.md
        // §3.5 "Settings stacked rows", user decision 2026-12-07).
        trailing = {
            VerticalDisclosure(
                visible = settings.mealEnabled,
                leadingGap = Dimens.stackedListGap,
            ) {
                ExpressiveStackedGroup {
                    settings.mealTimes.forEachIndexed { index, reminder ->
                        val position = stackedListItemPosition(index + 1, mealCount)
                        if (reminder.isSnack) {
                            val editLabel = stringResource(R.string.action_edit)
                            val deleteLabel = stringResource(R.string.action_delete)
                            val moreLabel = stringResource(R.string.cd_more)
                            val menuState = remember { RowMenuState() }
                            // One overflow owns the snack's actions (Edit +
                            // Delete), same as every other list row.
                            Box(Modifier.fillMaxWidth()) {
                                ExpressiveListItem(
                                    headline = stringResource(mealReminderLabelRes(reminder.type)),
                                    modifier = Modifier
                                        .testTag("remindersMealTime$index"),
                                    position = position,
                                    trailing = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            TimeMeta(
                                                timeLabels.at(reminder.hour, reminder.minute)
                                            )
                                            Spacer(Modifier.width(Dimens.space8))
                                            AppIconButton(
                                                onClick = { menuState.openAtLastPress() },
                                                modifier = Modifier
                                                    .pressPosition(menuState)
                                                    .testTag("remindersSnackMenu$index"),
                                            ) {
                                                Icon(
                                                    ImageVector.vectorResource(R.drawable.more_vert),
                                                    contentDescription = moreLabel,
                                                )
                                            }
                                        }
                                    },
                                    onClick = {
                                        onOpenDialog(
                                            ReminderDialog.MealTime(
                                                index,
                                                reminder.hour,
                                                reminder.minute,
                                            )
                                        )
                                    },
                                    onLongClickLabel = moreLabel,
                                    menuState = menuState,
                                )
                                AppActionsMenu(
                                    expanded = menuState.expanded,
                                    onDismissRequest = { menuState.close() },
                                    offset = menuState.offset,
                                    dragState = menuState,
                                    actions = listOf(
                                        MenuAction(editLabel) {
                                            onOpenDialog(
                                                ReminderDialog.MealTime(
                                                    index,
                                                    reminder.hour,
                                                    reminder.minute,
                                                )
                                            )
                                        },
                                        MenuAction(
                                            deleteLabel,
                                            destructive = true,
                                            tag = "remindersDeleteSnack$index",
                                        ) {
                                            onRequestDeleteSnack(index)
                                        },
                                    ).toImmutableList(),
                                )
                            }
                        } else {
                            ExpressiveListItem(
                                headline = stringResource(mealReminderLabelRes(reminder.type)),
                                modifier = Modifier
                                    .testTag("remindersMealTime$index"),
                                position = position,
                                trailing = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        TimeMeta(timeLabels.at(reminder.hour, reminder.minute))
                                        Spacer(Modifier.width(Dimens.space8))
                                        ExpressiveTrailingIcon(
                                            ImageVector.vectorResource(R.drawable.schedule)
                                        )
                                    }
                                },
                                onClick = {
                                    onOpenDialog(
                                        ReminderDialog.MealTime(
                                            index,
                                            reminder.hour,
                                            reminder.minute,
                                        )
                                    )
                                },
                            )
                        }
                    }
                    ExpressiveListItem(
                        headline = stringResource(R.string.reminders_add_snack),
                        onClick = { onOpenDialog(ReminderDialog.AddSnack) },
                        modifier = Modifier
                            .testTag("remindersAddSnackRow"),
                        position = stackedListItemPosition(settings.mealTimes.size + 1, mealCount),
                        trailing = {
                            ExpressiveTrailingIcon(
                                ImageVector.vectorResource(R.drawable.add),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        },
                    )
                }
            }
        },
    ) {
        ExpressiveToggleItem(
            title = stringResource(R.string.reminders_meal),
            checked = settings.mealEnabled,
            onCheckedChange = onSetMealEnabled,
            modifier = Modifier
                .testTag("remindersMealToggle"),
            position = stackedListItemPosition(0, mealCount),
        )
    }
}

@Composable
internal fun WaterRemindersSection(
    waterTrackingEnabled: Boolean,
    settings: ReminderSettings,
    timeLabels: TimeLabels,
    onSetWater: (Boolean) -> Unit,
    onApplyWaterSmart: (on: Boolean, wakeHour: Int, sleepHour: Int) -> Unit,
    onToggleWaterHour: (Int) -> Unit,
    onOpenWaterHourEdit: (Int?) -> Unit,
    onOpenDialog: (ReminderDialog) -> Unit,
) {
    // Water reminders are a tracking surface: while water tracking is off the
    // section is hidden entirely and no water alarm is armed.
    if (waterTrackingEnabled) {
        val manualHours = remember(settings.waterHours) { settings.waterHours.sorted() }
        val manualRows = manualHours.size
        val waterCount = when {
            !settings.waterEnabled -> 1
            settings.waterSmartEnabled -> 4
            else -> 2 + manualRows + 1
        }
        ExpressiveStackedGroup(
            Modifier.padding(start = screenGutter(), top = Dimens.space12, end = screenGutter()),
            trailing = {
                VerticalDisclosure(
                    visible = settings.waterEnabled,
                    leadingGap = Dimens.stackedListGap,
                ) {
                    ExpressiveStackedGroup {
                        ExpressiveToggleItem(
                            title = stringResource(R.string.reminders_water_smart),
                            checked = settings.waterSmartEnabled,
                            onCheckedChange = { on ->
                                onApplyWaterSmart(
                                    on,
                                    settings.waterWakeHour,
                                    settings.waterSleepHour
                                )
                            },
                            modifier = Modifier
                                .testTag("waterSmartToggle"),
                            position = stackedListItemPosition(1, waterCount),
                        )
                        if (settings.waterSmartEnabled) {
                            ExpressiveListItem(
                                headline = stringResource(R.string.reminders_water_wake),
                                modifier = Modifier
                                    .testTag("waterWakeHourRow"),
                                position = stackedListItemPosition(2, waterCount),
                                trailing = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        TimeMeta(timeLabels.hour(settings.waterWakeHour))
                                        Spacer(Modifier.width(Dimens.space8))
                                        ExpressiveTrailingIcon(
                                            ImageVector.vectorResource(R.drawable.schedule)
                                        )
                                    }
                                },
                                onClick = { onOpenDialog(ReminderDialog.WaterWake) },
                            )
                            ExpressiveListItem(
                                headline = stringResource(R.string.reminders_water_sleep),
                                modifier = Modifier
                                    .testTag("waterSleepHourRow"),
                                position = stackedListItemPosition(3, waterCount),
                                trailing = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        TimeMeta(timeLabels.hour(settings.waterSleepHour))
                                        Spacer(Modifier.width(Dimens.space8))
                                        ExpressiveTrailingIcon(
                                            ImageVector.vectorResource(R.drawable.schedule)
                                        )
                                    }
                                },
                                onClick = { onOpenDialog(ReminderDialog.WaterSleep) },
                            )
                        } else {
                            manualHours.forEachIndexed { index, hour ->
                                val rowPosition = stackedListItemPosition(2 + index, waterCount)
                                ExpressiveListItem(
                                    headline = timeLabels.hour(hour),
                                    modifier = Modifier.testTag("waterHour$hour"),
                                    position = rowPosition,
                                    trailing = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            // The store keeps at least one hour: no remove
                                            // affordance while it is the only one left.
                                            if (manualHours.size > 1) {
                                                ExpressiveTrailingIcon(
                                                    icon = ImageVector.vectorResource(R.drawable.remove),
                                                    contentDescription = stringResource(R.string.reminders_remove_time),
                                                    onClick = { onToggleWaterHour(hour) },
                                                    modifier = Modifier
                                                        .testTag("waterHourRemove$hour"),
                                                )
                                            }
                                            ExpressiveTrailingIcon(
                                                ImageVector.vectorResource(R.drawable.schedule)
                                            )
                                        }
                                    },
                                    onClick = { onOpenWaterHourEdit(hour) },
                                )
                            }
                            ExpressiveListItem(
                                headline = stringResource(R.string.reminders_add_time),
                                modifier = Modifier
                                    .testTag("waterAddHourRow"),
                                position = stackedListItemPosition(
                                    2 + manualRows,
                                    waterCount
                                ),
                                trailing = {
                                    ExpressiveTrailingIcon(
                                        ImageVector.vectorResource(R.drawable.add),
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                },
                                onClick = { onOpenWaterHourEdit(null) },
                            )
                        }
                    }
                }
            },
        ) {
            ExpressiveToggleItem(
                title = stringResource(R.string.reminders_water),
                checked = settings.waterEnabled,
                onCheckedChange = onSetWater,
                modifier = Modifier
                    .testTag("remindersWaterToggle"),
                position = stackedListItemPosition(0, waterCount),
            )
        }
    }
}

@Composable
internal fun CadenceRemindersSection(
    settings: ReminderSettings,
    timeLabels: TimeLabels,
    dialog: ReminderDialog?,
    onEveningToggled: (Boolean) -> Unit,
    onWeeklyToggled: (Boolean) -> Unit,
    onMeasurementToggled: (Boolean) -> Unit,
    onOpenDialog: (ReminderDialog) -> Unit,
) {
    // The evening/weekly toggles preview ON while their picker is open, but the
    // store only turns on once a time is confirmed: cancelling the picker
    // reverts the toggle to OFF (F-23), while an already-enabled reminder
    // opened from its time row keeps its stored time through a cancel.
    val eveningActive = settings.eveningEnabled || dialog == ReminderDialog.EveningTime
    val eveningCount = if (eveningActive) 3 else 1
    ExpressiveStackedGroup(
        Modifier.padding(start = screenGutter(), top = Dimens.space12, end = screenGutter()),
        trailing = {
            VerticalDisclosure(
                visible = eveningActive,
                leadingGap = Dimens.stackedListGap,
            ) {
                // The disclosure lambda is a plain slot: two rows need the
                // nested group to lay out, exactly like the meal section's.
                ExpressiveStackedGroup {
                    ExpressiveListItem(
                        headline = stringResource(R.string.reminders_time),
                        position = stackedListItemPosition(1, eveningCount),
                        modifier = Modifier.testTag("remindersEveningTimeRow"),
                        trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TimeMeta(
                                    timeLabels.at(settings.eveningHour, settings.eveningMinute)
                                )
                                Spacer(Modifier.width(Dimens.space8))
                                ExpressiveTrailingIcon(
                                    ImageVector.vectorResource(R.drawable.schedule)
                                )
                            }
                        },
                        onClick = { onOpenDialog(ReminderDialog.EveningTime) },
                    )
                    ExpressiveListItem(
                        headline = stringResource(R.string.reminders_evening_prompt),
                        supportingText = settings.eveningChatPrompt.ifBlank {
                            stringResource(R.string.reminders_evening_prompt_desc)
                        },
                        supportingMaxLines = if (settings.eveningChatPrompt.isBlank()) 1 else 2,
                        position = stackedListItemPosition(2, eveningCount),
                        modifier = Modifier.testTag("remindersEveningPromptRow"),
                        trailing = {
                            ExpressiveTrailingIcon(ImageVector.vectorResource(R.drawable.edit))
                        },
                        onClick = { onOpenDialog(ReminderDialog.EveningPrompt) },
                    )
                }
            }
        },
    ) {
        ExpressiveToggleItem(
            title = stringResource(R.string.reminders_evening),
            subtitle = stringResource(R.string.reminders_evening_desc),
            checked = eveningActive,
            onCheckedChange = onEveningToggled,
            position = stackedListItemPosition(0, eveningCount),
            modifier = Modifier.testTag("remindersEveningToggle"),
        )
    }

    val weeklyActive = settings.weeklyEnabled || dialog == ReminderDialog.WeeklyTime
    val weeklyCount = if (weeklyActive) 2 else 1
    ExpressiveStackedGroup(
        Modifier.padding(start = screenGutter(), top = Dimens.space12, end = screenGutter()),
        trailing = {
            VerticalDisclosure(
                visible = weeklyActive,
                leadingGap = Dimens.stackedListGap,
            ) {
                ExpressiveListItem(
                    headline = stringResource(R.string.reminders_time),
                    position = stackedListItemPosition(1, weeklyCount),
                    modifier = Modifier.testTag("remindersWeeklyTimeRow"),
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TimeMeta(
                                stringResource(
                                    R.string.meta_separator,
                                    weekdayLabel(settings.weeklyDayOfWeek),
                                    timeLabels.hour(settings.weeklyHour),
                                ),
                            )
                            Spacer(Modifier.width(Dimens.space8))
                            ExpressiveTrailingIcon(
                                ImageVector.vectorResource(R.drawable.schedule)
                            )
                        }
                    },
                    onClick = { onOpenDialog(ReminderDialog.WeeklyTime) },
                )
            }
        },
    ) {
        ExpressiveToggleItem(
            title = stringResource(R.string.reminders_weekly),
            checked = weeklyActive,
            onCheckedChange = onWeeklyToggled,
            position = stackedListItemPosition(0, weeklyCount),
            modifier = Modifier.testTag("remindersWeeklyToggle"),
        )
    }

    // Same preview-then-confirm contract as the weekly toggle.
    val measurementActive =
        settings.measurementEnabled || dialog == ReminderDialog.MeasurementTime
    val measurementCount = if (measurementActive) 2 else 1
    ExpressiveStackedGroup(
        Modifier.padding(start = screenGutter(), top = Dimens.space12, end = screenGutter()),
        trailing = {
            VerticalDisclosure(
                visible = measurementActive,
                leadingGap = Dimens.stackedListGap,
            ) {
                ExpressiveListItem(
                    headline = stringResource(R.string.reminders_time),
                    position = stackedListItemPosition(1, measurementCount),
                    modifier = Modifier.testTag("remindersMeasurementTimeRow"),
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TimeMeta(
                                stringResource(
                                    R.string.meta_separator,
                                    weekdayLabel(settings.measurementDayOfWeek),
                                    timeLabels.at(
                                        settings.measurementHour,
                                        settings.measurementMinute,
                                    ),
                                ),
                            )
                            Spacer(Modifier.width(Dimens.space8))
                            ExpressiveTrailingIcon(
                                ImageVector.vectorResource(R.drawable.schedule)
                            )
                        }
                    },
                    onClick = { onOpenDialog(ReminderDialog.MeasurementTime) },
                )
            }
        },
    ) {
        ExpressiveToggleItem(
            title = stringResource(R.string.reminders_measurement),
            subtitle = stringResource(R.string.reminders_measurement_desc),
            checked = measurementActive,
            onCheckedChange = onMeasurementToggled,
            position = stackedListItemPosition(0, measurementCount),
            modifier = Modifier.testTag("remindersMeasurementToggle"),
        )
    }
}

@Composable
internal fun OneShotRemindersSection(
    settings: ReminderSettings,
    timeLabels: TimeLabels,
    onOpenDialog: (ReminderDialog) -> Unit,
    onDeleteOneShot: (String) -> Unit,
) {
    // One-time reminders: dated commitments, listed soonest first.
    ExpressiveStackedGroup(
        Modifier.padding(start = screenGutter(), top = Dimens.space12, end = screenGutter()),
    ) {
        val pendingOneShots = remember(settings.oneShots) {
            settings.oneShots.sortedBy { it.atEpochMs }
        }
        val oneShotCount = 1 + pendingOneShots.size
        val zone = settings.zone()
        val dateLocale = uiLocale()
        val dateFormat = LocalDateFormat.current
        ExpressiveListItem(
            headline = stringResource(R.string.reminders_oneshot),
            position = stackedListItemPosition(0, oneShotCount),
            trailing = {
                ExpressiveTrailingIcon(
                    ImageVector.vectorResource(R.drawable.add),
                    tint = MaterialTheme.colorScheme.primary,
                )
            },
            onClick = { onOpenDialog(ReminderDialog.AddOneShot) },
            modifier = Modifier.testTag("remindersOneShotAddRow"),
        )
        pendingOneShots.forEachIndexed { index, reminder ->
            val at = Instant.ofEpochMilli(reminder.atEpochMs).atZone(zone)
            ExpressiveListItem(
                headline = reminder.message.ifBlank {
                    stringResource(R.string.notif_oneshot_title)
                },
                supportingText = stringResource(
                    R.string.meta_separator,
                    NutritionFormats.formatDate(at.toLocalDate().toString(), dateFormat, dateLocale),
                    timeLabels.at(at.hour, at.minute),
                ),
                position = stackedListItemPosition(index + 1, oneShotCount),
                trailing = {
                    ExpressiveTrailingIcon(
                        icon = ImageVector.vectorResource(R.drawable.remove),
                        contentDescription = stringResource(R.string.reminders_oneshot_delete),
                        onClick = { onDeleteOneShot(reminder.id) },
                        modifier = Modifier.testTag("remindersOneShotRemove$index"),
                    )
                },
                modifier = Modifier.testTag("remindersOneShot$index"),
            )
        }
    }
}

@Composable
internal fun PauseRemindersSection(
    settings: ReminderSettings,
    onResumeNow: () -> Unit,
    onOpenDialog: (ReminderDialog) -> Unit,
) {
    // A pause suspends the recurring groups only — one-time reminders in
    // the section above keep firing.
    val paused = settings.isPausedAt(ZonedDateTime.now(settings.zone()))
    VerticalDisclosure(visible = paused, leadingGap = Dimens.space12) {
        // The user's date format, not a raw ISO string: the banner is
        // user-facing copy. A stored value that does not parse still says the
        // reminders are paused, without printing the value itself.
        val dateLocale = uiLocale()
        val dateFormat = LocalDateFormat.current
        val pauseLabel = settings.pausedUntil
            ?.let { raw -> runCatching { LocalDate.parse(raw) }.getOrNull() }
            ?.let { NutritionFormats.formatDate(it.toString(), dateFormat, dateLocale) }
        PermissionCard(
            title = if (pauseLabel != null) {
                stringResource(R.string.reminders_paused_until, pauseLabel)
            } else {
                stringResource(R.string.reminders_paused)
            },
            message = stringResource(R.string.reminders_pause_desc),
            buttonLabel = stringResource(R.string.reminders_pause_resume),
            onGrant = onResumeNow,
            buttonTag = "remindersResumeNow",
        )
    }
    if (!paused) {
        ExpressiveListItem(
            headline = stringResource(R.string.reminders_pause),
            supportingText = stringResource(R.string.reminders_pause_row_desc),
            trailing = {
                ExpressiveTrailingIcon(ImageVector.vectorResource(R.drawable.edit))
            },
            onClick = { onOpenDialog(ReminderDialog.Pause) },
            modifier = Modifier
                .padding(start = screenGutter(), top = Dimens.space12, end = screenGutter())
                .testTag("remindersPauseRow"),
        )
    }
}
