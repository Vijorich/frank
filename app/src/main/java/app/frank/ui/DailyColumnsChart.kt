package app.frank.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import app.frank.R
import app.frank.nutrition.DailyValue
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianChartModelProducer
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianLayerRangeProvider
import com.patrykandpatrick.vico.compose.cartesian.data.columnModel
import com.patrykandpatrick.vico.compose.cartesian.layer.ColumnCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberColumnCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.rememberCartesianChart
import com.patrykandpatrick.vico.compose.common.Fill
import com.patrykandpatrick.vico.compose.common.component.rememberLineComponent

/**
 * Daily totals as columns from a real zero baseline. A missing day is a missing
 * column, not a zero-height bar. Epoch-day x values preserve gaps between records.
 */
@Composable
internal fun DailyColumnsChart(
    points: List<DailyValue>,
    color: Color,
    formatValue: (Double) -> String,
    formatDate: (Long) -> String,
    modifier: Modifier = Modifier,
    height: Dp = ChartTokens.BodyChartHeight,
    contentDescription: String? = null,
    tag: String = "columns",
    /** Window the plot to the newest [maxDays] days; null shows the whole history. */
    maxDays: Int? = null,
    entryPulse: OneShotEntryPulse? = null,
) {
    if (points.size < 2) return
    val summary = contentDescription
    val allSorted = remember(points) { points.sortedBy { it.day } }
    // A windowed plot keeps the bars legible; the statistics and the a11y record
    // walk below still cover the full history.
    val sorted = remember(allSorted, maxDays) {
        if (maxDays == null) allSorted else allSorted.takeLast(maxDays)
    }
    val recordWalker = rememberRecordWalker(allSorted)
    val selectedText = recordWalker.selected?.let {
        stringResource(
            R.string.chart_selected_record,
            formatDate(it.day),
            formatValue(it.value),
        )
    }
    val producer = remember { CartesianChartModelProducer() }
    val regularColumn = rememberLineComponent(
        fill = Fill(color),
        thickness = ChartTokens.ColumnWidth,
        shape = RoundedCornerShape(
            topStart = ChartTokens.ColumnRadius,
            topEnd = ChartTokens.ColumnRadius,
        ),
    )
    val columnProvider = remember(regularColumn) {
        ColumnCartesianLayer.ColumnProvider.series(listOf(regularColumn))
    }
    LaunchedEffect(sorted) {
        producer.runTransaction {
            columnModel {
                series(
                    x = sorted.map { it.day.toDouble() },
                    y = sorted.map { it.value },
                )
            }
        }
    }
    val (minY, maxY) = remember(sorted) { dailyColumnYDomain(sorted.map { it.value }) }
    // The x bounds come from the sorted points, so their days are keys: the y domain
    // can stay put while the day span moves (a day rolls in, the oldest is dropped),
    // and a provider remembered on the y domain alone would keep the old axis and clip
    // the columns. Days rather than the list keep the key comparison O(1).
    val rangeProvider = remember(minY, maxY, sorted.first().day, sorted.last().day) {
        CartesianLayerRangeProvider.fixed(
            minX = sorted.first().day.toDouble(),
            maxX = sorted.last().day.toDouble(),
            minY = minY,
            maxY = maxY,
        )
    }
    val marker = rememberSparklineMarker(
        formatX = { formatDate(it.toLong()) },
        formatY = formatValue,
    )
    SparklineHost(
        chart = rememberCartesianChart(
            rememberColumnCartesianLayer(
                columnProvider = columnProvider,
                rangeProvider = rangeProvider,
            ),
            marker = marker,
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

internal fun dailyColumnYDomain(values: List<Double>): Pair<Double, Double> =
    0.0 to values.max().coerceAtLeast(1.0) * 1.1
