package app.frank.ui

import android.content.res.Configuration
import android.text.format.DateFormat
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DisplayMode
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.TimePickerDialogDefaults
import androidx.compose.material3.TimePickerDisplayMode
import androidx.compose.material3.isInputValid
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.frank.R
import app.frank.nutrition.NutritionFormats
import kotlinx.collections.immutable.toImmutableList
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.util.Locale

@Composable
internal fun DateTimeFields(
    date: LocalDate,
    hour: Int,
    minute: Int,
    onDateChange: (LocalDate) -> Unit,
    onTimeChange: (hour: Int, minute: Int) -> Unit,
    dateFormat: String?,
    locale: Locale,
    /** Tags and modifiers for the two fields and the two picker dialogs' buttons.
     *  The defaults are no-ops, so only a caller that needs stable test handles (the
     *  meal dialog's `mealDateField` / `mealTimeField`) passes them. */
    dateFieldModifier: Modifier = Modifier,
    timeFieldModifier: Modifier = Modifier,
    maxDate: LocalDate? = null,
    datePickerConfirmTag: String? = null,
    datePickerCancelTag: String? = null,
    timePickerConfirmTag: String? = null,
    timePickerCancelTag: String? = null,
) {
    var showTimePicker by remember { mutableStateOf(false) }
    // The one clock rule: the field text and the picker's dial both follow the
    // system 12/24-hour setting, so they never disagree.
    val is24Hour = rememberIs24Hour()

    ConnectedFieldGroup(
        fields = listOf(
            ConnectedField(visible = true) { shape ->
                DateFieldButton(
                    date = date,
                    onDateChange = onDateChange,
                    dateFormat = dateFormat,
                    locale = locale,
                    shape = shape,
                    maxDate = maxDate,
                    modifier = dateFieldModifier,
                    confirmTag = datePickerConfirmTag,
                    cancelTag = datePickerCancelTag,
                )
            },
            ConnectedField(visible = true) { shape ->
                PickerField(
                    label = stringResource(R.string.weight_time),
                    value = LocalTime.of(hour, minute).format(
                        NutritionFormats.timeFormatter(locale, is24Hour),
                    ),
                    shape = shape,
                    onClick = { showTimePicker = true },
                    iconRes = R.drawable.schedule,
                    modifier = timeFieldModifier,
                )
            },
        ).toImmutableList(),
    )

    if (showTimePicker) {
        AppTimePickerDialog(
            title = stringResource(R.string.weight_time),
            initialHour = hour,
            initialMinute = minute,
            onDismiss = { showTimePicker = false },
            onConfirm = { pickedHour, pickedMinute ->
                onTimeChange(pickedHour, pickedMinute)
                showTimePicker = false
            },
            confirmTag = timePickerConfirmTag,
            cancelTag = timePickerCancelTag,
        )
    }
}

/**
 * The app's time-picker dialog: M3 Expressive's vibrant dialog carrying both entry
 * modes. The dial is the opener in a tall window, and the actions row holds
 * Material's own toggle ([TimePickerDialogDefaults.DisplayModeToggle]) so keyboard
 * entry is one tap away; the two bodies are [TimePicker] and [TimeInput] with
 * `TimePickerDefaults.shapes()`, exactly the wiring of androidx-main's
 * `VibrantTimePickerSwitchableSample`. The dialog plate is app-owned
 * ([VibrantTimePickerDialogShell]) because M3's vibrant layout flips to its
 * full-height landscape layout mid-size-animation; it keeps M3's shape, colour,
 * elevation, paddings and actions row.
 *
 * A window below [ShortPickerWindowHeightDp] (a phone in landscape, a short split
 * screen) opens in input mode and drops the toggle: the vibrant dialog has no
 * scrolling body, so a dial that cannot fit would be clipped. It is the same
 * threshold the date picker uses, which keeps "short window → type it" one rule.
 *
 * The vibrant dialog has no title slot, so [title] rides in the content column;
 * [leadingContent] is the slot between the title and the picker (the reminder
 * pickers' weekday row).
 */
