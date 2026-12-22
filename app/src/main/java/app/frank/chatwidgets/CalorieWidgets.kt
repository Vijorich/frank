@file:OptIn(androidx.compose.foundation.style.ExperimentalFoundationStyleApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.frank.chatwidgets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import app.frank.R
import app.frank.ui.Dimens
import app.frank.ui.FrankTextStyles
import app.frank.ui.nutritionSeries
import app.frank.ui.trendDirectionRes
import app.frank.ui.uiLocale


@Composable
internal fun WidgetCalorieHead(label: String, bits: MacroBits) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        WidgetRing(
            progress = bits.frac,
            color = nutritionSeries().calories,
            isOver = bits.over,
            contentDescription = calorieRingDesc(bits),
        )
        Spacer(Modifier.width(Dimens.space8))
        Column(Modifier.weight(1f)) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // The label and the value are two lines of one figure, so they take
            // the line gap (4dp), not the 8dp that separates two blocks — the
            // same distance the tiles put between their label and their value.
            Spacer(Modifier.height(Dimens.space4))
            CalorieValueText(bits)
        }
    }
}

@Composable
internal fun WidgetCalorieColumn(label: String, bits: MacroBits, modifier: Modifier = Modifier) {
    Column(
        modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Dimens.space4),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        WidgetRing(
            progress = bits.frac,
            color = nutritionSeries().calories,
            isOver = bits.over,
            contentDescription = calorieRingDesc(bits),
        )
        CalorieValueText(bits)
    }
}

/**
 * The value-vs-goal line: the only place the calorie numbers are drawn.
 *
 * The ring beside it carries the stroke alone, so this line is the card's
 * single statement of how much has been eaten and how much was planned.
 */
@Composable
private fun CalorieValueText(bits: MacroBits) {
    val locale = uiLocale()
    val value = fmtInt(bits.value, locale)
    val goal = if (bits.pct != null) fmtInt(bits.target ?: 0.0, locale) else null
    val description = widgetValueOfGoalDescription(value, goal)
    Text(
        text = widgetValueWithSecondary(value, goal),
        style = FrankTextStyles.widgetValue(MaterialTheme.typography),
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = if (description != null) {
            Modifier.semantics { contentDescription = description }
        } else {
            Modifier
        },
    )
}

/** Shared calorie-chart TalkBack description for the summary and trends cards:
 *  trend wording when the window carries at least two records, null otherwise so
 *  the caller substitutes its range-only fallback. The latest figure is spoken in
 *  the card's grouped form, exactly as the visible line prints it. */
@Composable
internal fun calorieChartTrendDesc(pointCount: Int, first: Double?, last: Double?): String? =
    if (first != null && last != null) {
        val locale = uiLocale()
        stringResource(
            R.string.widget_chart_calories_desc_trend,
            pointCount,
            stringResource(trendDirectionRes(first, last, 25.0)),
            fmtInt(last, locale),
        )
    } else {
        null
    }

/** Ring summary also folded into the enclosing [WidgetPanel] descriptions: the
 *  panel's mergeDescendants drops child contentDescriptions, so this value only
 *  reaches TalkBack through the panel's own description string. */
@Composable
internal fun calorieRingDesc(bits: MacroBits): String = uiLocale().let { locale ->
    val goal = bits.target
    val base = if (goal != null && goal > 0) {
        stringResource(
            R.string.widget_ring_calories_desc,
            fmtInt(bits.value, locale),
            fmtInt(goal, locale)
        )
    } else {
        // The same grouped figure the visible line prints, in a %1$s resource.
        stringResource(R.string.value_kcal, fmtInt(bits.value, locale))
    }
    // An exceeded calorie ceiling flips the ring to error (DESIGN.md §3.1); the
    // spoken description carries the state so colour is never the only signal.
    if (bits.over) base + ". " + stringResource(R.string.cd_state_over_goal) else base
}
