@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.frank.nutritionui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import app.frank.R
import app.frank.healthconnect.isHealthConnectEntry
import app.frank.nutrition.DailyValue
import app.frank.nutrition.DisplayUnits
import app.frank.nutrition.MeasurementCatalog
import app.frank.nutrition.MeasurementEntry
import app.frank.nutrition.MeasurementFormat
import app.frank.nutrition.MeasurementStats
import app.frank.nutrition.MetricChartKind
import app.frank.nutrition.MetricKind
import app.frank.nutrition.MetricSpec
import app.frank.nutrition.TrendSmoothStrength
import app.frank.nutrition.ZoneStrip
import app.frank.nutrition.parseInstantOrNull
import app.frank.nutrition.unitLabels
import app.frank.ui.ChartTokens
import app.frank.ui.DailyColumnsChart
import app.frank.ui.Dimens
import app.frank.ui.EmptyState
import app.frank.ui.NightDotsChart
import app.frank.ui.TrendChart
import app.frank.ui.animatedListItem
import app.frank.ui.rememberOneShotEntryPulse
import app.frank.ui.nutritionSeries
import app.frank.ui.stackedListItemPosition
import app.frank.ui.trendDirectionRes
import java.time.ZoneId
import java.util.Locale

@Composable
internal fun BodyMetricBodySection(
    kind: MetricKind,
    spec: MetricSpec,
    entries: List<MeasurementEntry>,
    latest: MeasurementEntry?,
    change: Double?,
    average: Double?,
    stats: MeasurementStats.Summary,
    points: List<DailyValue>,
    strength: TrendSmoothStrength,
    formatDate: (Long) -> String,
    zoneStrip: ZoneStrip?,
    dateFormat: String?,
    units: DisplayUnits,
    locale: Locale,
    zone: ZoneId,
    onInfo: () -> Unit,
    onZone: () -> Unit,
) {
    val labels = unitLabels()
    // Chart first, zone strip under it, both in ONE panel: they answer the same
    // question ("where am I, and where is this going") and two stacked cards
    // split that story in half. A single entry is a point, not a trend, so the
    // chart waits for a second record. Trend lines count raw records so two
    // same-day readings do not disappear into one daily average.
    val records = remember(entries, zone, spec.chartKind) {
        if (spec.chartKind == MetricChartKind.TREND_LINE) {
            chartRecords(entries, zone, { it.loggedAtIso }, { it.value })
        } else {
            emptyList()
        }
    }
    val hasTrend = if (spec.chartKind == MetricChartKind.TREND_LINE) {
        records.size >= 2
    } else {
        points.size >= 2
    }
    // The pulse lives on the retained section so a second record arriving in
    // place arms the chart's first-appearance reveal; the chart consumes it once.
    val chartEntryPulse = rememberOneShotEntryPulse(hasTrend)
    if (latest != null || change != null || average != null) {
        BodyMetricSummary(
            kind = kind,
            latest = latest?.let { MeasurementFormat.format(spec, it.value, units, locale, labels) },
            date = stats.latestDay?.let(formatDate),
            change = change?.let { formatSignedMeasurement(spec, it, units, locale, labels) },
            average = average?.let { MeasurementFormat.format(spec, it, units, locale, labels) },
            onInfo = onInfo,
        )
    }
    if (entries.isEmpty()) {
        EmptyState(
            size = app.frank.ui.EmptyStateSize.SECTION,
            title = stringResource(R.string.measurement_no_entries),
            icon = ImageVector.vectorResource(R.drawable.monitoring),
            description = stringResource(R.string.measurement_no_entries_desc),
            modifier = Modifier.fillMaxWidth(),
        )
    } else {
        if (!hasTrend) {
            ChartNeedsMoreHint()
            Spacer(Modifier.height(Dimens.space16))
        }
        ChartZonePanel(
            strip = zoneStrip,
            tag = kind.name,
            units = units,
            onZoneTap = onZone,
            chart = if (!hasTrend) {
                null
            } else {
                {
                    // Daily columns and nightly dots keep a readable recent window;
                    // the line charts can carry the full history.
                    val chartPoints = remember(points, spec.chartKind) {
                        if (spec.chartKind == MetricChartKind.TREND_LINE) {
                            points
                        } else {
                            points.takeLast(ChartTokens.BodyChartDays)
                        }
                    }
                    val firstPoint = chartPoints.first()
                    val lastPoint = chartPoints.last()
                    val latestValue = latest?.value ?: lastPoint.value
                    val chartDescription = stringResource(
                        R.string.chart_desc_metric,
                        stringResource(spec.labelRes),
                        formatDate(firstPoint.day),
                        formatDate(lastPoint.day),
                        stringResource(
                            trendDirectionRes(firstPoint.value, lastPoint.value, spec.step / 2)
                        ),
                        MeasurementFormat.format(spec, latestValue, units, locale, labels),
                    )
                    val formatValue: (Double) -> String = remember(spec, units, locale, labels) {
                        { value: Double ->
                            MeasurementFormat.format(
                                spec,
                                MeasurementFormat.fromDisplay(spec, value, units),
                                units,
                                locale,
                                labels,
                            )
                        }
                    }
                    val displayPoints = remember(chartPoints, spec, units) {
                        chartPoints.map {
                            DailyValue(it.day, MeasurementFormat.toDisplay(spec, it.value, units))
                        }
                    }
                    val chartTag = "metric-${kind.name}"
                    when (spec.chartKind) {
                        MetricChartKind.DAILY_COLUMNS -> DailyColumnsChart(
                            points = displayPoints,
                            color = nutritionSeries().body,
                            formatValue = formatValue,
                            formatDate = formatDate,
                            contentDescription = chartDescription,
                            tag = chartTag,
                            entryPulse = chartEntryPulse,
                        )

                        MetricChartKind.NIGHT_DOTS -> NightDotsChart(
                            points = displayPoints,
                            healthyBand = spec.healthyBand,
                            color = nutritionSeries().body,
                            formatValue = formatValue,
                            formatDate = formatDate,
                            contentDescription = chartDescription,
                            tag = chartTag,
                            entryPulse = chartEntryPulse,
                        )

                        MetricChartKind.TREND_LINE -> {
                            val toDisplay: (Double) -> Double = remember(spec, units) {
                                { value: Double ->
                                    MeasurementFormat.toDisplay(spec, value, units)
                                }
                            }
                            TrendChart(
                                values = chartPoints,
                                records = records,
                                strength = strength,
                                toDisplay = toDisplay,
                                formatDisplay = formatValue,
                                formatDate = formatDate,
                                target = null,
                                ramp = null,
                                color = nutritionSeries().body,
                                contentDescription = chartDescription,
                                tag = chartTag,
                                entryPulse = chartEntryPulse,
                            )
                        }
                    }
                    if (zoneStrip != null) Spacer(Modifier.height(Dimens.space16))
                }
            },
        )
        BodyStatsBlock(
            spec = spec,
            stats = stats,
            units = units,
            dateFormat = dateFormat,
            locale = locale,
        )
    }
}

