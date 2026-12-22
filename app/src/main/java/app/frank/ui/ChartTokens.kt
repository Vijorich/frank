package app.frank.ui

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.patrykandpatrick.vico.compose.cartesian.axis.Axis
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianLayerDrawingModelInterpolator
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianLayerRangeProvider
import com.patrykandpatrick.vico.compose.cartesian.data.LineCartesianLayerDrawingModel
import com.patrykandpatrick.vico.compose.cartesian.layer.LineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.marker.CartesianMarker
import com.patrykandpatrick.vico.compose.cartesian.marker.LineCartesianLayerMarkerTarget
import com.patrykandpatrick.vico.compose.common.Fill
import com.patrykandpatrick.vico.compose.common.component.rememberShapeComponent

internal object ChartTokens {
    val AreaChartHeight = Dimens.chartAreaHeight

    /** The body-metric detail plot height: trend, column and night-dot charts. */
    val BodyChartHeight = Dimens.chartBodyHeight

    const val TrendSamples = 96

    val LineWidth = 3.dp

    val TargetLineWidth = 2.dp

    /** The 7-night sleep average: quieter than the main metric line. */
    val AverageLineWidth = 2.dp

    val DashLength = 6.dp

    val DotSize = 8.dp

    /** The single accent dot on the latest record: one focus point, no label. */
    val LatestDotSize = 11.dp

    val PointStroke = 2.dp

    /** Minimum horizontal distance between plotted x slots. Vico's 32.dp default
     *  leaves too few slots for a 10–20 record sparkline, thinning the record dots. */
    val PointSpacing = 8.dp

    /** Recent window for body charts whose marks need horizontal room. */
    const val BodyChartDays = 30

    /** Daily-total columns: thin enough for 30 days, rounded at the top only. */
    val ColumnWidth = 10.dp

    val ColumnRadius = 4.dp

    val GuidelineWidth = 1.dp

    const val AreaFillAlpha = 0.3f

    const val GuidelineAlpha = 0.5f

    const val SleepBandAlpha = 0.08f

    const val SleepAverageAlpha = 0.55f

    val SleepBandEdgeWidth = 1.dp

    const val YPadFraction = 0.18

    /** Model series index of the raw-record carrier line in [TrendChart]. */
    const val RecordSeriesIndex = 1

    /** Model series index of the night-dots carrier line in [NightDotsChart]:
     *  dots first, then one series per rolling-average segment, then the accent. */
    const val NightDotsSeriesIndex = 0
}

/** The in-transcript chart scale: rings, tracks and markers at chat-widget size.
 *  Same chart family as [ChartTokens], smaller because the card sits inside a bubble. */
internal object WidgetTokens {
    val RingSize = 56.dp
    val RingStroke = 7.dp
    val TrackHeight = Dimens.chartTrackHeight
    val ChartHeight = 72.dp
    val MarkerRadius = 5.5.dp
    val MarkerHalo = 8.5.dp
    val MarkerBorder = 2.dp
    val WideBreakpoint = Dimens.bubbleExpandedMax

    const val RangeAlpha = 0.4f

    const val HaloAlpha = 0.22f
}

internal fun gradientAreaFill(color: Color): LineCartesianLayer.AreaFill =
    LineCartesianLayer.AreaFill.single(
        Fill(
            Brush.verticalGradient(
                listOf(color.copy(alpha = ChartTokens.AreaFillAlpha), Color.Transparent),
            ),
        ),
    )

/**
 * [LineCartesianLayer] exposing marker targets ONLY at the raw-record series' x positions.
 * Touching the chart snaps to the nearest logged record — the readout is exactly the
 * recorded value, never a point of the smoothed/interpolated curve (which stays a purely
 * visual guide). [LineCartesianLayer.updateMarkerTargets] cannot be intercepted directly
 * (Kotlin forbids `super` calls on member-extension overrides), so the targets map is
 * filtered to the keys where the record series has an entry.
 */
internal class RecordMarkerLineLayer(
    lineProvider: LineProvider,
    pointSpacing: Dp,
    rangeProvider: CartesianLayerRangeProvider,
    verticalAxisPosition: Axis.Position.Vertical?,
    drawingModelInterpolator: CartesianLayerDrawingModelInterpolator<
        LineCartesianLayerDrawingModel.Entry,
        LineCartesianLayerDrawingModel,
        >,
) : LineCartesianLayer(
    lineProvider,
    pointSpacing,
    rangeProvider,
    verticalAxisPosition,
    drawingModelInterpolator,
) {
    override val markerTargets: Map<Double, List<CartesianMarker.Target>>
        get() = super.markerTargets.filterValues { targets ->
            targets.any { target ->
                target is LineCartesianLayerMarkerTarget &&
                    target.points.any { it.entry.seriesIndex == ChartTokens.RecordSeriesIndex }
            }
        }
}

/** [rememberLineCartesianLayer] twin backed by [RecordMarkerLineLayer]. */
@Composable
internal fun rememberRecordMarkerLineLayer(
    lineProvider: LineCartesianLayer.LineProvider,
    rangeProvider: CartesianLayerRangeProvider,
): LineCartesianLayer = remember(lineProvider, rangeProvider) {
    RecordMarkerLineLayer(
        lineProvider = lineProvider,
        // Tighter than Vico's 32.dp default: every record dot gets a slot.
        pointSpacing = ChartTokens.PointSpacing,
        rangeProvider = rangeProvider,
        verticalAxisPosition = null,
        drawingModelInterpolator = CartesianLayerDrawingModelInterpolator.line(),
    )
}

@Composable
internal fun dataPointComponent(color: Color) =
    rememberShapeComponent(
        fill = Fill(color),
        shape = CircleShape,
        strokeFill = Fill(MaterialTheme.colorScheme.surface),
        strokeThickness = ChartTokens.PointStroke,
    )
