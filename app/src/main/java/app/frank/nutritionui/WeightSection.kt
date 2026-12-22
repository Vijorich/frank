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
import app.frank.nutrition.WeightEntry
import app.frank.nutrition.WeightStats
import app.frank.nutrition.ZoneStrip
import app.frank.nutrition.dailyAveragesOf
import app.frank.nutrition.formatQuantity
import app.frank.nutrition.formatWeight
import app.frank.nutrition.fromGrams
import app.frank.nutrition.unitLabels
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
    DataPanel(modifier) {
        if (chart != null) {
            chart()
            if (strip != null) Spacer(Modifier.height(Dimens.space16))
        }
        strip?.let { ZoneStripRow(it, units = units, tag = tag, onClick = onZoneTap) }
    }
}

/** One recorded entry is not a trend: the chart waits for a second data point,
 * and this note says why the panel is missing. */
@Composable
internal fun ChartNeedsMoreHint(modifier: Modifier = Modifier) {
    CalloutInline(
        message = stringResource(R.string.chart_need_more_entries),
        modifier = modifier.padding(horizontal = Dimens.space16),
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
    val labels = unitLabels()
    fun fmtWeight(g: Double): String = formatWeight(g, unit, locale, labels, weightPrecision)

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
        stats.medianGrams?.let {
            add(
                StatsTileSpec(
                    "median",
                    stringResource(R.string.weight_stats_median),
                    fmtWeight(it)
                )
            )
        }
        stats.avg14Grams?.let {
            add(
                StatsTileSpec(
                    "avg_14",
                    stringResource(R.string.weight_stats_avg_14),
                    fmtWeight(it)
                )
            )
        }
        stats.avg30Grams?.let {
            add(
                StatsTileSpec(
                    "avg_30",
                    stringResource(R.string.weight_stats_avg_30),
                    fmtWeight(it)
                )
            )
        }
        stats.min?.let {
            add(
                StatsTileSpec(
                    "min",
                    stringResource(R.string.weight_stats_min),
                    fmtWeight(it.value),
                    formatEpochDay(it.day, dateFormat, locale)
                )
            )
        }
        stats.max?.let {
            add(
                StatsTileSpec(
                    "max",
                    stringResource(R.string.weight_stats_max),
                    fmtWeight(it.value),
                    formatEpochDay(it.day, dateFormat, locale)
                )
            )
        }
        stats.forecastTodayGrams?.let {
            add(
                StatsTileSpec(
                    "forecast_today",
                    stringResource(R.string.weight_stats_forecast_today),
                    fmtWeight(it)
                )
            )
        }
        stats.forecastWeekGrams?.let {
            add(
                StatsTileSpec(
                    "forecast_week",
                    stringResource(R.string.weight_stats_forecast_week),
                    fmtWeight(it)
                )
            )
        }
        stats.forecastMonthGrams?.let {
            add(
                StatsTileSpec(
                    "forecast_month",
                    stringResource(R.string.weight_stats_forecast_month),
                    fmtWeight(it)
                )
            )
        }
        stats.weeksToTarget?.let { weeks ->
            stats.remainingToTargetGrams?.let { remaining ->
                add(
                    StatsTileSpec(
                        "left_to_target",
                        stringResource(R.string.weight_stats_left_to_target),
                        if (weeks == 0 || remaining == 0.0) {
                            stringResource(R.string.weight_stats_at_target)
                        } else {
                            fmtWeight(remaining)
                        },
                        if (weeks > 0) {
                            pluralStringResource(R.plurals.weight_stats_weeks, weeks, weeks)
                        } else {
                            null
                        },
                    ),
                )
            }
        }
        val kcal = stats.kcalPerDay
        if (stats.paceGramsWeek != null && kcal != null && kcal != 0) {
            add(
                StatsTileSpec(
                    "pace",
                    stringResource(R.string.weight_stats_pace),
                    stringResource(
                        R.string.weight_stats_per_week,
                        formatSignedWeight(stats.paceGramsWeek, unit, locale)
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
        add(
            StatsTileSpec(
                "streak",
                stringResource(R.string.weight_stats_streak),
                pluralStringResource(
                    R.plurals.stats_days,
                    stats.currentStreak,
                    stats.currentStreak
                ),
                pluralStringResource(
                    R.plurals.stats_streak_best,
                    stats.bestStreak,
                    stats.bestStreak
                ),
            ),
        )
    }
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
    var expanded by rememberSaveable(tag) { mutableStateOf(false) }
    DataPanel {
        // The block's 8dp cadence is spelled out per pair instead of a spacedBy:
        // the expander's disclosure stays a composed child while it collapses,
        // and a parent-arranged gap would survive the whole animation and snap
        // only at disposal (phantom padding, DESIGN.md §3.5 "Disclosures"). The
        // button↔rows gap rides inside the disclosure's clipped bounds.
        Column(Modifier.fillMaxWidth()) {
            SectionTitle(title)
            if (tiles.isEmpty()) return@Column
            Spacer(Modifier.height(Dimens.space8))
            StatsTileRows(tiles.take(StatsPrimaryTiles))
            val extra = tiles.drop(StatsPrimaryTiles)
            if (extra.isNotEmpty()) {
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
