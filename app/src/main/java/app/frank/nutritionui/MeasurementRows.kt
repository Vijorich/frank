@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.frank.nutritionui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import app.frank.R
import app.frank.nutrition.NutritionFormats
import app.frank.nutrition.dayKeyOrNull
import app.frank.nutrition.parseInstantOrNull
import app.frank.nutrition.sortedByLoggedAtDescending
import app.frank.ui.AppActionsMenu
import app.frank.ui.AppFilledTonalButton
import app.frank.ui.AppIconButton
import app.frank.ui.Dimens
import app.frank.ui.ExpressiveLeadingIcon
import app.frank.ui.ExpressiveListItem
import app.frank.ui.FrankTextStyles
import app.frank.ui.MenuAction
import app.frank.ui.RecordPoint
import app.frank.ui.RowMenuState
import app.frank.ui.StackedListItemPosition
import app.frank.ui.heading
import app.frank.ui.pressPosition
import app.frank.ui.rememberIs24Hour
import kotlinx.collections.immutable.toImmutableList
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs
import kotlin.math.round

/** Shared in-panel section title (DESIGN.md §3.2): `titleMediumEmphasized` on
 *  `onSurface` with heading() semantics — the same treatment as BackupSection's
 *  panel titles, so a panel header reads one way app-wide. In-list date-group
 *  labels use [DateGroupHeader] instead. */
@Composable
internal fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleMediumEmphasized,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.heading(),
    )
}

/** Shared in-list date-group label (measurement history, diary search results):
 *  titleSmall in onSurfaceVariant — a group label, not a navigable section —
 *  with heading() semantics. One treatment for every date group in the app. */
@Composable
internal fun DateGroupHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
            .fillMaxWidth()
            .heading(),
    )
}

/** Month group label for the measurement history: the date is stated ONCE per group
 *  ("October 2026") and the rows below carry day + time only. Repeating the year on
 *  every row was pure noise — nothing else in the list changes that slowly. */
@Composable
internal fun MonthGroupHeader(dateIso: String, locale: Locale, modifier: Modifier = Modifier) {
    DateGroupHeader(
        text = NutritionFormats.formatMonthYear(dateIso, locale),
        modifier = modifier.padding(
            start = Dimens.space16,
            end = Dimens.space16,
            top = Dimens.space8,
            bottom = Dimens.space4,
        ),
    )
}

/** Direction of one record against the record before it, plus the accent it earns
 *  relative to the goal: toward the goal = primary, away = tertiary, no goal or no
 *  movement = onSurfaceVariant. The GLYPH carries the meaning (rise/fall/steady);
 *  the tint only reinforces it, so colour is never the only signal. */
internal class TrendMark(val icon: ImageVector, val tint: Color)

/**
 * [delta] is the change against the previous (older) record; null for the oldest one.
 * [towardGoal] is true when this direction moves toward the goal, false when it moves
 * away, null when the metric has no goal (body metrics) — those stay neutral. A change
 * smaller than the metric's own step is indistinguishable from noise: it reads steady.
 * The oldest record has no delta and gets the same steady plate: one stack, one
 * leading-slot style (an iconless row would break the shared left edge).
 */
@Composable
internal fun trendMark(delta: Double?, step: Double, towardGoal: Boolean?): TrendMark? {
    val scheme = MaterialTheme.colorScheme
    if (delta == null) return TrendMark(
        ImageVector.vectorResource(R.drawable.trend_flat),
        scheme.onSurfaceVariant
    )
    if (abs(delta) < step) return TrendMark(
        ImageVector.vectorResource(R.drawable.trend_flat),
        scheme.onSurfaceVariant
    )
    val tint = when (towardGoal) {
        true -> scheme.primary
        false -> scheme.tertiary
        null -> scheme.onSurfaceVariant
    }
    return TrendMark(
        if (delta > 0) ImageVector.vectorResource(R.drawable.trend_up) else ImageVector.vectorResource(
            R.drawable.trend_down
        ), tint
    )
}

/** Newest first, by the parsed instant (never by the raw ISO string: a
 *  fractional-second stamp sorts after a whole-second one as text although it is
 *  earlier on the timeline). */
internal fun <T> historyNewestFirst(entries: List<T>, loggedAt: (T) -> String): List<T> =
    entries.sortedByLoggedAtDescending(loggedAt)

/** Change of [index] in a newest-first list against the record before it (the next
 *  index), in the metric's canonical unit; null for the oldest record. */
internal fun <T> deltaVsPrevious(entries: List<T>, index: Int, value: (T) -> Double): Double? {
    val older = entries.getOrNull(index + 1) ?: return null
    return value(entries[index]) - value(older)
}

/**
 * One measurement-history row: trend glyph, day + time, change against the previous
 * record, value. The month and year live in the group header above — repeating the
 * whole date here was the last duplication in this list. One trailing overflow owns
 * the row's actions (Edit + Delete); tapping the row itself opens the editor.
 */