internal fun LazyListScope.bodyMetricHistory(
    kind: MetricKind,
    groups: HistoryGroups<MeasurementEntry>,
    zone: ZoneId,
    units: DisplayUnits,
    locale: Locale,
    rowsPerPage: Int,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onEdit: (MeasurementEntry) -> Unit,
    onDelete: (MeasurementEntry) -> Unit,
) {
    val spec = MeasurementCatalog.spec(kind)
    val ordered = groups.ordered
    if (ordered.isEmpty()) return
    val shown = if (expanded) ordered.size else rowsPerPage
    item(key = "b:history-header", contentType = "historyheader") {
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
            item(key = "b:${row.entry.id}", contentType = "metricrow") {
                val labels = unitLabels()
                val delta = deltaVsPrevious(ordered, row.index) { it.value }
                MeasurementHistoryRow(
                    entryKey = row.entry.id,
                    tagPrefix = "measurement",
                    dateIso = row.dayIso,
                    instant = parseInstantOrNull(row.entry.loggedAtIso),
                    zone = zone,
                    locale = locale,
                    value = MeasurementFormat.format(spec, row.entry.value, units, locale, labels),
                    change = delta?.let {
                        formatSignedMeasurement(spec, it, units, locale, labels)
                    },
                    // Body metrics have no target, so the direction stays unaccented
                    // and only the health zone (the strip above) judges the number.
                    mark = trendMark(delta = delta, step = spec.step, towardGoal = null),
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
    if (ordered.size > rowsPerPage) {
        item(key = "b:history-expand", contentType = "expandtoggle") {
            HistoryExpandToggle(expanded, onToggleExpanded, animatedListItem())
        }
    }
}
