package app.frank.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import app.frank.R
import app.frank.nutrition.DailyValue
import app.frank.nutrition.TrendSmoothStrength
import app.frank.nutrition.TrendSmoothing
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianChartModelProducer
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianLayerRangeProvider
import com.patrykandpatrick.vico.compose.cartesian.data.lineModel
import com.patrykandpatrick.vico.compose.cartesian.layer.LineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLine
import com.patrykandpatrick.vico.compose.cartesian.rememberCartesianChart
import com.patrykandpatrick.vico.compose.common.Fill
import kotlin.math.ceil
import kotlin.math.floor

/** One plotted record: [x] in fractional epoch days (the record's day plus a
 *  within-day spread — see `chartRecords`), [y] in the metric's canonical unit;
 *  [TrendChart] converts it for display. */
data class RecordPoint(val x: Double, val y: Double)

/**
 * Weight-trend line chart. Renders NOTHING for an empty [values] list (the caller's
 * slot collapses): every caller must handle the empty state itself with an
 * [EmptyState] before composing this chart — see WeightSection.
 *
 * [values] is the trend line's data, one value per day; [records] are the raw
 * entries, one dot each — several logged on the same day stay several dots.
 */
@Composable
fun TrendChart(
    values: List<DailyValue>,
    records: List<RecordPoint>,
    strength: TrendSmoothStrength,
    toDisplay: (Double) -> Double,
    formatDisplay: (Double) -> String,
    formatDate: (Long) -> String,
    target: Double?,
    ramp: Pair<DailyValue, DailyValue>?,
    color: Color,
    modifier: Modifier = Modifier,
    height: Dp = ChartTokens.BodyChartHeight,
    contentDescription: String? = null,
    tag: String = "chart",
    entryPulse: OneShotEntryPulse? = null,
) {
    if (values.isEmpty() || records.size < 2) return
    val summary = contentDescription
    // The plot IS the record range: the ends come from the records themselves, so a
    // same-day record's fractional x stretches the range and every dot stays inside
    // the plotted window.
    val firstDay = records.minOfOrNull { it.x } ?: values.minOf { it.day }.toDouble()
    val lastDataDay = records.maxOfOrNull { it.x } ?: values.maxOf { it.day }.toDouble()
    // The plot ends where the records end: no forecast horizon, no padded breath. The
    // chart is the data — a line running on past the last record, or empty days beside
    // a short series, reads as a fabrication rather than a reading.
    val endDay = lastDataDay

    // Formatter lambdas are caller-allocated and often change identity on every caller
    // recomposition; callers should remember them. The derived data keeps the lambda
    // identities in its keys so a semantic change (e.g. a unit switch) recomputes — the
    // downstream remembers then compare the recomputed lists structurally, so identity
    // churn alone costs only these cheap maps, never the smoothing/domain pipeline.
    val display =
        remember(values, toDisplay) { values.map { DailyValue(it.day, toDisplay(it.value)) } }
    val recordsDisplay =
        remember(records, toDisplay) { records.map { RecordPoint(it.x, toDisplay(it.y)) } }
    val latestRecord = remember(recordsDisplay) { recordsDisplay.maxByOrNull { it.x } }
    val targetDisplay = remember(target, toDisplay) { target?.let(toDisplay) }
    val rampDisplay = remember(ramp, toDisplay) {
        ramp?.let {
            DailyValue(it.first.day, toDisplay(it.first.value)) to
                DailyValue(it.second.day, toDisplay(it.second.value))
        }
    }

    // The smoothing setting is the only switch: "None" plots the logged daily values
    // directly (no line value between records), the other strengths draw the kernel
    // fit. There is no per-chart toggle.
    val raw = strength == TrendSmoothStrength.NONE
    val smoothDays = remember(display, firstDay, endDay, raw) {
        if (raw) emptyList() else sampledDays(firstDay, endDay)
    }
    val smoothValues = remember(display, strength, smoothDays, raw) {
        if (raw) emptyList() else TrendSmoothing.series(display, strength, smoothDays).map { it.value }
    }
    // The daily value belongs at the day midpoint, where a single record sits. The
    // kernel is still evaluated at whole days; only the plotted x moves, so a
    // falling line no longer runs half a day ahead of — and below — every dot.
    val plotDays = remember(smoothDays) {
        smoothDays.map { if (it == floor(it)) it + 0.5 else it }
    }
    // Remembered in raw mode too: fresh lists here would re-key the transaction
    // effect below and re-run the model transaction on every recomposition —
    // Vico's own guidance flags needless repeated transactions (issue #670).
    val sampleDays = remember(raw, display, plotDays) {
        if (raw) display.map { it.day + 0.5 } else plotDays
    }
    val sampleValues = remember(raw, display, smoothValues) {
        if (raw) display.map { it.value } else smoothValues
    }
    // A ramp ending beyond the chart horizon is clamped so its dashed guide line stays
    // inside the visible window instead of stretching the x-range toward the target date.
    val rampSegment = remember(rampDisplay, firstDay, endDay) {
        rampDisplay?.let { (a, b) ->
            val x0 = a.day.toDouble().coerceIn(firstDay, endDay)
            val x1 = b.day.toDouble().coerceIn(firstDay, endDay)
            if (x1 <= x0) {
                null
            } else {
                val span = (b.day - a.day).toDouble().coerceAtLeast(1e-9)
                ChartSegment(
                    x0 = x0,
                    y0 = a.value + (b.value - a.value) * ((x0 - a.day) / span),
                    x1 = x1,
                    y1 = b.value + (b.value - a.value) * ((x1 - a.day) / span),
                )
            }
        }
    }
    val dataValues = remember(sampleValues, display, recordsDisplay) {
        sampleValues + display.map { it.value } + recordsDisplay.map { it.y }
    }
    val domain = remember(dataValues, targetDisplay, rampSegment) {
        chartDomain(
            dataValues,
            listOfNotNull(
                targetDisplay,
                rampSegment?.y0,
                rampSegment?.y1,
            ),
        )
    }
    // A far-away goal must not squash the data into a shelf. When the goal is
    // outside the readable band, the line is omitted; the summary/caption still
    // carries the goal value.
    val visibleRamp = rampSegment.takeIf { domain.referenceVisible }
    val visibleTarget = targetDisplay.takeIf { domain.referenceVisible }

    val producer = remember { CartesianChartModelProducer() }
    val recordWalker = rememberRecordWalker(recordsDisplay)
    val selectedRecordText = recordWalker.selected?.let {
        stringResource(
            R.string.chart_selected_record,
            formatDate(it.x.toLong()),
            formatDisplay(it.y),
        )
    }
    LaunchedEffect(
        sampleDays,
        sampleValues,
        display,
        recordsDisplay,
        latestRecord,
        visibleRamp,
        visibleTarget,
    ) {
        producer.runTransaction {
            lineModel {
                series(sampleDays, sampleValues)
                // Raw records ride an invisible line so their dots mark real entries —
                // EVERY record in the model, so the touch marker reaches anything the
                // a11y walker can reach; crowded dots thin via PointSpacing, not a cap.
                series(recordsDisplay.map { it.x }, recordsDisplay.map { it.y })
                when {
                    visibleRamp != null -> series(
                        listOf(visibleRamp.x0, visibleRamp.x1),
                        listOf(visibleRamp.y0, visibleRamp.y1),
                    )

                    visibleTarget != null -> series(
                        listOf(firstDay, endDay),
                        listOf(visibleTarget, visibleTarget),
                    )
                }
                // One accent on the newest record: the chart still says "where now"
                // without bringing back axes or value labels.
                latestRecord?.let { series(listOf(it.x), listOf(it.y)) }
            }
        }
    }

    // The chart is a reading, not an editor: the whole history stays in view and
    // gestures never rescale it. A data change morphs the drawing (SparklineHost's
    // §3.5 "Chart data change" spec); scrolling never re-runs a transaction, so the
    // panel still stays still while the list around it scrolls.
    val mainLine = trendMainLine(color)
    val recordLine = trendRecordLine(color)
    val referenceLine =
        if (visibleRamp != null || visibleTarget != null) trendReferenceLine() else null
    val latestLine = rememberLatestPointLine(color)
    // Remembered on the semantic line inputs: rememberRecordMarkerLineLayer keys its
    // cache on these providers, so fresh SAM instances per recomposition would rebuild
    // the record-marker layer and its interpolator every frame.
    val lineProvider = remember(mainLine, recordLine, referenceLine, latestLine) {
        LineCartesianLayer.LineProvider.series(
            listOfNotNull(mainLine, recordLine, referenceLine, latestLine)
        )
    }
    val rangeProvider = remember(domain) {
        CartesianLayerRangeProvider.fixed(minY = domain.min, maxY = domain.max)
    }

    // Targets only sit on raw records (RecordMarkerLineLayer), so the marker readout
    // is the logged value itself — never an interpolated curve point.
    val marker = rememberSparklineMarker(
        formatX = { formatDate(it.toLong()) },
        formatY = formatDisplay,
        dataSeries = { it == ChartTokens.RecordSeriesIndex },
    )
    Box(
        modifier
            .fillMaxWidth()
            .testTag("$tag-chart")
            .semantics(mergeDescendants = true) {
                if (summary != null) this.contentDescription = summary
                if (selectedRecordText != null) stateDescription = selectedRecordText
                customActions = recordWalker.actions
            },
    ) {
        SparklineHost(
            chart = rememberCartesianChart(
                rememberRecordMarkerLineLayer(
                    lineProvider = lineProvider,
                    rangeProvider = rangeProvider,
                ),
                marker = marker,
            ),
            producer = producer,
            modifier = Modifier
                .fillMaxWidth()
                .height(height),
            entryPulse = entryPulse,
        )
    }
}

