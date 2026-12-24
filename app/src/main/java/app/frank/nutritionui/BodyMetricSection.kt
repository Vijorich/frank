package app.frank.nutritionui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import app.frank.R
import app.frank.health.Sex
import app.frank.nutrition.BodyIndexes
import app.frank.nutrition.CanonicalUnit
import app.frank.nutrition.DisplayUnits
import app.frank.nutrition.MeasurementCatalog
import app.frank.nutrition.MeasurementEntry
import app.frank.nutrition.MeasurementFormat
import app.frank.nutrition.MeasurementStats
import app.frank.nutrition.MetricKind
import app.frank.nutrition.MetricSpec
import app.frank.nutrition.UnitLabels
import app.frank.nutrition.ZoneStrip
import app.frank.nutrition.dailyAveragesOf
import app.frank.nutrition.parseInstantOrNull
import app.frank.nutrition.roundTo
import app.frank.nutrition.unitLabels
import app.frank.ui.AppIconButton
import app.frank.ui.AppValueDialog
import app.frank.ui.DateTimeFields
import app.frank.ui.Dimens
import app.frank.ui.RulerPicker
import app.frank.ui.snapToStep
import kotlinx.collections.immutable.toImmutableList
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.round


internal fun dailyMeasurementAverages(
    entries: List<MeasurementEntry>,
    startDate: String,
    endDate: String,
    zone: ZoneId,
): List<Pair<String, Double>> =
    dailyAveragesOf(entries, { it.loggedAtIso }, { it.value }, zone, range = startDate..endDate)

internal fun formatSignedMeasurement(
    spec: MetricSpec,
    canonical: Double,
    units: DisplayUnits,
    locale: java.util.Locale,
    labels: UnitLabels,
): String {
    // The sign follows the rounded display magnitude, so a change that rounds to
    // the display's own zero prints unsigned ("0 cm"), never "−0 cm". Minutes are
    // printed as a whole count (formatMinutes rounds), so their sign uses that
    // same grid rather than the one-decimal display value.
    val shownMagnitude = if (spec.unit == CanonicalUnit.MINUTES) {
        round(abs(canonical))
    } else {
        roundTo(
            MeasurementFormat.toDisplay(spec, abs(canonical), units),
            MeasurementFormat.places(spec, units),
        )
    }
    // U+2212, the typographic minus the widget cards use: one sign across the UI.
    val sign = when {
        shownMagnitude == 0.0 -> ""
        canonical > 0.0 -> "+"
        else -> "\u2212"
    }
    return sign + MeasurementFormat.format(spec, abs(canonical), units, locale, labels)
}


internal fun zoneStripFor(
    kind: MetricKind,
    spec: MetricSpec,
    heightCm: Double?,
    sex: Sex?,
    latestValue: Double?,
    recentValues: List<Double>,
    waistValue: Double?,
): ZoneStrip? = when (kind) {
    MetricKind.WAIST -> BodyIndexes.waistStrip(heightCm, latestValue, recentValues)
    MetricKind.HIP -> BodyIndexes.hipStrip(
        waistValue,
        sex,
        latestValue,
        recentValues,
        axisMaxMm = spec.maxValue
    )

    MetricKind.BODY_FAT -> BodyIndexes.bodyFatStrip(
        sex,
        latestValue,
        recentValues,
        axisMinPermille = spec.minValue
    )

    MetricKind.VISCERAL_LEVEL -> BodyIndexes.visceralStrip(latestValue, recentValues)

    MetricKind.SLEEP_MINUTES -> BodyIndexes.sleepStrip(latestValue)

    else -> null
}

@Composable
internal fun BodyMetricSummary(
    kind: MetricKind,
    latest: String?,
    date: String?,
    change: String?,
    average: String?,
    onInfo: (() -> Unit)? = null,
) {
    val secondary = buildList {
        change?.let { add(stringResource(R.string.measurement_change) to it) }
        average?.let { add(stringResource(R.string.measurement_average) to it) }
    }
    MetricHero(
        value = latest,
        date = date,
        secondary = secondary.toImmutableList(),
        trailing = onInfo?.let { handler ->
            {
                AppIconButton(
                    onClick = handler,
                    modifier = Modifier.testTag("metric-info-${kind.name}"),
                ) {
                    Icon(
                        ImageVector.vectorResource(R.drawable.info),
                        contentDescription = stringResource(R.string.metric_info_open)
                    )
                }
            }
        },
        valueTag = null,
        dateTag = null,
        modifier = Modifier.testTag("metric-summary-${kind.name}"),
    )
}

