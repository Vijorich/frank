package app.frank.nutritionui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp
import app.frank.R
import app.frank.nutrition.DisplayUnits
import app.frank.nutrition.GRAMS_PER_KG
import app.frank.nutrition.GRAMS_PER_LB
import app.frank.nutrition.WeightEntry
import app.frank.nutrition.WeightStats
import app.frank.nutrition.ZoneStrip
import app.frank.nutrition.dailyAveragesOf
import app.frank.nutrition.formatQuantity
import app.frank.nutrition.formatWeight
import app.frank.nutrition.fromGrams
import app.frank.nutrition.unitLabels
import app.frank.nutrition.weightRulerStep
import app.frank.nutrition.weightUnitLabel
import app.frank.ui.AppFilledTonalButton
import app.frank.ui.CalloutInline
import app.frank.ui.DataPanel
import app.frank.ui.Dimens
import app.frank.ui.FrankTextStyles
import app.frank.ui.LocalWidthClass
import app.frank.ui.VerticalDisclosure
import app.frank.ui.WidthClass
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import java.text.DecimalFormat
import java.text.NumberFormat
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs

/** Single fallback weight unit for screens whose settings state hasn't loaded yet. */
internal const val DEFAULT_WEIGHT_UNIT = "kg"

internal fun dailyWeightAverages(
    entries: List<WeightEntry>,
    startDate: String,
    endDate: String,
    zone: ZoneId,
): List<Pair<String, Double>> =
    dailyAveragesOf(entries, { it.loggedAtIso }, { it.weightG }, zone, range = startDate..endDate)

@Composable
internal fun formatSignedWeight(grams: Double, unit: String, locale: Locale): String {
    val labels = unitLabels()
    // The sign comes from the rounded display value, not the raw grams: a delta
    // under the display step prints an unsigned "0.0 kg", never "−0.0 kg".
    val change = fromGrams(grams, unit)
    // U+2212, the typographic minus the widget cards use: the delta reads as one
    // sign across the UI. Machine-facing text keeps ASCII.
    val sign = if (change > 0.0) "+" else if (change < 0.0) "\u2212" else ""
    // This formats every visible history row: one formatter per locale, not one
    // per call.
    val signed = remember(locale) { signedValueFormat(locale) }
    return stringResource(
        R.string.nutrition_signed_value,
        sign,
        signed.format(abs(change)),
        weightUnitLabel(unit, labels),
    )
}

private fun signedValueFormat(locale: Locale): DecimalFormat =
    (NumberFormat.getInstance(locale) as DecimalFormat).apply {
        // The tiles beside a delta print ungrouped weights; a signed delta must
        // read the same way (no "1,000.0" next to "1000.0").
        isGroupingUsed = false
        minimumFractionDigits = 1
        maximumFractionDigits = 2
    }

@Composable
internal fun MetricHero(
    value: String?,
    date: String?,
    secondary: ImmutableList<Pair<String, String>>,
    modifier: Modifier = Modifier,
    targetText: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    valueTag: String? = null,
    dateTag: String? = null,
    padded: Boolean = true,
) {
    if (value == null && secondary.isEmpty() && targetText == null) return
    Column(
        modifier
            .fillMaxWidth()
            .padding(
                horizontal = if (padded) Dimens.space16 else 0.dp,
                vertical = Dimens.space12,
            ),
        verticalArrangement = Arrangement.spacedBy(Dimens.space8),
    ) {
        if (value != null) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        value,
                        style = FrankTextStyles.measurementValue(MaterialTheme.typography),
                        modifier = valueTag?.let { Modifier.testTag(it) } ?: Modifier,
                    )
                    if (date != null) {
                        Text(
                            date,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = dateTag?.let { Modifier.testTag(it) } ?: Modifier,
                        )
                    }
                }
                trailing?.invoke()
            }
        }
        if (secondary.isNotEmpty()) {
            if (LocalWidthClass.current == WidthClass.COMPACT) {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.space8)) {
                    secondary.forEach { (label, v) -> SummaryValue(label, v) }
                }
            } else {
                Row(Modifier.fillMaxWidth()) {
                    secondary.forEach { (label, v) -> SummaryValue(label, v, Modifier.weight(1f)) }
                }
            }
        }
        if (targetText != null) {
            Text(
                targetText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun SummaryValue(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            value,
            style = FrankTextStyles.rowValue(MaterialTheme.typography),
        )
    }
}

@Composable
internal fun ChartZonePanel(
    strip: ZoneStrip?,
    tag: String,
    units: DisplayUnits,
    onZoneTap: () -> Unit,
    modifier: Modifier = Modifier,
    chart: (@Composable () -> Unit)? = null,
) {
    if (chart == null && strip == null) return
    DataPanel(modifier.testTag("zone-panel-$tag")) {
        // The chart slot owns its trailing gap before the strip: it can animate
        // out (weight two records → one), and a spacer here would remain alone
        // above the strip once the slot is empty.
        chart?.invoke()
        strip?.let { ZoneStripRow(it, units = units, tag = tag, onClick = onZoneTap) }
    }
}

