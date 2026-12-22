@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.frank.nutritionui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.frank.R
import app.frank.nutrition.DisplayUnits
import app.frank.nutrition.MeasurementFormat
import app.frank.nutrition.MetricKind
import app.frank.nutrition.MetricSpec
import app.frank.nutrition.WellnessSignals
import app.frank.nutrition.ZoneAnalysis
import app.frank.nutrition.ZoneStrip
import app.frank.nutrition.formatMinutes
import app.frank.nutrition.unitLabels
import app.frank.ui.AppAdaptiveSheet
import app.frank.ui.Dimens
import app.frank.ui.heading
import app.frank.ui.uiLocale
import java.util.Locale

/** The zone strip tap: an analysis of the current reading against the band —
 *  where it stands, which way the week is moving and (for sleep) the 7-night
 *  context. The ℹ icon stays the static reference; the strip answers "and
 *  what about MY number". Facts only, mirroring InsightEngine — no diagnosis,
 *  no advice; distances and directions the user can verify on the chart. */
@Composable
internal fun ZoneAnalysisSheet(
    kind: MetricKind,
    spec: MetricSpec,
    strip: ZoneStrip,
    units: DisplayUnits,
    weekDelta: Double?,
    sleepStats: WellnessSignals.SleepStats?,
    onDismiss: () -> Unit,
) {
    val locale = uiLocale()
    val labels = unitLabels()
    AppAdaptiveSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .testTag("zone-analysis-sheet-$kind"),
            verticalArrangement = Arrangement.spacedBy(Dimens.space8),
        ) {
            Text(
                stringResource(spec.labelRes),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .padding(horizontal = Dimens.space24)
                    .heading(),
            )

            AnalysisSection(R.string.zone_analysis_position_title) {
                Text(
                    positionSentence(strip, spec, units, locale),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            if (weekDelta != null) {
                AnalysisSection(R.string.zone_analysis_trend_title) {
                    Text(
                        trendSentence(strip, weekDelta, spec, units, locale),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }

            // Sleep is judged by the week, not the night: one short night is
            // noise, a week of them is the signal (the same stats the coach
            // LLM sees from get_activity_summary).
            if (kind == MetricKind.SLEEP_MINUTES && sleepStats != null) {
                AnalysisSection(R.string.zone_analysis_sleep_title) {
                    Text(
                        stringResource(
                            R.string.zone_analysis_sleep_avg,
                            formatMinutes(sleepStats.avgMinutes.toLong(), labels)
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        pluralStringResource(
                            R.plurals.zone_analysis_sleep_short,
                            sleepStats.shortNights,
                            sleepStats.shortNights,
                            sleepStats.nights,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (sleepStats.debtMinutes > 0) {
                        Text(
                            stringResource(
                                R.string.zone_analysis_sleep_debt,
                                formatMinutes(sleepStats.debtMinutes, labels)
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }

            Text(
                stringResource(R.string.info_disclaimer),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(
                    horizontal = Dimens.space24,
                    vertical = Dimens.space16,
                ),
            )
        }
    }
}

@Composable
private fun AnalysisSection(titleRes: Int, content: @Composable () -> Unit) {
    Column(Modifier.padding(horizontal = Dimens.space24)) {
        Text(
            stringResource(titleRes),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.heading(),
        )
        content()
    }
}

@Composable
private fun positionSentence(
    strip: ZoneStrip,
    spec: MetricSpec,
    units: DisplayUnits,
    locale: Locale,
): String {
    // A zone whose high edge is the axis end is one-sided: above it there is no
    // "range", only distance to the single healthy bound (the hip/WHR strip).
    val upperUnbounded = strip.zone.high >= strip.axisMax
    val pos = ZoneAnalysis.position(strip.zone, strip.current, upperUnbounded)
    val labels = unitLabels()
    fun fmt(v: Double) = MeasurementFormat.format(spec, v, units, locale, labels)
    val value = fmt(strip.current)
    val low = fmt(strip.zone.low)
    val high = fmt(strip.zone.high)
    return when {
        pos.belowLowerBy != null && upperUnbounded ->
            stringResource(R.string.zone_analysis_one_sided_below, value, fmt(pos.belowLowerBy), low)

        pos.belowLowerBy != null ->
            stringResource(R.string.zone_analysis_below, value, fmt(pos.belowLowerBy), low, high)

        pos.aboveUpperBy != null ->
            stringResource(R.string.zone_analysis_above, value, fmt(pos.aboveUpperBy), low, high)

        upperUnbounded ->
            stringResource(
                R.string.zone_analysis_one_sided,
                value,
                fmt(pos.marginInsideBy ?: 0.0),
                low,
            )

        else ->
            stringResource(
                R.string.zone_analysis_inside,
                value,
                fmt(pos.marginInsideBy ?: 0.0),
                low,
                high,
            )
    }
}

@Composable
private fun trendSentence(
    strip: ZoneStrip,
    weekDelta: Double,
    spec: MetricSpec,
    units: DisplayUnits,
    locale: Locale,
): String {
    val signed = formatSignedMeasurement(spec, weekDelta, units, locale, unitLabels())
    return when (ZoneAnalysis.trendDirection(strip.status, weekDelta)) {
        ZoneAnalysis.TrendDirection.TOWARD_RANGE ->
            stringResource(R.string.zone_analysis_trend_toward, signed)

        ZoneAnalysis.TrendDirection.AWAY_FROM_RANGE ->
            stringResource(R.string.zone_analysis_trend_away, signed)

        null -> stringResource(R.string.zone_analysis_trend_flat, signed)
    }
}