@Composable
internal fun BodyStatsBlock(
    spec: MetricSpec,
    stats: MeasurementStats.Summary,
    units: DisplayUnits,
    dateFormat: String?,
    locale: java.util.Locale,
) {
    // Statistics compare logged days: a single reading has nothing to compare.
    if (stats.loggedDays < 2) return
    val labels = unitLabels()
    fun fmt(canonical: Double): String =
        MeasurementFormat.format(spec, canonical, units, locale, labels)
    fun fmtSigned(canonical: Double): String =
        formatSignedMeasurement(spec, canonical, units, locale, labels)
    // Min and Max compare the formatted values: two readings that print the same
    // figure are not a visible range.
    val lowPoint = stats.min
    val highPoint = stats.max
    val lowText = lowPoint?.let { fmt(it.value) }
    val highText = highPoint?.let { fmt(it.value) }

    val tiles = buildList {
        stats.deltaWeek?.let {
            add(
                StatsTileSpec(
                    "delta_week",
                    stringResource(R.string.measurement_stats_delta_week),
                    fmtSigned(it)
                )
            )
        }
        stats.deltaMonth?.let {
            add(
                StatsTileSpec(
                    "delta_month",
                    stringResource(R.string.measurement_stats_delta_month),
                    fmtSigned(it)
                )
            )
        }
        stats.deltaYear?.let {
            add(
                StatsTileSpec(
                    "delta_year",
                    stringResource(R.string.measurement_stats_delta_year),
                    fmtSigned(it)
                )
            )
        }
        stats.median?.let {
            add(
                StatsTileSpec(
                    "median",
                    stringResource(R.string.measurement_stats_median),
                    fmt(it)
                )
            )
        }
        if (lowPoint != null && highPoint != null &&
            lowText != null && highText != null && lowText != highText
        ) {
            add(
                StatsTileSpec(
                    "min",
                    stringResource(R.string.measurement_stats_min),
                    lowText,
                    formatEpochDay(lowPoint.day, dateFormat, locale)
                )
            )
            add(
                StatsTileSpec(
                    "max",
                    stringResource(R.string.measurement_stats_max),
                    highText,
                    formatEpochDay(highPoint.day, dateFormat, locale)
                )
            )
        }
        val bestStreak = stats.bestStreak
        if (stats.currentStreak > 0 || bestStreak >= 2) {
            add(
                StatsTileSpec(
                    "streak",
                    stringResource(R.string.measurement_stats_streak),
                    pluralStringResource(
                        R.plurals.stats_days,
                        stats.currentStreak,
                        stats.currentStreak
                    ),
                    // The best run adds something only when it exceeds the current one.
                    if (bestStreak > stats.currentStreak) {
                        pluralStringResource(
                            R.plurals.stats_streak_best,
                            bestStreak,
                            bestStreak
                        )
                    } else {
                        null
                    },
                ),
            )
        }
    }
    if (tiles.isEmpty()) return
    Spacer(Modifier.height(Dimens.space16))
    StatsGrid(
        tiles = tiles.toImmutableList(),
        title = stringResource(R.string.measurement_stats_section),
        tag = "body-stats-${spec.kind.name}",
    )
}

@Composable
internal fun MeasurementEditDialog(
    kind: MetricKind,
    entry: MeasurementEntry?,
    initialCanonical: Double?,
    units: DisplayUnits,
    zone: ZoneId,
    dateFormat: String?,
    locale: java.util.Locale,
    onDismiss: () -> Unit,
    onSave: (canonical: Double, iso: String) -> Unit,
) {
    val spec = MeasurementCatalog.spec(kind)
    val step = MeasurementFormat.displayStep(spec, units)
    val minValue = MeasurementFormat.toDisplay(spec, spec.minValue, units)
    val maxValue = MeasurementFormat.toDisplay(spec, spec.maxValue, units)
    val fallbackCanonical = entry?.value
        ?: initialCanonical
        ?: ((spec.minValue + spec.maxValue) / 2.0)

    // Saveable drafts: a dialled ruler value or a typed time must survive rotation.
    var value by rememberSaveable {
        mutableStateOf(
            snapToStep(
                MeasurementFormat.toDisplay(spec, fallbackCanonical, units),
                step,
                minValue,
                maxValue,
            ),
        )
    }
    val initialLocal = entry?.let { parseInstantOrNull(it.loggedAtIso) }?.atZone(zone)
    val now = remember(zone) { LocalDateTime.now(zone) }
    var dateEpochDay by rememberSaveable {
        mutableStateOf((initialLocal?.toLocalDate() ?: now.toLocalDate()).toEpochDay())
    }
    var hour by rememberSaveable { mutableIntStateOf(initialLocal?.hour ?: now.hour) }
    var minute by rememberSaveable { mutableIntStateOf(initialLocal?.minute ?: now.minute) }
    val date = LocalDate.ofEpochDay(dateEpochDay)

    val title = if (entry == null) metricLabel(kind) else stringResource(R.string.measurement_edit)
    AppValueDialog(
        onDismissRequest = onDismiss,
        title = title,
        confirmLabel = stringResource(R.string.action_save),
        onConfirm = {
            val iso = LocalDateTime.of(date, LocalTime.of(hour, minute))
                .atZone(zone)
                .toInstant()
                .toString()
            onSave(MeasurementFormat.fromDisplay(spec, value, units), iso)
        },
    ) {
        DateTimeFields(
            date = date,
            hour = hour,
            minute = minute,
            onDateChange = { dateEpochDay = it.toEpochDay() },
            onTimeChange = { h, m ->
                hour = h
                minute = m
            },
            dateFormat = dateFormat,
            locale = locale,
            // Measurements are recorded when they happen: no future dates.
            maxDate = now.toLocalDate(),
        )
        Spacer(Modifier.height(Dimens.space8))
        RulerPicker(
            value = value,
            onValueChange = { value = it },
            step = step,
            minValue = minValue,
            maxValue = maxValue,
            tagPrefix = "measurement-ruler-${kind.name}",
            modifier = Modifier.fillMaxWidth(),
            contentDescription = metricLabel(kind),
        )
    }
}
