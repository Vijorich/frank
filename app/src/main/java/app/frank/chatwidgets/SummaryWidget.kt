@file:OptIn(androidx.compose.foundation.style.ExperimentalFoundationStyleApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.frank.chatwidgets

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.frank.R
import app.frank.settings.LocalDateFormat
import app.frank.ui.rememberOneShotEntryPulse
import app.frank.ui.uiLocale
import app.frank.widgetpayload.SummaryPayload
import kotlinx.collections.immutable.toImmutableList


@Composable
internal fun SummaryWidget(
    dataJson: String,
    nav: WidgetNav = WidgetNav.NoOp,
    live: LiveNutrition? = null,
) {
    val locale = uiLocale()
    val dateFormat = LocalDateFormat.current
    val parsed = remember(dataJson) { parseWidgetPayload<SummaryPayload>(dataJson) }
    // Memoized on the store snapshot: live.summary() walks the meal/water lists
    // once per day in the window, and this scope re-runs per streaming token.
    val data = remember(parsed, live) {
        parsed?.let { base ->
            val start = base.startDate
            val end = base.endDate
            if (live != null && start != null && end != null) {
                live.summary(start, end, base.daysInRange)
            } else {
                base
            }
        }
    }
    // Keep the days/chart and the one-shot entry pulse ahead of the empty guard:
    // a widget that transitions from empty to data in place then arms the reveal;
    // one that first composes with data stays committed.
    val days = remember(data) { data?.days?.sortedBy { it.date } ?: emptyList() }
    val chart = remember(days) { calorieChartValues(days.map { it.date to it.calories }) }
    val chartEntryPulse = rememberOneShotEntryPulse(chart != null)
    if (data == null || data.days.isEmpty()) {
        WidgetEmpty("widget-summary", stringResource(R.string.widget_empty_summary))
        return
    }
    val multi = days.size > 1
    val calLabel = stringResource(
        if (multi) R.string.widget_cal_label_logged else R.string.widget_cal_label_total,
    )
    val meta = if (multi) {
        val range = summaryRangeLabel(data.startDate, data.endDate, dateFormat, locale)
        "$range · " + loggedDaysCaption(data.loggedDays, data.daysInRange)
    } else {
        dayLabel(days.first().date, dateFormat, locale)
    }
    val calorieRecords = remember(days) { days.mapNotNull { it.calories }.toImmutableList() }
    val chartDescription = calorieChartTrendDesc(
        pointCount = chart?.points?.size ?: days.size,
        first = calorieRecords.firstOrNull(),
        last = calorieRecords.lastOrNull(),
    ) ?: stringResource(R.string.widget_chart_calories_range)

    WidgetPanel(
        "widget-summary",
        // The merged card replaces child text; keep the range in the card
        // announcement. The window average rides once, in the calorie head below.
        listOfNotNull(
            stringResource(R.string.widget_cd_summary),
            meta,
        ).joinToString(" · "),
        // days cannot be empty here (the guard above returned) and date is
        // non-null; last() keeps that invariant visible.
        onClick = { nav.openDiary(days.last().date) },
        onClickLabel = stringResource(R.string.widget_open_diary),
    ) {
        WidgetHeader(
            stringResource(R.string.widget_summary_title),
            meta = meta,
        )
        // The figures first, then the chart that puts them in context.
        WidgetCalorieBlock(
            vals = data.averages,
            goals = data.goals,
            calLabel = calLabel,
        )
        chart?.let { chartData ->
            WidgetChartHead(
                title = stringResource(R.string.widget_calories_per_day),
            )
            WidgetCalorieChart(
                points = chartData.points,
                contentDescription = chartDescription,
                tag = "widget-summary-daily",
                entryPulse = chartEntryPulse,
            )
        }
        WidgetMacroStrip(
            vals = data.averages,
            goals = data.goals,
        )
    }
}

@Composable
private fun loggedDaysCaption(logged: Int, span: Int?): String =
    if (span != null && span > logged) {
        pluralStringResource(R.plurals.widget_days_logged_of, logged, logged, span)
    } else {
        pluralStringResource(R.plurals.widget_days_logged, logged, logged)
    }