/** One recorded entry is not a trend: the chart waits for a second data point,
 * and this note says why the panel is missing. */
@Composable
internal fun ChartNeedsMoreHint(modifier: Modifier = Modifier) {
    CalloutInline(
        message = stringResource(R.string.chart_need_more_entries),
        modifier = modifier
            .testTag("chart-needs-more-hint")
            .padding(horizontal = Dimens.space16),
    )
}

internal class StatsTileSpec(
    val key: String,
    val label: String,
    val value: String,
    val caption: String? = null,
)

@Composable
internal fun StatsBlock(
    stats: WeightStats.Summary,
    unit: String,
    dateFormat: String?,
    locale: Locale,
    weightPrecision: Double? = null,
) {
    // Statistics compare logged days: a single weigh-in has nothing to compare,
    // so the panel waits for a second day instead of restating the hero value.
    if (stats.loggedDays < 2) return
    val labels = unitLabels()
    fun fmtWeight(g: Double): String = formatWeight(g, unit, locale, labels, weightPrecision)

    // One display step in grams: a forecast or pace smaller than the precision
    // the user reads would round to the value already displayed.
    val stepGrams = weightRulerStep(weightPrecision) *
        if (unit == "kg") GRAMS_PER_KG else GRAMS_PER_LB
    val latestText = stats.latestGrams?.let { fmtWeight(it) }
    val avg14Text = stats.avg14Grams?.let { fmtWeight(it) }
    val avg30Text = stats.avg30Grams?.let { fmtWeight(it) }
        ?.takeIf { it != avg14Text }
    val slopePerDay = stats.trendSlopeGramsPerDay
    val weekText = stats.forecastWeekGrams?.let { fmtWeight(it) }
        ?.takeIf {
            slopePerDay != null &&
                abs(slopePerDay) * 7.0 >= stepGrams &&
                it != latestText
        }
    val monthText = stats.forecastMonthGrams?.let { fmtWeight(it) }
        ?.takeIf {
            slopePerDay != null &&
                abs(slopePerDay) * 30.0 >= stepGrams &&
                it != latestText && it != weekText
        }
    val paceGrams = stats.paceGramsWeek?.takeIf { abs(it) >= stepGrams }
    // Two days whose values round to the same printed weight are not a range:
    // compare the formatted text so Min and Max can never show the same number.
    val lowPoint = stats.min
    val highPoint = stats.max
    val lowText = lowPoint?.let { fmtWeight(it.value) }
    val highText = highPoint?.let { fmtWeight(it.value) }

    val tiles = buildList {
        stats.deltaWeekGrams?.let {
            add(
                StatsTileSpec(
                    "delta_week",
                    stringResource(R.string.weight_stats_delta_week),
                    formatSignedWeight(it, unit, locale)
                )
            )
        }
        stats.deltaMonthGrams?.let {
            add(
                StatsTileSpec(
                    "delta_month",
                    stringResource(R.string.weight_stats_delta_month),
                    formatSignedWeight(it, unit, locale)
                )
            )
        }
        stats.deltaYearGrams?.let {
            add(
                StatsTileSpec(
                    "delta_year",
                    stringResource(R.string.weight_stats_delta_year),
                    formatSignedWeight(it, unit, locale)
                )
            )
        }
        // Goal progress first: the gap to the target is the decision the user
        // opens Statistics for; the ETA follows the last recorded trend from the
        // same latest-reading gap, so the value and caption cannot disagree.
        stats.remainingToTargetGrams?.let { remaining ->
            val weeks = stats.weeksToTarget
            add(
                StatsTileSpec(
                    "left_to_target",
                    stringResource(R.string.weight_stats_left_to_target),
                    if (remaining == 0.0) {
                        stringResource(R.string.weight_stats_at_target)
                    } else {
                        fmtWeight(remaining)
                    },
                    if (weeks != null && weeks > 0) {
                        pluralStringResource(R.plurals.weight_stats_weeks, weeks, weeks)
                    } else {
                        null
                    },
                ),
            )
        }
        val kcal = stats.kcalPerDay
        if (paceGrams != null && kcal != null && kcal != 0) {
            add(
                StatsTileSpec(
                    "pace",
                    stringResource(R.string.weight_stats_pace),
                    stringResource(
                        R.string.weight_stats_per_week,
                        formatSignedWeight(paceGrams, unit, locale)
                    ),
                ),
            )
            // The calorie equivalent is a signed figure like the pace above it, so
            // it carries the same typographic minus and the app locale's digits.
            val kcalText = formatQuantity(abs(kcal.toDouble()), locale, decimals = 0)
            val kcalSigned = if (kcal < 0) "\u2212$kcalText" else kcalText
            add(
                StatsTileSpec(
                    "calorie",
                    stringResource(R.string.weight_stats_calorie),
                    stringResource(R.string.weight_stats_kcal_per_day, kcalSigned),
                ),
            )
        }
        stats.medianGrams?.let {
            add(
                StatsTileSpec(
                    "median",
                    stringResource(R.string.weight_stats_median),
                    fmtWeight(it)
                )
            )
        }
        avg14Text?.let {
            add(
                StatsTileSpec(
                    "avg_14",
                    stringResource(R.string.weight_stats_avg_14),
                    it
                )
            )
        }
        avg30Text?.let {
            add(
                StatsTileSpec(
                    "avg_30",
                    stringResource(R.string.weight_stats_avg_30),
                    it
                )
            )
        }
        if (lowPoint != null && highPoint != null &&
            lowText != null && highText != null && lowText != highText
        ) {
            add(
                StatsTileSpec(
                    "min",
                    stringResource(R.string.weight_stats_min),
                    lowText,
                    formatEpochDay(lowPoint.day, dateFormat, locale)
                )
            )
            add(
                StatsTileSpec(
                    "max",
                    stringResource(R.string.weight_stats_max),
                    highText,
                    formatEpochDay(highPoint.day, dateFormat, locale)
                )
            )
        }
        weekText?.let {
            add(
                StatsTileSpec(
                    "forecast_week",
                    stringResource(R.string.weight_stats_forecast_week),
                    it
                )
            )
        }
        monthText?.let {
            add(
                StatsTileSpec(
                    "forecast_month",
                    stringResource(R.string.weight_stats_forecast_month),
                    it
                )
            )
        }
        val bestStreak = stats.bestStreak
        // A one-day streak in a 2-day-old history is not a series worth a tile.
        if (stats.currentStreak > 0 || bestStreak >= 2) {
            add(
                StatsTileSpec(
                    "streak",
                    stringResource(R.string.weight_stats_streak),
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
        title = stringResource(R.string.weight_stats_section),
        tag = "weight-stats",
    )
}

/** Tiles shown before the expander: the first [StatsPrimaryTiles] entries of a block's
 *  priority order carry the decision; the rest (forecasts, extremes, streaks) are one
 *  tap away instead of a wall of numbers. */
private const val StatsPrimaryTiles = 4

@Composable
internal fun StatsGrid(tiles: ImmutableList<StatsTileSpec>, title: String, tag: String) {
    if (tiles.isEmpty()) return
    var expanded by rememberSaveable(tag) { mutableStateOf(false) }
    val columns = if (LocalWidthClass.current == WidthClass.COMPACT) 2 else 3
    DataPanel(Modifier.testTag(tag)) {
        // The block's 8dp cadence is spelled out per pair instead of a spacedBy:
        // the expander's disclosure stays a composed child while it collapses,
        // and a parent-arranged gap would survive the whole animation and snap
        // only at disposal (phantom padding, DESIGN.md §3.5 "Disclosures"). The
        // button↔rows gap rides inside the disclosure's clipped bounds.
        Column(Modifier.fillMaxWidth()) {
            SectionTitle(title)
            Spacer(Modifier.height(Dimens.space8))
            // A folded tail that fits one row shows immediately: a "Show all"
            // tap to reveal a single row costs more than the row itself.
            if (tiles.size <= StatsPrimaryTiles + columns) {
                StatsTileRows(tiles)
            } else {
                StatsTileRows(tiles.take(StatsPrimaryTiles))
                val extra = tiles.drop(StatsPrimaryTiles)
                Spacer(Modifier.height(Dimens.space8))
                AppFilledTonalButton(
                    onClick = { expanded = !expanded },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("$tag-stats-toggle"),
                    leadingIcon = ImageVector.vectorResource(
                        if (expanded) R.drawable.keyboard_arrow_up else R.drawable.keyboard_arrow_down
                    ),
                ) {
                    Text(stringResource(if (expanded) R.string.action_show_less else R.string.action_show_all))
                }
                VerticalDisclosure(visible = expanded, leadingGap = Dimens.space8) {
                    StatsTileRows(extra)
                }
            }
        }
    }
}

@Composable
private fun StatsTileRows(tiles: List<StatsTileSpec>) {
    val columns = if (LocalWidthClass.current == WidthClass.COMPACT) 2 else 3
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.space8)) {
        tiles.chunked(columns).forEach { row ->
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Dimens.space8),
            ) {
                row.forEach { tile ->
                    StatsTile(tile, Modifier.weight(1f))
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
internal fun StatsTile(spec: StatsTileSpec, modifier: Modifier = Modifier) {
    Column(
        modifier
            .testTag("stats-tile-${spec.key}")
            .padding(Dimens.space8),
    ) {
        Text(
            spec.label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(Dimens.space4))
        Text(
            spec.value,
            style = FrankTextStyles.widgetValue(MaterialTheme.typography),
        )
        if (spec.caption != null) {
            Text(
                spec.caption,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
