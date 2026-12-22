@file:OptIn(androidx.compose.foundation.style.ExperimentalFoundationStyleApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.frank.chatwidgets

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
import app.frank.ui.WavyTrack
import app.frank.ui.nutritionSeries
import app.frank.ui.uiLocale
import app.frank.widgetpayload.WidgetGoals
import app.frank.widgetpayload.WidgetTotals


@Composable
internal fun WidgetWaterRow(vals: WidgetTotals?, goals: WidgetGoals?) {
    val goalMl = goals?.waterMl
    val loggedMl = vals?.waterMl ?: 0
    val series = nutritionSeries()
    val locale = uiLocale()
    if (loggedMl <= 0 && goalMl == null) return
    if (loggedMl <= 0) {
        // Water is a core daily action: with a goal set the row stays visible as a
        // goal-only line (no track), exactly like the sibling limit grid — never a
        // consumed zero and never a silently missing row.
        Column {
            Spacer(Modifier.height(Dimens.space8))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.nutrition_water),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(Dimens.space8))
                Text(
                    stringResource(
                        R.string.widget_water_goal_only,
                        w1(goalMl!! / 1000.0, locale),
                    ),
                    style = FrankTextStyles.widgetValue(MaterialTheme.typography),
                )
            }
        }
        return
    }
    val goalValue = goalMl?.toDouble()
    val water = macroBits(loggedMl.toDouble(), goalValue, ceiling = false)
    Column {
        Spacer(Modifier.height(Dimens.space8))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.nutrition_water),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(Dimens.space8))
            if (goalValue != null) {
                WavyTrack(
                    targetProgress = water.frac,
                    color = series.water,
                    isOver = false,
                    // The wavy bar keeps the M3 expressive wave's own height
                    // (10dp: a 4dp stroke, a 4dp stop dot and a 4dp track gap).
                    // Squeezing it into the flat tracks' 6dp would clip the stop
                    // dot, so the two bar families stay apart on purpose.
                    modifier = Modifier.weight(1f),
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            Spacer(Modifier.width(Dimens.space8))
            val valueText = w1(water.value / 1000, locale)
            if (goalValue != null) {
                val goalText = stringResource(
                    R.string.widget_water_logged_l,
                    w1(goalValue / 1000, locale),
                )
                val description = widgetValueOfGoalDescription(valueText, goalText)
                Text(
                    text = widgetValueWithSecondary(valueText, goalText),
                    style = FrankTextStyles.widgetValue(MaterialTheme.typography),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (description != null) {
                        Modifier.semantics { contentDescription = description }
                    } else {
                        Modifier
                    },
                )
            } else {
                Text(
                    stringResource(R.string.widget_water_logged_l, valueText),
                    style = FrankTextStyles.widgetValue(MaterialTheme.typography),
                )
            }
        }
    }
}
