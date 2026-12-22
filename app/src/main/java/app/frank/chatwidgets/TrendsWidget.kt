@file:OptIn(androidx.compose.foundation.style.ExperimentalFoundationStyleApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.frank.chatwidgets
import app.frank.nutrition.GoalLimit
import app.frank.nutrition.DailyValue

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import app.frank.R
import app.frank.settings.LocalDateFormat
import app.frank.ui.DailyAreaChart
import app.frank.ui.Dimens
import app.frank.ui.FlexibleSelector
import app.frank.ui.OneShotEntryPulse
import app.frank.ui.WidgetTokens
import app.frank.ui.FrankTextStyles
import app.frank.ui.rememberOneShotEntryPulse
import app.frank.ui.uiLocale
import app.frank.widgetpayload.TrendsDay
import app.frank.widgetpayload.TrendsPayload
import app.frank.widgetpayload.WIDGET_RANGES
import app.frank.widgetpayload.WeightDay
import app.frank.widgetpayload.WeightTrendsPayload
import app.frank.widgetpayload.WidgetTotals
import app.frank.widgetpayload.widgetRange
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import java.util.Locale
import kotlin.math.abs
import kotlin.math.round


/**
 * The card's range switch.
 *
 * The selector is a control bar of its own under the title, not a pill row
 * squeezed beside it. Sharing the title's row meant the two competed for one
 * text budget, and the title lost: at 320dp the selector pushed "Trends" and
 * "Weight" into their ellipsis while the selector itself stayed readable. On
 * its own row the switch spans the card, reads as the control it is, and the
 * title keeps the full width above it.
 */
@Composable
private fun WidgetToggleHeader(
    title: String,
    range: Int,
    onRange: (Int) -> Unit,
) {
    // The option labels only change with the configuration: stringResource keeps
    // them configuration-aware, and keying the remember on the resolved labels
    // builds the selector list once between configuration changes instead of on
    // every recomposition of this header.
    val labels = WIDGET_RANGES.map { stringResource(R.string.widget_range_days, it) }
    val options = remember(labels) {
        WIDGET_RANGES.zip(labels) { range, label -> range to label }.toImmutableList()
    }
    Column(Modifier.fillMaxWidth()) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(Dimens.space8))
        FlexibleSelector(
            // Bare numbers carried no unit; the label says days, the tag keeps the test
            // ids stable.
            options = options,
            selected = range,
            onSelect = { onRange(it) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}


@Composable
internal fun TrendsWidget(dataJson: String, nav: WidgetNav = WidgetNav.NoOp, live: LiveNutrition? = null) {
    val locale = uiLocale()
    val parsed = remember(dataJson) { parseWidgetPayload<TrendsPayload>(dataJson) }
    var range by remember(parsed) { mutableIntStateOf(widgetRange(parsed?.defaultRange)) }
    // Memoized on the store snapshot and range: live.trends() walks the meal/water
    // lists once per day in the window, and this scope re-runs on every streaming
    // token while the carrying message grows.
    val data = remember(parsed, live, range) {
        parsed?.let { base ->
            live?.let { base.copy(goals = it.goals, days = it.trends(range, trendsAnchor(base))) }
                ?: base
        }
    }
    val slice = remember(data, range) {
        data?.days?.sortedBy { it.date }?.takeLast(range) ?: emptyList()
    }
    val chart = remember(slice) { calorieChartData(slice) }
    // Ahead of the empty guard so an in-place empty -> data transition arms the
    // reveal; a widget first composed with data starts committed.
    val chartEntryPulse = rememberOneShotEntryPulse(chart != null)
    if (data == null || !trendsRangeHasNutrients(data.days)) {
        WidgetEmpty(
            "widget-trends",
            stringResource(R.string.widget_empty_trends),
            icon = ImageVector.vectorResource(R.drawable.trend_up)
        )
        return
    }
    val logged = remember(slice) { slice.count(::trendsDayHasData) }
    val goals = data.goals
    // Derived once per slice: each average walks the slice, and this scope re-runs
    // on every streaming token while the carrying message grows.
    val avgTotals = remember(slice) {
        WidgetTotals(
            calories = recordedAverage(slice) { it.calories },
            proteinG = recordedAverage(slice) { it.proteinG },
            carbsG = recordedAverage(slice) { it.carbsG },
            fatG = recordedAverage(slice) { it.fatG },
            fiberG = recordedAverage(slice) { it.fiberG },
            sugarG = recordedAverage(slice) { it.sugarG },
            caffeineMg = recordedAverage(slice) { it.caffeineMg },
            sodiumMg = recordedAverage(slice) { it.sodiumMg },
            waterMl = round(averageOrZero(slice) { (it.waterMl ?: 0).toDouble() }).toInt(),
        )
    }
    // The average-calorie value rides in the panel description only when calories
    // were recorded; another nutrient's presence must not fabricate 0 kcal.
    val avgCalorieBits = remember(avgTotals.calories, goals) {
        avgTotals.calories?.let {
            macroBits(it, goals?.calories, ceiling = goals?.isHardCeiling(GoalLimit.CALORIES) ?: false)
        }
    }
    // Calorie-only plot: days without a calorie record are gaps, not zeros,
    // and a single point is not a trend.
    val calorieRecords = remember(slice) { slice.mapNotNull { it.calories } }
    val chartDescription = calorieChartTrendDesc(
        pointCount = chart?.points?.size ?: range,
        first = calorieRecords.firstOrNull(),
        last = calorieRecords.lastOrNull(),
    ) ?: stringResource(R.string.widget_chart_calories_desc, range)

    WidgetPanel(
        "widget-trends",
        stringResource(R.string.widget_cd_trends) +
            (avgCalorieBits?.let { " · " + calorieRingDesc(it) }.orEmpty()),
        onClick = { nav.openAnalytics() },
        onClickLabel = stringResource(R.string.widget_open_analytics),
        mergeSemantics = false,
    ) {
        WidgetToggleHeader(
            stringResource(R.string.widget_trends_title),
            range,
            onRange = { range = it },
        )
        // The figures first, then the chart that puts them in context.
        WidgetCalorieBlock(
            vals = avgTotals,
            goals = goals,
            calLabel = stringResource(R.string.widget_cal_label_recorded_days, range),
        )
        WidgetChartHead(
            title = stringResource(R.string.widget_calories_per_day),
            meta = stringResource(R.string.widget_logged_of_days, logged, slice.size),
        )
        // One logged day is a single point, not a trend: the head's "N of M days
        // logged" already says why the chart is absent.
        chart?.let { chartData ->
            WidgetCalorieChart(
                points = chartData.points,
                contentDescription = chartDescription,
                tag = "widget-trends-daily",
                entryPulse = chartEntryPulse,
            )
        }
        WidgetMacroStrip(
            vals = avgTotals,
            goals = goals,
        )
    }
}


/** Real calorie records for zero-baseline columns. Epoch-day x values leave a
 *  gap for every missing day without inventing a zero-calorie record. */
internal data class CalorieChartData(
    val points: ImmutableList<DailyValue>,
)

/** The window end the live trends series anchors at: the payload's end_date, else
 *  the last calendar day it enumerates (the tools emit one entry per day in the
 *  requested window), else null for today. */
internal fun trendsAnchor(payload: TrendsPayload?): String? = payload?.let { base ->
    base.endDate ?: base.days.maxOfOrNull { it.date }
}

internal fun calorieChartData(days: List<TrendsDay>): CalorieChartData? =
    calorieChartValues(days.map { it.date to it.calories })

internal fun calorieChartValues(calories: List<Pair<String, Double?>>): CalorieChartData? {
    val points = calories.mapNotNull { (date, value) ->
        val day = parseIsoDay(date)?.toEpochDay()
        if (day != null && value != null) DailyValue(day, value) else null
    }.toImmutableList()
    return if (points.size < 2) null else CalorieChartData(points)
}


@Composable
internal fun WeightTrendsWidget(
    dataJson: String,
    nav: WidgetNav = WidgetNav.NoOp,
    live: LiveNutrition? = null,
) {
    val locale = uiLocale()
    val dateFormat = LocalDateFormat.current
    val parsed = remember(dataJson) { parseWidgetPayload<WeightTrendsPayload>(dataJson) }
    // Recompute the series/latest/target gap from the current store; the payload
    // snapshot stays the fallback (previews, tests, a store with no weigh-ins).
    val liveData = remember(
        parsed,
        live?.weights,
        live?.weightTargetG,
        live?.weightUnit,
        live?.weightPrecision,
    ) {
        parsed?.let { base -> live?.weightTrendsPayload(base) }
    }
    val data = liveData ?: parsed
    val unit =
        stringResource(if ((data?.unit ?: "kg") == "lb") R.string.unit_lb else R.string.unit_kg)
    val target = data?.target
    val precision = data?.precision
    var range by remember(parsed) { mutableIntStateOf(widgetRange(parsed?.defaultRange)) }
    val slice = remember(data, range) {
        data?.let { weightSlice(it.days, it.endDate, range) } ?: emptyList()
    }
    val chartEntryPulse = rememberOneShotEntryPulse(slice.size >= 2)
    if (data == null || data.days.isEmpty()) {
        WidgetEmpty(
            "widget-weight-trends",
            stringResource(R.string.widget_empty_weight),
            icon = ImageVector.vectorResource(R.drawable.trend_flat)
        )
        return
    }
    val sliceList = remember(slice) { slice.toImmutableList() }

    WidgetPanel(
        "widget-weight-trends",
        // The card contains its own range selector, so it does not merge semantics;
        // the latest value still rides on the card description for the collapsed read.
        stringResource(R.string.widget_cd_weight_trends) +
            if (slice.isEmpty()) {
                ""
            } else {
                " · " + stringResource(
                    R.string.widget_weight_value,
                    widgetWeight(slice.last().weight, precision, locale),
                    unit
                )
            },
        onClick = { nav.openMeasurements() },
        onClickLabel = stringResource(R.string.widget_open_weight),
        mergeSemantics = false,
    ) {
        WidgetToggleHeader(
            stringResource(R.string.weight_title),
            range,
            onRange = { range = it },
        )
        if (slice.isEmpty()) {
            // The notice is a block like any other: the section gap below the
            // switch, and the card's own inset under it. The 16dp band it used
            // to sit in pushed its text further from the card edge than the
            // card's own 24dp inset.
            Spacer(Modifier.height(Dimens.space8))
            Text(
                stringResource(R.string.widget_range_empty, range),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            return@WidgetPanel
        }
        WeightLatestBlock(
            sliceList,
            target,
            unit,
            precision,
            dateFormat,
            locale,
            entryPulse = chartEntryPulse,
        )
        WeightFooter(sliceList, dateFormat, locale)
    }
}

@Composable
private fun WeightLatestBlock(
    slice: ImmutableList<WeightDay>,
    target: Double?,
    unit: String,
    precision: Double?,
    dateFormat: String?,
    locale: Locale,
    entryPulse: OneShotEntryPulse? = null,
) {
    val first = slice.first().weight
    val last = slice.last().weight
    val accent = MaterialTheme.colorScheme.secondary
    // Drift away from the target is `tertiary` (DESIGN.md §3.1): red marks exceeded
    // limits and errors only, never a weight moving the wrong way.
    val away = MaterialTheme.colorScheme.tertiary
    val dim = MaterialTheme.colorScheme.onSurfaceVariant

    Column {
        Text(
            stringResource(R.string.weight_latest),
            style = MaterialTheme.typography.labelSmall,
            color = dim,
        )
        Text(
            stringResource(
                R.string.widget_weight_value,
                widgetWeight(last, precision, locale),
                unit,
            ),
            style = FrankTextStyles.widgetValue(MaterialTheme.typography),
        )
        Spacer(Modifier.height(Dimens.space4))
        val deltaColor = if (slice.size >= 2 && target != null) {
            if (abs(last - target) < abs(first - target)) accent else away
        } else dim
        Text(
            if (slice.size >= 2) {
                stringResource(
                    R.string.widget_weight_since,
                    signedW1(last - first, precision, locale),
                    unit,
                    dayLabel(slice.first().date, dateFormat, locale),
                )
            } else {
                stringResource(R.string.widget_need_more_weighins)
            },
            style = FrankTextStyles.widgetMeta(MaterialTheme.typography),
            color = deltaColor,
        )
        Spacer(Modifier.height(Dimens.space8))
        // A single weigh-in draws a flat one-point line: the "need more weigh-ins"
        // note above already carries the message, so the chart waits for a second day.
        if (slice.size >= 2) {
            DailyAreaChart(
                values = slice.map { it.weight.toFloat() }.toImmutableList(),
                goal = target?.toFloat(),
                color = accent,
                height = WidgetTokens.ChartHeight,
                filled = false,
                showDots = slice.size <= 14,
                contentDescription = stringResource(
                    R.string.widget_chart_weight_desc,
                    dayLabel(slice.first().date, dateFormat, locale),
                    dayLabel(slice.last().date, dateFormat, locale),
                    widgetWeight(slice.last().weight, precision, locale),
                    unit,
                ),
                modifier = Modifier.fillMaxWidth(),
                entryPulse = entryPulse,
            )
        }
    }
}

@Composable
private fun WeightFooter(
    slice: ImmutableList<WeightDay>,
    dateFormat: String?,
    locale: Locale
) {
    val from = dayLabel(slice.first().date, dateFormat, locale)
    val to = dayLabel(slice.last().date, dateFormat, locale)
    val span = pluralStringResource(R.plurals.widget_weighins, slice.size, slice.size) + " · " +
        (if (from == to) from else stringResource(R.string.widget_date_span, from, to))
    // The weigh-in count and range only: the chart's goal line and the latest block
    // above already carry current vs target — a restated "target · to lose" column
    // was a second and third encoding of the same two numbers.
    // Two lines: the range carries full dates now, and at the narrow slot the line
    // sits exactly at the content width, so one line would clip at a larger font
    // scale or in a locale with a longer short date.
    Text(
        span,
        style = FrankTextStyles.widgetMeta(MaterialTheme.typography),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = Dimens.space8),
    )
}