/** Direction wording shared by every chart's content description. */
@StringRes
internal fun trendDirectionRes(first: Double, last: Double, epsilon: Double): Int = when {
    last - first > epsilon -> R.string.chart_desc_direction_up
    first - last > epsilon -> R.string.chart_desc_direction_down
    else -> R.string.chart_desc_direction_flat
}

private data class ChartSegment(val x0: Double, val y0: Double, val x1: Double, val y1: Double)

@Composable
private fun trendMainLine(color: Color) =
    LineCartesianLayer.rememberLine(
        fill = LineCartesianLayer.LineFill.single(Fill(color)),
        stroke = LineCartesianLayer.LineStroke.Continuous(
            ChartTokens.LineWidth,
            StrokeCap.Round,
        ),
    )

/** Invisible carrier line whose only job is to host dots at the real record positions. */
@Composable
internal fun trendRecordLine(color: Color) =
    LineCartesianLayer.rememberLine(
        fill = LineCartesianLayer.LineFill.single(Fill(Color.Transparent)),
        stroke = LineCartesianLayer.LineStroke.Continuous(
            ChartTokens.PointStroke,
            StrokeCap.Round,
        ),
        pointProvider = LineCartesianLayer.PointProvider.single(
            LineCartesianLayer.Point(
                dataPointComponent(color),
                ChartTokens.DotSize,
            ),
        ),
    )