@Composable
internal fun MeasurementHistoryRow(
    entryKey: String,
    /** "weight" / "measurement" — the tag prefix keeps both callers' long-standing
     *  testTag contracts (`weight-row-<id>`, `measurement-row-<id>`). */
    tagPrefix: String,
    dateIso: String,
    instant: Instant?,
    zone: ZoneId,
    locale: Locale,
    value: String,
    change: String?,
    mark: TrendMark?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** Where the entry came from (e.g. Health Connect import); null = manual. */
    sourceLabel: String? = null,
    valueStyle: TextStyle = FrankTextStyles.rowValue(MaterialTheme.typography),
    position: StackedListItemPosition = StackedListItemPosition.SINGLE,
    onDelete: (() -> Unit)? = null,
) {
    val editLabel = stringResource(R.string.action_edit)
    val deleteLabel = stringResource(R.string.action_delete)
    val moreLabel = stringResource(R.string.cd_more)
    // The row clock is the system 12/24-hour setting, like the time picker.
    val is24Hour = rememberIs24Hour()
    val menuState = remember { RowMenuState() }
    Box(modifier.fillMaxWidth()) {
        ExpressiveListItem(
            headline = buildString {
            append(NutritionFormats.formatDayMonth(dateIso, locale))
            instant?.let {
                append(" · ")
                append(NutritionFormats.formatTime(it, zone, is24Hour, locale))
            }
        },
        supportingText = listOfNotNull(change, sourceLabel).takeIf { it.isNotEmpty() }
            ?.joinToString(" · "),
        position = position,
        leading = mark?.let { m ->
            {
                ExpressiveLeadingIcon(
                    icon = m.icon,
                    tint = m.tint,
                )
            }
        },
        modifier = Modifier
            .padding(horizontal = Dimens.space16)
            .then(
                // The first row of a month owns the card's top edge; only the
                // inner seams carry the stacked-list gap.
                if (position == StackedListItemPosition.MIDDLE ||
                    position == StackedListItemPosition.BOTTOM
                ) {
                    Modifier.padding(top = Dimens.stackedListGap)
                } else {
                    Modifier
                }
            )
            .semantics {
                onDelete?.let {
                    customActions = listOf(
                        CustomAccessibilityAction(deleteLabel) {
                            it()
                            true
                        },
                    )
                }
            }
            .testTag("$tagPrefix-row-$entryKey"),
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        value,
                        style = valueStyle,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.width(Dimens.space8))
                    if (onDelete != null) {
                        // The row's ONE trailing action cluster: a single overflow
                        // holding Edit and Delete. Row tap still opens the editor,
                        // and the tap keeps its accessible Edit label below.
                        AppIconButton(
                            onClick = { menuState.openAtLastPress() },
                            modifier = Modifier
                                .pressPosition(menuState)
                                .testTag("$tagPrefix-menu-$entryKey"),
                        ) {
                            Icon(
                                ImageVector.vectorResource(R.drawable.more_vert),
                                contentDescription = moreLabel,
                            )
                        }
                    }
                }
            },
            onClick = onClick,
            onClickLabel = editLabel,
            onLongClickLabel = if (onDelete != null) moreLabel else null,
            menuState = if (onDelete != null) menuState else null,
        )
        if (onDelete != null) {
            AppActionsMenu(
                expanded = menuState.expanded,
                onDismissRequest = { menuState.close() },
                offset = menuState.offset,
                dragState = menuState,
                actions = listOf(
                    MenuAction(editLabel) { onClick() },
                    MenuAction(deleteLabel, destructive = true) { onDelete() },
                ).toImmutableList(),
            )
        }
    }
}

/** "Show all / Show less" for the capped history list: the rows expand in place, which
 *  keeps the chart, the summary and the editing context on one screen — a separate
 *  list screen would have to recreate all three. */
@Composable
internal fun HistoryExpandToggle(
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // A bare text action disappeared into the list; the expander is a real
    // control, so give it a filled-tonal surface and a direction glyph.
    AppFilledTonalButton(
        onClick = onToggle,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.space16)
            .testTag("history-expand-toggle"),
        leadingIcon = ImageVector.vectorResource(
            if (expanded) R.drawable.keyboard_arrow_up else R.drawable.keyboard_arrow_down
        ),
    ) {
        Text(stringResource(if (expanded) R.string.action_show_less else R.string.action_show_all))
    }
}

/** Rows the measurement history shows before its inline "Show all" expander. */
internal const val HistoryPreviewRows = 5

/** Section header for the measurement history; expansion lives in the list itself. */
@Composable
internal fun HistorySectionHeader() {
    Column {
        // Own section gap: the hosting LazyColumn no longer applies list-level spacing.
        Spacer(Modifier.height(Dimens.space24))
        SectionTitle(
            stringResource(R.string.measurements_history_title),
            modifier = Modifier.padding(horizontal = Dimens.space16),
        )
    }
}

/** Day of an entry in the device zone, or null when the stamp cannot be parsed. */
internal fun entryDay(loggedAtIso: String, zone: ZoneId): LocalDate? =
    dayKeyOrNull(loggedAtIso, zone)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

/**
 * One dot per record for the trend chart: every logged entry stays its own point —
 * several logged on the same day do NOT collapse into the day's single trend value.
 * The x is the record's day plus an evenly spread, chronological offset, because a
 * day is the chart's resolution: true clock times would bunch same-minute entries
 * into one blob, and the log order is the honest order within a day. Rounded to
 * Vico's 4-decimal x precision.
 */
internal fun <T> chartRecords(
    entries: List<T>,
    zone: ZoneId,
    loggedAt: (T) -> String,
    value: (T) -> Double,
): List<RecordPoint> {
    data class Slot(val day: LocalDate, val stamp: Long, val entry: T)

    val slots = entries.mapNotNull { entry ->
        val stamp = loggedAt(entry)
        val day = entryDay(stamp, zone) ?: return@mapNotNull null
        Slot(day, parseInstantOrNull(stamp)?.toEpochMilli() ?: Long.MIN_VALUE, entry)
    }.sortedWith(compareBy({ it.day }, { it.stamp }))
    return slots.groupBy { it.day }.flatMap { (day, daySlots) ->
        daySlots.mapIndexed { index, slot ->
            RecordPoint(
                x = round((day.toEpochDay() + (index + 1).toDouble() / (daySlots.size + 1)) * 10_000.0) / 10_000.0,
                y = value(slot.entry),
            )
        }
    }.sortedBy { it.x }
}
