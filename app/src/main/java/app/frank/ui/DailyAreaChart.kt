package app.frank.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianChartModelProducer
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianLayerRangeProvider
import com.patrykandpatrick.vico.compose.cartesian.data.lineModel
import com.patrykandpatrick.vico.compose.cartesian.layer.LineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLine
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.rememberCartesianChart
import com.patrykandpatrick.vico.compose.common.Fill
import kotlinx.collections.immutable.ImmutableList

/**
 * Line or area chart for level metrics. Daily totals belong in [DailyColumnsChart]
 * so they keep a zero baseline; missing days belong there too — a gap there is a
 * missing column, this chart's callers only pass contiguous windows. Renders
 * NOTHING for an empty or single-value [values] list (the caller's slot
 * collapses): every caller must handle the empty state itself with an
 * [EmptyState] before composing this chart.
 */
@Composable
fun DailyAreaChart(
    values: ImmutableList<Float>,
    goal: Float?,
    color: Color,
    modifier: Modifier = Modifier,
    height: Dp = ChartTokens.AreaChartHeight,
    contentDescription: String? = null,
    /** Fill a level-metric area, or keep a line-only metric such as weight. */
    filled: Boolean = true,
    showDots: Boolean? = null,
    entryPulse: OneShotEntryPulse? = null,
) {
    // A single record is a value, not a trend.
    if (values.size < 2) return
    val summary = contentDescription
    val producer = remember { CartesianChartModelProducer() }
    val domain = remember(values, goal) {
        chartDomain(values.map { it.toDouble() }, listOfNotNull(goal?.toDouble()))
    }
    // A goal far outside the data is omitted rather than flattening the trend; the
    // caller's caption still names it.
    val goalSeries = goal?.takeIf { domain.referenceVisible }
    // The single accent dot: the newest day.
    val latestPoint = remember(values) {
        values.lastIndex.toDouble() to values.last().toDouble()
    }
    LaunchedEffect(values, goalSeries, latestPoint) {
        producer.runTransaction {
            lineModel {
                series(values.indices.map { it.toDouble() }, values.map { it.toDouble() })
                goalSeries?.let { g ->
                    series(
                        listOf(0.0, (values.size - 1).toDouble()),
                        listOf(g.toDouble(), g.toDouble()),
                    )
                }
                latestPoint.let { (x, y) -> series(listOf(x), listOf(y)) }
            }
        }
    }
    val drawDots = showDots ?: (values.size <= 10)
    val areaFill = if (filled) gradientAreaFill(color) else null
    val dataPoint = dataPointComponent(color)
    val dataLine = LineCartesianLayer.rememberLine(
        fill = LineCartesianLayer.LineFill.single(Fill(color)),
        stroke = LineCartesianLayer.LineStroke.Continuous(
            ChartTokens.LineWidth,
            StrokeCap.Round,
        ),
        areaFill = areaFill,
        pointProvider = if (drawDots) {
            LineCartesianLayer.PointProvider.single(
                LineCartesianLayer.Point(
                    dataPoint,
                    ChartTokens.DotSize,
                ),
            )
        } else {
            null
        },
    )
    val goalLine = LineCartesianLayer.rememberLine(
        fill = LineCartesianLayer.LineFill.single(Fill(MaterialTheme.colorScheme.outline)),
        stroke = LineCartesianLayer.LineStroke.Dashed(
            ChartTokens.TargetLineWidth,
            StrokeCap.Round,
            ChartTokens.DashLength,
            ChartTokens.DashLength,
        ),
    )
    val latestLine = rememberLatestPointLine(color)
    // Model order: the data line, the optional goal, the latest-point accent.
    val lineProvider = remember(dataLine, goalLine, latestLine, goalSeries) {
        LineCartesianLayer.LineProvider.series(
            buildList {
                add(dataLine)
                if (goalSeries != null) add(goalLine)
                add(latestLine)
            },
        )
    }
    val rangeProvider = remember(domain, values) {
        CartesianLayerRangeProvider.fixed(
            minX = 0.0,
            maxX = (values.size - 1).toDouble(),
            minY = domain.min,
            maxY = domain.max,
        )
    }
    SparklineHost(
        chart = rememberCartesianChart(
            rememberLineCartesianLayer(
                pointSpacing = ChartTokens.PointSpacing,
                lineProvider = lineProvider,
                rangeProvider = rangeProvider,
            ),
        ),
        producer = producer,
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .semantics { if (summary != null) this.contentDescription = summary },
        entryPulse = entryPulse,
    )
}