@Composable
private fun trendReferenceLine() =
    LineCartesianLayer.rememberLine(
        fill = LineCartesianLayer.LineFill.single(Fill(MaterialTheme.colorScheme.outline)),
        stroke = LineCartesianLayer.LineStroke.Dashed(
            ChartTokens.TargetLineWidth,
            StrokeCap.Round,
            ChartTokens.DashLength,
            ChartTokens.DashLength,
        ),
    )

/**
 * Sample days for the trend line over the recorded range: whole days between the
 * ends, with the endpoints at the first and last record's own x (fractional days).
 * [TrendChart] moves the whole-day samples to day midpoints when plotting, where a
 * single record sits.
 */
private fun sampledDays(first: Double, last: Double): List<Double> {
    val interior = if (last - first <= ChartTokens.TrendSamples) {
        (ceil(first).toLong()..floor(last).toLong()).map { it.toDouble() }
    } else {
        List(ChartTokens.TrendSamples - 1) { i ->
            floor(first + (last - first) * (i + 1) / ChartTokens.TrendSamples)
        }.filter { it > first && it < last }
    }
    return (interior + first + last).sorted().distinct()
}

internal data class ChartDomain(
    val min: Double,
    val max: Double,
    val referenceVisible: Boolean,
)

/**
 * The plot's vertical range. The data always fits with [ChartTokens.YPadFraction];
 * a reference (goal or ramp) is included only when it sits within one data-span of
 * the data. A goal far outside the data must not squash the trend into a shelf —
 * when it is omitted, the surrounding summary still names it.
 */
internal fun chartDomain(
    values: List<Double>,
    reference: List<Double> = emptyList(),
): ChartDomain {
    if (values.isEmpty()) return ChartDomain(0.0, 1.0, referenceVisible = false)
    val dataLo = values.min()
    val dataHi = values.max()
    val dataSpan = (dataHi - dataLo).takeIf { it > 0.0 } ?: 1.0
    val allowedLo = dataLo - dataSpan * REFERENCE_EXPANSION
    val allowedHi = dataHi + dataSpan * REFERENCE_EXPANSION
    val referenceVisible = reference.isNotEmpty() && reference.all { it in allowedLo..allowedHi }
    val lo = if (referenceVisible) minOf(dataLo, reference.min()) else dataLo
    val hi = if (referenceVisible) maxOf(dataHi, reference.max()) else dataHi
    val paddedLo = if (hi == lo) lo - 1.0 else lo
    val paddedHi = if (hi == lo) hi + 1.0 else hi
    val pad = (paddedHi - paddedLo) * ChartTokens.YPadFraction
    return ChartDomain(paddedLo - pad, paddedHi + pad, referenceVisible)
}

private const val REFERENCE_EXPANSION = 1.0
