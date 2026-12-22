package app.frank.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.style.TextOverflow
import app.frank.R
import com.patrykandpatrick.vico.compose.cartesian.CartesianChart
import com.patrykandpatrick.vico.compose.cartesian.CartesianChartHost
import com.patrykandpatrick.vico.compose.cartesian.CartesianDrawingContext
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianChartModelProducer
import com.patrykandpatrick.vico.compose.cartesian.layer.LineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLine
import com.patrykandpatrick.vico.compose.cartesian.marker.CartesianMarker
import com.patrykandpatrick.vico.compose.cartesian.marker.ColumnCartesianLayerMarkerTarget
import com.patrykandpatrick.vico.compose.cartesian.marker.DefaultCartesianMarker
import com.patrykandpatrick.vico.compose.cartesian.marker.LineCartesianLayerMarkerTarget
import com.patrykandpatrick.vico.compose.cartesian.marker.rememberDefaultCartesianMarker
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoScrollState
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoZoomState
import com.patrykandpatrick.vico.compose.common.Fill
import com.patrykandpatrick.vico.compose.common.Insets
import com.patrykandpatrick.vico.compose.common.component.rememberLineComponent
import com.patrykandpatrick.vico.compose.common.component.rememberShapeComponent
import com.patrykandpatrick.vico.compose.common.component.rememberTextComponent

/**
 * The shared read-only chart host: whole history in view, no scroll, no zoom.
 * A committed data change morphs the drawing on [chartDataChangeSpec]'s
 * default spatial token; a one-shot [entryPulse] arms Vico's initial animation
 * only on a true empty -> data transition (consumed once so a remount or lazy
 * viewport re-entry never replays it). Animator scale 0 removes the slots, so
 * the swap snaps. The panel stays still while the list around it scrolls:
 * scrolling never re-runs a data transaction.
 */
@Composable
internal fun SparklineHost(
    chart: CartesianChart,
    producer: CartesianChartModelProducer,
    modifier: Modifier = Modifier,
    entryPulse: OneShotEntryPulse? = null,
) {
    // First-appearance reveal (DESIGN.md §3.5 "Chart data change"): only a true
    // empty -> data transition supplies a pulse, and the chart consumes it once
    // so a re-composed/remounted host never replays the reveal.
    val animateInitial = remember { entryPulse?.consume() == true }
    CartesianChartHost(
        chart = chart,
        modelProducer = producer,
        modifier = modifier,
        scrollState = rememberVicoScrollState(scrollEnabled = false),
        zoomState = rememberVicoZoomState(zoomEnabled = false),
        animationSpec = chartDataChangeSpec(),
        // Entry reveal stays off unless the caller's one-shot pulse armed it:
        // `runTransaction` is async, so a fresh producer per lazy re-entry would
        // otherwise replay the reveal on every scroll return.
        initialAnimationSpec = chartEntrySpec(animateInitial),
    )
}

/**
 * Press marker shared by the charts. [dataSeries] keeps the readout on a real data
 * series (not the goal line or the latest-point accent); [formatX] and [formatY]
 * receive the model's x/y values unchanged.
 */
@Composable
internal fun rememberSparklineMarker(
    formatX: (Double) -> String,
    formatY: (Double) -> String,
    dataSeries: (Int) -> Boolean = { true },
): CartesianMarker {
    val formatXState = rememberUpdatedState(formatX)
    val formatYState = rememberUpdatedState(formatY)
    val dataSeriesState = rememberUpdatedState(dataSeries)
    val formatter = remember {
        object : DefaultCartesianMarker.ValueFormatter {
            override fun format(
                context: CartesianDrawingContext,
                targets: List<CartesianMarker.Target>,
            ): CharSequence {
                val point = targets.asSequence()
                    .mapNotNull { target ->
                        when (target) {
                            is LineCartesianLayerMarkerTarget -> target.points
                                .firstOrNull { dataSeriesState.value(it.entry.seriesIndex) }
                                ?.let { it.entry.x to it.entry.y }

                            is ColumnCartesianLayerMarkerTarget -> target.columns
                                .firstOrNull { dataSeriesState.value(it.entry.seriesIndex) }
                                ?.let { it.entry.x to it.entry.y }

                            else -> null
                        }
                    }
                    .firstOrNull()
                    ?: return ""
                return "${formatYState.value(point.second)}\n" +
                    formatXState.value(point.first)
            }
        }
    }
    return rememberDefaultCartesianMarker(
        label = rememberTextComponent(
            style = FrankTextStyles.tabular(MaterialTheme.typography.titleSmall).copy(
                color = MaterialTheme.colorScheme.inverseOnSurface,
            ),
            lineCount = 2,
            overflow = TextOverflow.Clip,
            // Plain-tooltip container: 4dp corners (M3 CornerExtraSmall) with 8dp
            // padding. The previous CircleShape read as a pill on the two-line
            // readout; a tooltip-shaped container keeps the rounding proportionate.
            padding = Insets(horizontal = Dimens.space8, vertical = Dimens.space8),
            background = rememberShapeComponent(
                fill = Fill(MaterialTheme.colorScheme.inverseSurface),
                shape = MaterialTheme.shapes.extraSmall,
            ),
        ),
        valueFormatter = formatter,
        guideline = rememberLineComponent(
            Fill(MaterialTheme.colorScheme.outlineVariant.copy(alpha = ChartTokens.GuidelineAlpha)),
            ChartTokens.GuidelineWidth,
        ),
    )
}

/** The single larger dot on the newest record. */
@Composable
internal fun rememberLatestPointLine(color: Color): LineCartesianLayer.Line =
    LineCartesianLayer.rememberLine(
        fill = LineCartesianLayer.LineFill.single(Fill(Color.Transparent)),
        stroke = LineCartesianLayer.LineStroke.Continuous(
            ChartTokens.PointStroke,
            StrokeCap.Round,
        ),
        pointProvider = LineCartesianLayer.PointProvider.single(
            LineCartesianLayer.Point(
                dataPointComponent(color),
                ChartTokens.LatestDotSize,
            ),
        ),
    )

/**
 * Shared record-walk accessibility state (DESIGN.md §6.5 "accessible access to
 * inspectable values"): the selected-record index plus the previous/next custom
 * actions every chart exposes over its records. [records] must be the FULL list
 * the walker traverses — a windowed plot still walks every record.
 */
internal class RecordWalker<T>(
    private val indexState: MutableIntState,
    private val records: List<T>,
    private val previousLabel: String,
    private val nextLabel: String,
) {
    val selected: T? get() = records.getOrNull(indexState.intValue)

    val actions: List<CustomAccessibilityAction>
        get() = listOf(
            CustomAccessibilityAction(previousLabel) {
                indexState.intValue = (indexState.intValue - 1).coerceAtLeast(0)
                true
            },
            CustomAccessibilityAction(nextLabel) {
                indexState.intValue =
                    (indexState.intValue + 1).coerceAtMost(records.lastIndex)
                true
            },
        )
}

/** [rememberRecordWalker] starts on the newest record, like every chart's readout. */
@Composable
internal fun <T> rememberRecordWalker(records: List<T>): RecordWalker<T> {
    val indexState = remember(records) { mutableIntStateOf(records.lastIndex) }
    val previousLabel = stringResource(R.string.chart_previous_record)
    val nextLabel = stringResource(R.string.chart_next_record)
    return remember(indexState, previousLabel, nextLabel) {
        RecordWalker(indexState, records, previousLabel, nextLabel)
    }
}
