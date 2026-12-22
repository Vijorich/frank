@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.frank.nutritionui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import app.frank.R
import app.frank.nutrition.BodyIndexes
import app.frank.nutrition.DisplayUnits
import app.frank.nutrition.MeasurementCatalog
import app.frank.nutrition.MeasurementFormat
import app.frank.nutrition.MetricKind
import app.frank.nutrition.ZoneReadout
import app.frank.nutrition.ZoneStatus
import app.frank.nutrition.ZoneStrip
import app.frank.nutrition.formatQuantity
import app.frank.nutrition.formatWeight
import app.frank.nutrition.formatMinutes
import app.frank.nutrition.roundTo
import app.frank.nutrition.unitLabels
import app.frank.ui.Dimens
import app.frank.ui.FrankTextStyles
import app.frank.ui.RowIndicationShape
import app.frank.ui.uiLocale

internal object ZoneStripTokens {
    val BarHeight = Dimens.zoneStripBarHeight

    val TrackHeight = Dimens.zoneStripTrackHeight

    val MarkerRadius = Dimens.zoneStripMarkerRadius

    val MarkerHoleRadius = Dimens.zoneStripMarkerHoleRadius
}

@Composable
internal fun ZoneStripRow(
    strip: ZoneStrip,
    modifier: Modifier = Modifier,
    units: DisplayUnits = DisplayUnits("cm", "kg"),
    tag: String = strip.readout.name,
    onClick: (() -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val locale = uiLocale()
    val valueText = zoneValueText(strip, units)
    val statusText = zoneStatusText(strip)
    val rangeLabel = stringResource(zoneRangeLabelRes(strip.readout))
    // Out-of-zone readings all accent in tertiary — the colour says "outside the healthy
    // band", the marker position and the written status say how far. Red is reserved for
    // errors, so a body reading never wears it (DESIGN.md §3.1); the previous split
    // (FAR_ABOVE = secondary, ABOVE/BELOW = tertiary) had no visible ordering.
    val accent = when (strip.status) {
        ZoneStatus.IN -> scheme.primary
        else -> scheme.tertiary
    }
    val trackColor = scheme.surfaceContainerHighest
    val bandColor = scheme.secondaryContainer
    val zoneClickLabel = stringResource(R.string.zone_strip_info_click)
    val markerFraction = remember(strip.axisMin, strip.axisMax, strip.current) {
        val span = strip.axisMax - strip.axisMin
        if (span <= 0.0) 0.5f else ((strip.current - strip.axisMin) / span).toFloat()
            .coerceIn(0f, 1f)
    }
    Box(
        modifier
            .fillMaxWidth()
            .testTag("zone-strip-$tag")
            .semantics {
                stateDescription = "$valueText · $rangeLabel · $statusText"
            },
    ) {
        Column(Modifier.fillMaxWidth()) {
            ZoneReadoutRow(valueText, statusText, accent, tag)
            Spacer(Modifier.height(Dimens.space4))
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .height(ZoneStripTokens.BarHeight),
            ) {
                val centerY = size.height / 2f
                val thickness = ZoneStripTokens.TrackHeight.toPx()
                fun xOf(value: Double): Float {
                    val span = strip.axisMax - strip.axisMin
                    if (span <= 0.0) return size.width / 2f
                    return (((value - strip.axisMin) / span) * size.width)
                        .toFloat()
                        .coerceIn(0f, size.width)
                }
                drawRoundRect(
                    color = trackColor,
                    topLeft = Offset(0f, centerY - thickness / 2f),
                    size = Size(size.width, thickness),
                    cornerRadius = CornerRadius(thickness / 2f),
                )
                drawRoundRect(
                    color = bandColor,
                    topLeft = Offset(xOf(strip.zone.low), centerY - thickness / 2f),
                    size = Size(
                        (xOf(strip.zone.high) - xOf(strip.zone.low)).coerceAtLeast(thickness),
                        thickness
                    ),
                    cornerRadius = CornerRadius(thickness / 2f),
                )
                val markerX = markerFraction.coerceIn(0f, 1f) * size.width
                drawCircle(
                    color = accent,
                    radius = ZoneStripTokens.MarkerRadius.toPx(),
                    center = Offset(markerX, centerY),
                )
                drawCircle(
                    color = trackColor,
                    radius = ZoneStripTokens.MarkerHoleRadius.toPx(),
                    center = Offset(markerX, centerY),
                )
            }
            Spacer(Modifier.height(Dimens.space4))
            // The healthy band's own values, so the marker has a scale without
            // opening the analysis sheet. WHR has no lower bound: the low edge
            // of its zone is zero, so only the upper limit is meaningful.
            // WHR is one-sided: hips above waist/threshold is the healthy side,
            // so only the lower boundary is a health threshold. The upper edge
            // is just the axis end.
            val whr = strip.readout == ZoneReadout.WHR
            val twoSided = strip.zone.low > 0.0 && !whr
            Row(Modifier.fillMaxWidth()) {
                if (twoSided || whr) {
                    Text(
                        zoneBoundText(strip, strip.zone.low, units, locale),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("zone-low-$tag"),
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                if (!whr) {
                    Text(
                        zoneBoundText(strip, strip.zone.high, units, locale),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("zone-high-$tag"),
                    )
                }
            }
        }
        if (onClick != null) {
            Box(
                Modifier
                    .matchParentSize()
                    .minimumInteractiveComponentSize()
                    .clip(RowIndicationShape)
                    .clickable(
                        role = Role.Button,
                        onClickLabel = zoneClickLabel,
                        onClick = onClick,
                    )
                    .testTag("zone-strip-tap-$tag"),
            )
        }
    }
}

@Composable
private fun ZoneReadoutRow(
    valueText: String,
    statusText: String,
    accent: Color,
    tag: String,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        // The hero above already carries the metric at display scale; the index
        // readout is the second level, so it stays body-sized and on-surface instead
        // of competing with the hero.
        Text(
            valueText,
            style = FrankTextStyles.tabular(MaterialTheme.typography.bodyMedium),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .weight(1f)
                .testTag("zone-value-$tag"),
        )
        Text(
            statusText,
            style = MaterialTheme.typography.labelMedium,
            color = accent,
            modifier = Modifier.testTag("zone-status-$tag"),
        )
    }
}

@Composable
private fun zoneBoundText(
    strip: ZoneStrip,
    value: Double,
    units: DisplayUnits,
    locale: java.util.Locale,
): String = when (strip.readout) {
    ZoneReadout.BMI -> formatWeight(value, units.weight, locale, unitLabels())
    ZoneReadout.WHTR -> MeasurementFormat.format(
        MeasurementCatalog.spec(MetricKind.WAIST), value, units, locale, unitLabels(),
    )
    ZoneReadout.WHR -> MeasurementFormat.format(
        MeasurementCatalog.spec(MetricKind.HIP), value, units, locale, unitLabels(),
    )
    ZoneReadout.BODY_FAT -> MeasurementFormat.format(
        MeasurementCatalog.spec(MetricKind.BODY_FAT), value, units, locale, unitLabels(),
    )
    ZoneReadout.VISCERAL -> formatQuantity(value, locale, decimals = 0)
    ZoneReadout.SLEEP -> durationText(roundTo(value, 0).toLong())
}

/** Sleep bounds read in the unit labels from resources, matching the rest of the
 *  screen; [app.frank.nutrition.formatMinutes] stays the label provider both use. */
@Composable
private fun durationText(totalMinutes: Long): String =
    formatMinutes(totalMinutes, unitLabels())

private fun zoneRangeLabelRes(readout: ZoneReadout): Int = when (readout) {
    ZoneReadout.BMI -> R.string.zone_range_bmi
    ZoneReadout.WHTR -> R.string.zone_range_whtr
    ZoneReadout.WHR -> R.string.zone_range_whr
    ZoneReadout.BODY_FAT -> R.string.zone_range_body_fat
    ZoneReadout.VISCERAL -> R.string.zone_range_visceral
    ZoneReadout.SLEEP -> R.string.zone_range_sleep
}

@Composable
private fun zoneValueText(strip: ZoneStrip, units: DisplayUnits): String = when (strip.readout) {
    // A missing index is not a zero: the placeholder says the readout has no
    // value instead of printing a concrete index the user never measured.
    ZoneReadout.BMI -> strip.indexValue?.let {
        stringResource(R.string.zone_bmi_value, formatQuantity(it, uiLocale(), decimals = 1))
    } ?: stringResource(R.string.nutrition_no_value)

    ZoneReadout.WHTR -> strip.indexValue?.let {
        stringResource(R.string.zone_whtr_value, formatQuantity(it, uiLocale(), decimals = 2))
    } ?: stringResource(R.string.nutrition_no_value)

    ZoneReadout.WHR -> strip.indexValue?.let {
        stringResource(R.string.zone_whr_value, formatQuantity(it, uiLocale(), decimals = 2))
    } ?: stringResource(R.string.nutrition_no_value)

    // The app-language readout with the unit labels from resources, like every
    // other body-fat surface: the machine overload would print ASCII decimals and
    // English labels.
    ZoneReadout.BODY_FAT -> MeasurementFormat.format(
        MeasurementCatalog.spec(MetricKind.BODY_FAT),
        strip.current,
        units,
        uiLocale(),
        unitLabels(),
    )

    ZoneReadout.VISCERAL -> stringResource(
        R.string.zone_visceral_value,
        formatQuantity(strip.current, uiLocale(), decimals = 0)
    )

    // The hero above already carries tonight's duration; the readout line is
    // where the fixed 7–9 h band is stated, so the range is visible without
    // opening the sheet (DESIGN.md §5.6 — the strip panel explains itself).
    ZoneReadout.SLEEP -> stringResource(R.string.zone_sleep_value)
}

@Composable
private fun zoneStatusText(strip: ZoneStrip): String = when (strip.readout) {
    ZoneReadout.BMI -> when (strip.status) {
        ZoneStatus.BELOW -> stringResource(R.string.weight_stats_bmi_under)
        ZoneStatus.IN -> stringResource(R.string.weight_stats_bmi_normal)
        else -> stringResource(R.string.weight_stats_bmi_over)
    }

    ZoneReadout.WHTR -> when (strip.status) {
        ZoneStatus.BELOW -> stringResource(R.string.zone_status_whtr_below)
        ZoneStatus.IN -> stringResource(R.string.zone_status_whtr_in)
        ZoneStatus.ABOVE -> stringResource(R.string.zone_status_whtr_above)
        ZoneStatus.FAR_ABOVE -> stringResource(R.string.zone_status_whtr_far_above)
    }

    ZoneReadout.WHR -> when (strip.status) {
        ZoneStatus.BELOW -> stringResource(R.string.zone_status_whr_below)
        ZoneStatus.IN -> stringResource(R.string.zone_status_whr_in)
        else -> stringResource(R.string.zone_status_whr_above)
    }

    ZoneReadout.BODY_FAT -> when (strip.fatBand) {
        BodyIndexes.FatBand.ESSENTIAL_FAT -> stringResource(R.string.fat_band_essential)
        BodyIndexes.FatBand.ATHLETES -> stringResource(R.string.fat_band_athletes)
        BodyIndexes.FatBand.FITNESS -> stringResource(R.string.fat_band_fitness)
        BodyIndexes.FatBand.ACCEPTABLE -> stringResource(R.string.fat_band_acceptable)
        BodyIndexes.FatBand.OBESITY -> stringResource(R.string.fat_band_obesity)
        null -> stringResource(R.string.zone_status_in)
    }

    ZoneReadout.VISCERAL -> when (strip.status) {
        ZoneStatus.IN -> stringResource(R.string.visceral_band_healthy)
        ZoneStatus.ABOVE -> stringResource(R.string.visceral_band_elevated)
        else -> stringResource(R.string.visceral_band_high)
    }

    ZoneReadout.SLEEP -> when (strip.status) {
        ZoneStatus.BELOW -> stringResource(R.string.zone_sleep_status_short)
        ZoneStatus.IN -> stringResource(R.string.zone_sleep_status_normal)
        else -> stringResource(R.string.zone_sleep_status_long)
    }
}