@Composable
internal fun AppTimePickerDialog(
    title: String,
    initialHour: Int,
    initialMinute: Int,
    onDismiss: () -> Unit,
    onConfirm: (hour: Int, minute: Int) -> Unit,
    modifier: Modifier = Modifier,
    confirmTag: String? = null,
    cancelTag: String? = null,
    leadingContent: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val timeState = rememberTimePickerState(
        initialHour = initialHour,
        initialMinute = initialMinute,
        is24Hour = DateFormat.is24HourFormat(context),
    )
    val forcedInput = configuration.screenHeightDp < ShortPickerWindowHeightDp
    var inputMode by rememberSaveable { mutableStateOf(forcedInput) }
    val showInput = forcedInput || inputMode
    val modeToggle: (@Composable () -> Unit)? = if (forcedInput) {
        null
    } else {
        {
            TimePickerDialogDefaults.DisplayModeToggle(
                onDisplayModeChange = { inputMode = !inputMode },
                displayMode = if (showInput) {
                    TimePickerDisplayMode.Input
                } else {
                    TimePickerDisplayMode.Picker
                },
                modifier = Modifier.testTag("timePickerModeToggle"),
            )
        }
    }
    VibrantTimePickerDialogShell(
        onDismissRequest = onDismiss,
        modifier = modifier,
        confirmButton = {
            AppButton(
                onClick = { onConfirm(timeState.hour, timeState.minute) },
                // Text entry can hold an out-of-range hour/minute until it is
                // corrected (the fields mark it themselves); the dial is always valid.
                enabled = timeState.isInputValid,
                modifier = confirmTag.testTagOrNone(),
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = {
            AppTextButton(
                onClick = onDismiss,
                modifier = cancelTag.testTagOrNone(),
            ) { Text(stringResource(R.string.action_cancel)) }
        },
        modeToggleButton = modeToggle,
    ) {
        Text(title)
        leadingContent?.invoke(this)
        // Dial <-> text entry is a sized content swap (DESIGN.md §3.5 "Time
        // picker mode swap"): crossfade on effects while the body's height
        // follows on the fast spatial timing without overshoot, clipped to the
        // slot; reduced motion snaps both. The outgoing body is inert and out of
        // semantics during the swap.
        val modeTransform = dialogContentTransform()
        AnimatedContent(
            targetState = showInput,
            transitionSpec = { modeTransform },
            contentAlignment = Alignment.TopCenter,
            modifier = Modifier.clipToBounds(),
            label = "timePickerMode",
        ) { input ->
            val active = input == showInput
            Box(Modifier.exitingBodyGuard(active)) {
                if (input) {
                    TimeInput(
                        state = timeState,
                        shapes = TimePickerDefaults.shapes(),
                        modifier = Modifier.testTag("timePickerInput"),
                    )
                } else {
                    TimePicker(
                        state = timeState,
                        shapes = TimePickerDefaults.shapes(),
                        modifier = Modifier.testTag("timePickerDial"),
                    )
                }
            }
        }
    }
}

/** M3's `DialogTokens.ContainerElevation` (ElevationTokens.Level3); the token is internal. */
private val VibrantTimePickerElevation = 6.dp

/** M3's vibrant time-picker dialog padding and actions gap. */
private val VibrantTimePickerPadding = 12.dp

/**
 * The vibrant time-picker dialog plate, app-owned instead of
 * [androidx.compose.material3.VibrantTimePickerDialog]'s shell: M3 1.5.0's
 * `VibrantTimePickerCustomLayout` switches to its full-height landscape layout
 * whenever the measured content is wider than tall and at least 200dp high. The
 * dial <-> input body swap animates the content height through that band
 * (dial 288x388 -> input 280x120), so the stock shell flipped to full-screen
 * height and back mid-swap and resized its window every frame. This shell keeps
 * M3's portrait vibrant layout (same shape, container colour, elevation,
 * paddings and actions row) inside a full-screen dialog window whose centred
 * surface follows the animated body without a window resize.
 */
@Composable
private fun VibrantTimePickerDialogShell(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    modeToggleButton: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    BasicAlertDialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                // The window fills the screen so the surface can resize without a
                // window relayout; outside taps therefore arrive here, not as the
                // platform's outside-window touch.
                .pointerInput(Unit) { detectTapGestures(onTap = { onDismissRequest() }) }
                .padding(vertical = Dimens.space24),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = modifier
                    // Swallow taps on the card so they never reach the scrim above.
                    .pointerInput(Unit) { detectTapGestures { } },
                shape = TimePickerDialogDefaults.vibrantShape,
                color = TimePickerDialogDefaults.vibrantContainerColor,
                tonalElevation = VibrantTimePickerElevation,
            ) {
                Layout(
                    content = {
                        Column(
                            modifier = Modifier.layoutId("content"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            content()
                        }
                        Row(
                            modifier = Modifier
                                .layoutId("actions")
                                .fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(Dimens.space8),
                        ) {
                            modeToggleButton?.invoke()
                            Spacer(Modifier.weight(1f))
                            dismissButton()
                            confirmButton()
                        }
                    },
                    measurePolicy = { measurables, constraints ->
                        val contentMeasurable = measurables.first { it.layoutId == "content" }
                        val actionsMeasurable = measurables.first { it.layoutId == "actions" }
                        val padding = VibrantTimePickerPadding.roundToPx()
                        val maxInnerWidth = (constraints.maxWidth - padding * 2).coerceAtLeast(0)
                        val contentPlaceable = contentMeasurable.measure(
                            constraints.copy(
                                minWidth = 0,
                                minHeight = 0,
                                maxWidth = maxInnerWidth,
                            )
                        )
                        // Size the dialog to max(content, actions), as M3 does: the
                        // actions row's natural intrinsic width lets long localized
                        // action labels widen the dialog past the body. Then measure
                        // the actions at the chosen inner width so the weighted spacer
                        // fills the row and the actions stay pinned to the edges.
                        val naturalActionsWidth =
                            actionsMeasurable.maxIntrinsicWidth(constraints.maxHeight)
                        val innerWidth = maxOf(
                            contentPlaceable.width,
                            naturalActionsWidth,
                        ).coerceAtMost(maxInnerWidth)
                        val actionsPlaceable = actionsMeasurable.measure(
                            constraints.copy(
                                minWidth = 0,
                                minHeight = 0,
                                maxWidth = innerWidth,
                            )
                        )
                        val dialogWidth = innerWidth + padding * 2
                        val layoutHeight = padding +
                            contentPlaceable.height +
                            padding +
                            actionsPlaceable.height +
                            padding
                        val contentX = padding + (innerWidth - contentPlaceable.width) / 2
                        layout(dialogWidth, layoutHeight) {
                            contentPlaceable.place(x = contentX, y = padding)
                            actionsPlaceable.place(
                                x = padding,
                                y = padding + contentPlaceable.height + padding,
                            )
                        }
                    },
                )
            }
        }
    }
}

