package app.frank.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import app.frank.R
import app.frank.nutrition.DailyValue
import com.patrykandpatrick.vico.compose.cartesian.CartesianDrawingContext
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianChartModelProducer
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianLayerRangeProvider
import com.patrykandpatrick.vico.compose.cartesian.data.lineModel
import com.patrykandpatrick.vico.compose.cartesian.decoration.Decoration
import com.patrykandpatrick.vico.compose.cartesian.layer.LineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLine
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.rememberCartesianChart
import com.patrykandpatrick.vico.compose.common.Fill

/**
 * Sleep as nightly measurements, not a continuous line: one dot per night, a
 * translucent healthy-range band and a thin 7-night moving average. A missing
 * night is a gap in the dots/average, not a zero.
 */
@Composable
internal fun NightDotsChart(
    points: List<DailyValue>,
    healthyBand: ClosedFloatingPointRange<Double>?,
    color: Color,
    formatValue: (Double) -> String,
    formatDate: (Long) -> String,
    modifier: Modifier = Modifier,
    height: Dp = ChartTokens.BodyChartHeight,
    contentDescription: String? = null,
    tag: String = "night",
    entryPulse: OneShotEntryPulse? = null,
) {
    if (points.size < 2) return
    val summary = contentDescription
    val allSorted = remember(points) { points.sortedBy { it.day } }
    // A sparkline only needs the recent window; statistics around it still cover all history.
    val sorted = remember(allSorted) { allSorted.takeLast(ChartTokens.BodyChartDays) }
    // Every night rides the model — the touch marker reaches anything the a11y
    // walker can; crowded dots thin via PointSpacing, not a data cap.
    val plotPoints = remember(sorted) {
        sorted.map { RecordPoint(it.day + 0.5, it.value) }
    }
    val recordWalker = rememberRecordWalker(allSorted)
    val selectedText = recordWalker.selected?.let {
        stringResource(
            R.string.chart_selected_record,
            formatDate(it.day),
            formatValue(it.value),
        )
    }
    val averageSegments = remember(sorted) { rollingAverageSegments(sorted, NIGHT_WINDOW) }
    val producer = remember { CartesianChartModelProducer() }
    val dotsLine = LineCartesianLayer.rememberLine(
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
    val averageLine = LineCartesianLayer.rememberLine(
        fill = LineCartesianLayer.LineFill.single(
            Fill(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = ChartTokens.SleepAverageAlpha))
        ),
        stroke = LineCartesianLayer.LineStroke.Continuous(
            ChartTokens.AverageLineWidth,
            StrokeCap.Round,
        ),
    )
    val latestLine = rememberLatestPointLine(color)
    val latest = plotPoints.last()
    LaunchedEffect(plotPoints, averageSegments, latest) {
        producer.runTransaction {
            lineModel {
                series(plotPoints.map { it.x }, plotPoints.map { it.y })
                averageSegments.forEach { segment ->
                    series(
                        segment.map { it.day + 0.5 },
                        segment.map { it.value },
                    )
                }
                series(listOf(latest.x), listOf(latest.y))
            }
        }
    }
    // Capping hides extreme dots, but the rolling average still uses every
    // point. The fixed domain must include the uncapped range or the average
    // line can be clipped at the top or bottom of the plot. Remembered on its
    // inputs: a fresh list identity would rebuild the domain, the range
    // provider and the layer on every recomposition.
    val domain = remember(allSorted, averageSegments, healthyBand) {
        chartDomain(
            buildList {
                addAll(allSorted.map { it.value })
                averageSegments.forEach { segment -> addAll(segment.map { it.value }) }
                healthyBand?.let {
                    add(it.start)
                    add(it.endInclusive)
                }
            }
        )
    }
    val rangeProvider = remember(domain, plotPoints) {
        CartesianLayerRangeProvider.fixed(
            minX = plotPoints.first().x,
            maxX = plotPoints.last().x,
            minY = domain.min,
            maxY = domain.max,
        )
    }
    val bandColor = MaterialTheme.colorScheme.primary.copy(alpha = ChartTokens.SleepBandAlpha)
    val bandEdgeColor = MaterialTheme.colorScheme.outline
    val bandEdgeWidth = with(LocalDensity.current) { ChartTokens.SleepBandEdgeWidth.toPx() }
    val bandDecoration = healthyBand?.let { band ->
        remember(band, bandColor, bandEdgeColor, bandEdgeWidth) {
            SleepBandDecoration(band, bandColor, bandEdgeColor, bandEdgeWidth)
        }
    }
    val marker = rememberSparklineMarker(
        formatX = { formatDate(it.toLong()) },
        formatY = formatValue,
        dataSeries = { it == ChartTokens.NightDotsSeriesIndex },
    )
    SparklineHost(
        chart = rememberCartesianChart(
            rememberLineCartesianLayer(
                pointSpacing = ChartTokens.PointSpacing,
                lineProvider = LineCartesianLayer.LineProvider.series(
                    buildList {
                        add(dotsLine)
                        repeat(averageSegments.size) { add(averageLine) }
                        add(latestLine)
                    }
                ),
                rangeProvider = rangeProvider,
            ),
            marker = marker,
            decorations = listOfNotNull(bandDecoration),
        ),
        producer = producer,
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .testTag("$tag-chart")
            .semantics {
                if (summary != null) this.contentDescription = summary
                if (selectedText != null) stateDescription = selectedText
                customActions = recordWalker.actions
            },
        entryPulse = entryPulse,
    )
}

private class SleepBandDecoration(
    private val band: ClosedFloatingPointRange<Double>,
    color: Color,
    edgeColor: Color,
    private val edgeWidth: Float,
) : Decoration {
    private val fillPaint = Paint().apply { this.color = color }
    private val edgePaint = Paint().apply { this.color = edgeColor }

    override fun drawUnderLayers(context: CartesianDrawingContext) {
        with(context) {
            val yRange = ranges.getYRange(null)
            if (yRange.length <= 0.0) return
            val top = (layerBounds.bottom -
                ((band.endInclusive - yRange.minY) / yRange.length).toFloat() * layerBounds.height)
                .coerceIn(layerBounds.top, layerBounds.bottom)
            val bottom = (layerBounds.bottom -
                ((band.start - yRange.minY) / yRange.length).toFloat() * layerBounds.height)
                .coerceIn(layerBounds.top, layerBounds.bottom)
            if (bottom <= top) return
            canvas.drawRect(layerBounds.left, top, layerBounds.right, bottom, fillPaint)
            canvas.drawRect(layerBounds.left, top, layerBounds.right, top + edgeWidth, edgePaint)
            canvas.drawRect(
                layerBounds.left,
                bottom - edgeWidth,
                layerBounds.right,
                bottom,
                edgePaint,
            )
        }
    }
}

private fun rollingAverageSegments(
    points: List<DailyValue>,
    windowDays: Int,
): List<List<DailyValue>> {
    if (points.isEmpty()) return emptyList()
    val byDay = points.associateBy { it.day }
    val result = mutableListOf<MutableList<DailyValue>>()
    points.forEach { point ->
        val values = (point.day - windowDays + 1..point.day)
            .mapNotNull { byDay[it]?.value }
        if (values.isEmpty()) return@forEach
        if (result.isEmpty() || result.last().last().day + 1 != point.day) {
            result.add(mutableListOf())
        }
        result.last().add(DailyValue(point.day, values.average()))
    }
    return result
}

private const val NIGHT_WINDOW = 7
