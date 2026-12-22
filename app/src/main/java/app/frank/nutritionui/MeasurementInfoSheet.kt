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
import androidx.compose.ui.res.stringResource
import app.frank.R
import app.frank.nutrition.DisplayUnits
import app.frank.nutrition.MeasurementCatalog
import app.frank.nutrition.MeasurementFormat
import app.frank.nutrition.MetricKind
import app.frank.nutrition.MetricSpec
import app.frank.nutrition.ZoneStrip
import app.frank.nutrition.formatLocalized
import app.frank.nutrition.fromGrams
import app.frank.nutrition.unitLabels
import app.frank.nutrition.weightUnitLabel
import app.frank.ui.AppAdaptiveSheet
import app.frank.ui.Dimens
import app.frank.ui.heading
import app.frank.ui.uiLocale

@Composable
internal fun MeasurementInfoSheet(
    kind: MetricKind,
    spec: MetricSpec,
    strip: ZoneStrip?,
    units: DisplayUnits,
    onDismiss: () -> Unit,
) {
    AppAdaptiveSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .testTag("metric-info-sheet-$kind"),
            verticalArrangement = Arrangement.spacedBy(Dimens.space8),
        ) {
            Text(
                stringResource(spec.labelRes),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .padding(horizontal = Dimens.space24)
                    .heading(),
            )

            InfoSection(R.string.info_section_what, stringResource(spec.infoWhatRes))

            spec.infoNormRes?.let { normRes ->
                strip?.let {
                    InfoSection(
                        R.string.info_section_norm,
                        stringResource(normRes, normValue(kind, it, units)),
                    )
                }
            }

            InfoSection(R.string.info_section_high, stringResource(spec.infoHighRes))
            InfoSection(R.string.info_section_low, stringResource(spec.infoLowRes))

            InfoSheetFooter(stringResource(spec.infoSourceRes))
        }
    }
}

@Composable
internal fun InfoSheetFooter(source: String) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.space8)) {
        Text(
            stringResource(R.string.info_source_format, source),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = Dimens.space24),
        )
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

@Composable
private fun normValue(kind: MetricKind, strip: ZoneStrip, units: DisplayUnits): String = run {
    val locale = uiLocale()
    val labels = unitLabels()
    when (kind) {
        MetricKind.WEIGHT -> {
            val low = formatLocalized(fromGrams(strip.zone.low, units.weight), locale)
            val high = formatLocalized(fromGrams(strip.zone.high, units.weight), locale)
            stringResource(
                R.string.measurement_weight_range,
                low,
                high,
                weightUnitLabel(units.weight, labels)
            )
        }

        MetricKind.WAIST -> MeasurementFormat.format(
            MeasurementCatalog.spec(MetricKind.WAIST),
            strip.zone.high,
            units,
            locale,
            labels,
        )

        MetricKind.HIP -> MeasurementFormat.format(
            MeasurementCatalog.spec(MetricKind.HIP),
            strip.zone.low,
            units,
            locale,
            labels,
        )

        MetricKind.BODY_FAT -> MeasurementFormat.format(
            MeasurementCatalog.spec(MetricKind.BODY_FAT),
            strip.zone.high,
            units,
            locale,
            labels,
        )

        else -> ""
    }
}

@Composable
private fun InfoSection(titleRes: Int, body: String) {
    Column(Modifier.padding(horizontal = Dimens.space24)) {
        Text(
            stringResource(titleRes),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.heading(),
        )
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
