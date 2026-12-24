@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.frank.nutritionui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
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
import app.frank.healthconnect.isHealthConnectEntry
import app.frank.nutrition.DailyValue
import app.frank.nutrition.DisplayUnits
import app.frank.nutrition.TrendSmoothStrength
import app.frank.nutrition.WeightEntry
import app.frank.nutrition.WeightStats
import app.frank.nutrition.ZoneStrip
import app.frank.nutrition.dayKeyOrNull
import app.frank.nutrition.formatWeight
import app.frank.nutrition.gramsToDisplay
import app.frank.nutrition.parseInstantOrNull
import app.frank.nutrition.toGrams
import app.frank.nutrition.unitLabels
import app.frank.ui.AnimatedValueText
import app.frank.ui.AppIconButton
import app.frank.ui.Dimens
import app.frank.ui.EmptyState
import app.frank.ui.FrankTextStyles
import app.frank.ui.LocalWidthClass
import app.frank.ui.TrendChart
import app.frank.ui.WidthClass
import app.frank.ui.animatedListItem
import app.frank.ui.EffectsCrossfade
import app.frank.ui.rememberOneShotEntryPulse
import app.frank.ui.nutritionSeries
import app.frank.ui.stackedListItemPosition
import app.frank.ui.trendDirectionRes
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