private fun String?.testTagOrNone(): Modifier =
    this?.let { Modifier.testTag(it) } ?: Modifier

/** During the dial <-> input swap the outgoing body stays composed for the
 *  crossfade: keep it out of semantics and consume pointers before its own
 *  handlers so a tap on the fading body cannot write the time. */
private fun Modifier.exitingBodyGuard(active: Boolean): Modifier =
    if (active) {
        this
    } else {
        this
            .clearAndSetSemantics { }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                    }
                }
            }
    }

/** Selectable-day bounds for the date pickers, in UTC-midnight millis (the day
 *  grid's unit). Both bounds are inclusive — the bound day itself (usually "today")
 *  stays selectable — and a null bound leaves that side open. Extracted so the
 *  past-only guard is unit-testable. */
internal fun datePickerSelectableDates(
    minDate: LocalDate? = null,
    maxDate: LocalDate? = null
): SelectableDates {
    if (minDate == null && maxDate == null) return DatePickerDefaults.AllDates
    val minMillis = minDate?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli()
    // The last millisecond of the max day keeps it inclusive.
    val maxMillis =
        maxDate?.plusDays(1)?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli()?.minus(1)
    return object : SelectableDates {
        override fun isSelectableDate(utcTimeMillis: Long): Boolean =
            (minMillis == null || utcTimeMillis >= minMillis) &&
                (maxMillis == null || utcTimeMillis <= maxMillis)
    }
}