@Composable
internal fun WeightBodySection(
    weight: List<WeightEntry>,
    dateFormat: String?,
    unit: String,
    weightPrecision: Double?,
    locale: Locale,
    zone: ZoneId,
    target: Double?,
    ramp: Pair<DailyValue, DailyValue>?,
    trendPoints: List<DailyValue>,
    strength: TrendSmoothStrength,
    formatDate: (Long) -> String,
    zoneStrip: ZoneStrip?,
    latest: WeightEntry?,
    avg7: Double?,
    changeGrams: Double?,
    stats: WeightStats.Summary,
    onInfoClick: () -> Unit,
    onZoneClick: () -> Unit,
) {
    val labels = unitLabels()
    // The target line belongs to the summary of real entries: with no records
    // the pane is the empty state, and a bare "Target: …" above it is noise.
    val hasSummary = latest != null || changeGrams != null || avg7 != null ||
        (target != null && weight.isNotEmpty())
    // Two same-day weigh-ins are still two records, even though their daily
    // averages collapse to one point.
    val records = remember(weight, zone) {
        chartRecords(weight, zone, { it.loggedAtIso }, { it.weightG })
    }
    val hasTrend = records.size >= 2
    // Retained at the section so the second weigh-in arriving in place arms the
    // chart's first-appearance reveal; the chart consumes the pulse once.
    val chartEntryPulse = rememberOneShotEntryPulse(hasTrend)
    // The empty day and the weighed day are one slot: the first weigh-in
    // crossfades the empty state into the summary and the chart (DESIGN.md §3.5
    // "Content swap").
    EffectsCrossfade(
        targetState = weight.isEmpty(),
        label = "weightBodyContent",
    ) { empty ->
        Column(Modifier.fillMaxWidth()) {
            if (hasSummary) {
                AnimatedWeightSummary(
                    latest = latest?.let { formatWeight(it.weightG, unit, locale, labels, weightPrecision) },
                    date = latest?.let { e -> dayKeyOrNull(e.loggedAtIso, zone) }
                        ?.let { LocalDate.parse(it).toEpochDay() }?.let(formatDate),
                    change = changeGrams?.let { formatSignedWeight(it, unit, locale) },
                    avg7 = avg7?.let { formatWeight(it, unit, locale, labels, weightPrecision) },
                    targetText = target?.takeIf { weight.isNotEmpty() }?.let {
                        stringResource(
                            R.string.weight_target_format,
                            formatWeight(it, unit, locale, labels, weightPrecision),
                        )
                    },
                    onInfo = onInfoClick,
                )
            }
            if (empty) {
                // Deleting every record leaves the empty-state explanation and
                // first-weight guidance even when a target is set: the summary
                // (and with it the target line) only exists for real entries.
                EmptyState(
                    size = app.frank.ui.EmptyStateSize.SECTION,
                    title = stringResource(R.string.weight_no_entries),
                    icon = ImageVector.vectorResource(R.drawable.monitoring),
                    description = stringResource(R.string.weight_no_entries_desc),
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                // The hint fades out when the second day arrives; the chart itself
                // crossfades into the panel below. Stack the hint and its trailing
                // gap in a Column because a Crossfade lays its content siblings on
                // top of each other — a bare Spacer beside the callout would collapse
                // into it instead of separating the next card.
                EffectsCrossfade(
                    targetState = hasTrend,
                    label = "weightChartHint",
                ) { trend ->
                    if (!trend) {
                        Column {
                            ChartNeedsMoreHint()
                            Spacer(Modifier.height(Dimens.space16))
                        }
                    }
                }
                // Chart first, zone strip under it, both in ONE panel: they answer the same
                // question ("where am I, and where is this going") and two stacked cards
                // split that story in half. The slot stays mounted while the strip exists
                // so losing the trend crossfades the chart out; the chart's trailing gap
                // rides inside the slot so a strip-only card keeps symmetric 24dp padding.
                ChartZonePanel(
                    strip = zoneStrip,
                    tag = "WEIGHT",
                    units = DisplayUnits("cm", unit),
                    onZoneTap = onZoneClick,
                    chart = if (!hasTrend && zoneStrip == null) {
                        null
                    } else {
                        {
                            EffectsCrossfade(
                                targetState = hasTrend,
                                label = "weightChart",
                            ) { trend ->
                                if (trend) {
                                    Column {
                                        val toDisplay: (Double) -> Double = remember(unit) {
                                            { value: Double -> gramsToDisplay(value, unit) }
                                        }
                                        val firstPoint = trendPoints.first()
                                        val lastPoint = trendPoints.last()
                                        val latestValue = latest?.weightG ?: lastPoint.value
                                        val chartDescription = stringResource(
                                            R.string.chart_desc_weight,
                                            formatDate(firstPoint.day),
                                            formatDate(lastPoint.day),
                                            stringResource(
                                                trendDirectionRes(
                                                    firstPoint.value,
                                                    lastPoint.value,
                                                    WEIGHT_STEP_G / 2,
                                                )
                                            ),
                                            formatWeight(
                                                latestValue,
                                                unit,
                                                locale,
                                                labels,
                                                weightPrecision,
                                            ),
                                        )
                                        TrendChart(
                                            values = trendPoints,
                                            records = records,
                                            strength = strength,
                                            toDisplay = toDisplay,
                                            formatDisplay = {
                                                formatWeight(
                                                    toGrams(it, unit),
                                                    unit,
                                                    locale,
                                                    labels,
                                                    weightPrecision,
                                                )
                                            },
                                            formatDate = formatDate,
                                            target = target,
                                            ramp = ramp,
                                            color = nutritionSeries().body,
                                            contentDescription = chartDescription,
                                            tag = "weight",
                                            entryPulse = chartEntryPulse,
                                        )
                                        if (zoneStrip != null) {
                                            Spacer(Modifier.height(Dimens.space16))
                                        }
                                    }
                                }
                            }
                        }
                    },
                )
                StatsBlock(
                    stats = stats,
                    unit = unit,
                    weightPrecision = weightPrecision,
                    dateFormat = dateFormat,
                    locale = locale,
                )
            }
        }
    }
}

/**
 * The weight summary: today's figure with its date, the change and the 7-day
 * average, the target line and the info action. The three figures roll their
 * digits when the day changes (DESIGN.md §3.5 "Value odometer"); the date and
 * the target stay plain text.
 */
@Composable
private fun AnimatedWeightSummary(
    latest: String?,
    date: String?,
    change: String?,
    avg7: String?,
    targetText: String?,
    onInfo: () -> Unit,
) {
    val secondary = buildList {
        change?.let { add(stringResource(R.string.weight_change) to it) }
        avg7?.let { add(stringResource(R.string.weight_avg7) to it) }
    }
    Column(
        Modifier
            .testTag("weight-summary")
            .fillMaxWidth()
            .padding(horizontal = Dimens.space16, vertical = Dimens.space12),
        verticalArrangement = Arrangement.spacedBy(Dimens.space8),
    ) {
        if (latest != null) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    AnimatedValueText(
                        value = latest,
                        style = FrankTextStyles.measurementValue(MaterialTheme.typography),
                        modifier = Modifier.testTag("weight-value"),
                    )
                    if (date != null) {
                        Text(
                            date,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                AppIconButton(
                    onClick = onInfo,
                    modifier = Modifier.testTag("metric-info-WEIGHT"),
                ) {
                    Icon(
                        ImageVector.vectorResource(R.drawable.info),
                        contentDescription = stringResource(R.string.metric_info_open)
                    )
                }
            }
        }
        if (secondary.isNotEmpty()) {
            if (LocalWidthClass.current == WidthClass.COMPACT) {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.space8)) {
                    secondary.forEach { (label, v) -> AnimatedSummaryValue(label, v) }
                }
            } else {
                Row(Modifier.fillMaxWidth()) {
                    secondary.forEach { (label, v) ->
                        AnimatedSummaryValue(label, v, Modifier.weight(1f))
                    }
                }
            }
        }
        if (targetText != null) {
            Text(
                targetText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** One secondary figure of the summary: its label and its rolling value. */
@Composable
private fun AnimatedSummaryValue(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        AnimatedValueText(
            value = value,
            style = FrankTextStyles.rowValue(MaterialTheme.typography),
        )
    }
}

/** One rendered history row: the entry's position in the newest-first order (the
 *  delta's lookup key), its day key, and the entry itself. */
internal class HistoryRow<out T>(val index: Int, val dayIso: String, val entry: T)

/** One month ("yyyy-MM") of a pre-derived history, rows in newest-first order. */
internal class HistoryMonth<out T>(val month: String, val rows: List<HistoryRow<T>>)

/** A history list's derived shape: the full newest-first order (deltas compare the
 *  last visible row against the first hidden one) plus the month grouping the
 *  LazyColumn walks. Built once per (entries, zone) change by [historyGroups] so a
 *  recomposition never re-sorts the full history inside the LazyColumn scope. */
internal class HistoryGroups<out T>(
    val ordered: List<T>,
    val months: List<HistoryMonth<T>>,
)

internal fun <T> historyGroups(
    entries: List<T>,
    zone: ZoneId,
    loggedAtIso: (T) -> String,
): HistoryGroups<T> {
    val ordered = historyNewestFirst(entries, loggedAtIso)
    val byMonth = LinkedHashMap<String, MutableList<HistoryRow<T>>>()
    ordered.forEachIndexed { index, entry ->
        // An unparseable stamp keeps its order slot but renders no row.
        val day = entryDay(loggedAtIso(entry), zone)?.toString() ?: return@forEachIndexed
        byMonth.getOrPut(day.take(7)) { mutableListOf() }.add(HistoryRow(index, day, entry))
    }
    return HistoryGroups(ordered, byMonth.map { HistoryMonth(it.key, it.value) })
}

internal fun LazyListScope.weightHistory(
    groups: HistoryGroups<WeightEntry>,
    zone: ZoneId,
    unit: String,
    weightPrecision: Double?,
    locale: Locale,
    target: Double?,
    rowsPerPage: Int,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onEdit: (WeightEntry) -> Unit,
    onDelete: (WeightEntry) -> Unit,
) {
    val entries = groups.ordered
    if (entries.isEmpty()) return
    val shown = if (expanded) entries.size else rowsPerPage
    item(key = "history-header", contentType = "historyheader") {
        HistorySectionHeader()
    }
    groups.months.forEach { month ->
        // Newest-first order makes each month a contiguous block of row indexes,
        // so the page window always shows a prefix of it — never a hole.
        val visible = month.rows.indexOfFirst { it.index >= shown }
            .let { if (it < 0) month.rows.size else it }
        if (visible == 0) return@forEach
        item(key = "m:${month.month}", contentType = "monthheader") {
            MonthGroupHeader(month.rows.first().dayIso, locale, animatedListItem())
        }
        month.rows.forEachIndexed { posInMonth, row ->
            if (posInMonth >= visible) return@forEachIndexed
            val pos = stackedListItemPosition(posInMonth, visible)
            item(key = "w:${row.entry.id}", contentType = "weightrow") {
                val labels = unitLabels()
                val delta = deltaVsPrevious(entries, row.index) { it.weightG }
                MeasurementHistoryRow(
                    entryKey = row.entry.id,
                    tagPrefix = "weight",
                    dateIso = row.dayIso,
                    instant = parseInstantOrNull(row.entry.loggedAtIso),
                    zone = zone,
                    locale = locale,
                    value = formatWeight(row.entry.weightG, unit, locale, labels, weightPrecision),
                    change = delta?.let { formatSignedWeight(it, unit, locale) },
                    mark = trendMark(
                        delta = delta,
                        step = WEIGHT_STEP_G,
                        // Toward the target, not "up" or "down": gaining reads as
                        // progress while the goal is still above the current weight.
                        towardGoal = target?.let { t -> delta?.let { d -> (d > 0) == (t > row.entry.weightG) } },
                    ),
                    onClick = { onEdit(row.entry) },
                    sourceLabel = row.entry.idempotencyKey
                        .takeIf { isHealthConnectEntry(it) }
                        ?.let { stringResource(R.string.measurements_metrics_health_connect) },
                    position = pos,
                    onDelete = { onDelete(row.entry) },
                    modifier = animatedListItem(),
                )
            }
        }
    }
    if (entries.size > rowsPerPage) {
        item(key = "history-expand", contentType = "expandtoggle") {
            HistoryExpandToggle(expanded, onToggleExpanded, animatedListItem())
        }
    }
}

/** One weigh-in step: a smaller change is scale noise, not a move in the trend. */
private const val WEIGHT_STEP_G = 100.0