@Composable
fun DateFieldButton(
    date: LocalDate?,
    onDateChange: (LocalDate) -> Unit,
    dateFormat: String?,
    locale: Locale,
    modifier: Modifier = Modifier,
    label: String = stringResource(R.string.weight_date),
    placeholder: String? = null,
    minDate: LocalDate? = null,
    maxDate: LocalDate? = null,
    shape: Shape = TextFieldDefaults.roundedShape,
    /** Stable tags for the picker dialog's buttons, when a caller's tests need them. */
    confirmTag: String? = null,
    cancelTag: String? = null,
) {
    var showDatePicker by remember { mutableStateOf(false) }

    PickerField(
        label = label,
        value = date?.let { NutritionFormats.formatDate(it.toString(), dateFormat, locale) }
            .orEmpty(),
        placeholder = placeholder,
        shape = shape,
        onClick = { showDatePicker = true },
        modifier = modifier,
        iconRes = R.drawable.calendar_month,
    )

    if (showDatePicker) {
        val dateState = rememberDatePickerState(
            initialSelectedDateMillis = date?.atStartOfDay(ZoneOffset.UTC)?.toInstant()
                ?.toEpochMilli(),
            initialDisplayMode = datePickerDisplayMode(),
            selectableDates = datePickerSelectableDates(minDate, maxDate),
        )
        DatePickerShell(
            state = dateState,
            onSelect = {
                dateState.selectedDateMillis?.let { millis ->
                    onDateChange(Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate())
                }
                showDatePicker = false
            },
            onDismiss = { showDatePicker = false },
            confirmTag = confirmTag,
            cancelTag = cancelTag,
        )
    }
}

@Composable
fun DiaryDatePickerDialog(
    initialDate: LocalDate,
    maxDate: LocalDate?,
    onDateChange: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
    minDate: LocalDate? = null,
) {
    val dateState = rememberDatePickerState(
        initialSelectedDateMillis = initialDate.atStartOfDay(ZoneOffset.UTC)?.toInstant()
            ?.toEpochMilli(),
        initialDisplayMode = datePickerDisplayMode(),
        selectableDates = datePickerSelectableDates(minDate = minDate, maxDate = maxDate),
    )
    DatePickerShell(
        state = dateState,
        onSelect = {
            dateState.selectedDateMillis?.let { millis ->
                onDateChange(Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate())
            }
            onDismiss()
        },
        onDismiss = onDismiss,
    )
}

/** Window height under which a picker body cannot fit above the dialog actions:
 *  the month grid and the vibrant time dial both stop being the opener. M3's
 *  DatePicker sample recommends starting in text input there rather than clipping
 *  the grid; the time picker follows the same rule. Portrait and tablet windows
 *  keep their graphical picker as the opener. */
private const val ShortPickerWindowHeightDp = 480

@Composable
private fun datePickerDisplayMode(): DisplayMode {
    val configuration = LocalConfiguration.current
    val shortLandscape =
        configuration.orientation == Configuration.ORIENTATION_LANDSCAPE &&
            configuration.screenHeightDp < ShortPickerWindowHeightDp
    return if (shortLandscape) DisplayMode.Input else DisplayMode.Picker
}

@Composable
private fun DatePickerShell(
    state: androidx.compose.material3.DatePickerState,
    onSelect: () -> Unit,
    onDismiss: () -> Unit,
    confirmTag: String? = null,
    cancelTag: String? = null,
) {
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            AppButton(
                onClick = onSelect,
                modifier = confirmTag.testTagOrNone(),
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = {
            AppTextButton(
                onClick = onDismiss,
                modifier = cancelTag.testTagOrNone(),
            ) { Text(stringResource(R.string.action_cancel)) }
        },
    ) {
        // The scroll is what keeps the full month reachable when the dialog is
        // shorter than the grid; the mode toggle still switches to text entry.
        DatePicker(
            state = state,
            modifier = Modifier.verticalScroll(rememberScrollState()),
        )
    }
}

@Composable
private fun PickerField(
    label: String,
    value: String,
    iconRes: Int,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    shape: Shape = TextFieldDefaults.roundedShape,
    onClick: () -> Unit,
) {
    ReadOnlySelectorField(
        value = value.ifBlank { placeholder.orEmpty() },
        label = label,
        onClick = onClick,
        shape = shape,
        modifier = modifier.fillMaxWidth(),
        trailingIcon = {
            Icon(
                ImageVector.vectorResource(iconRes),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
    )
}
