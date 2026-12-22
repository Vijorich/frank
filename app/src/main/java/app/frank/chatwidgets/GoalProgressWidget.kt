@file:OptIn(androidx.compose.foundation.style.ExperimentalFoundationStyleApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.frank.chatwidgets
import app.frank.nutrition.GoalLimit

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import app.frank.R
import app.frank.settings.LocalDateFormat
import app.frank.ui.Dimens
import app.frank.ui.FrankTextStyles
import app.frank.ui.uiLocale
import app.frank.widgetpayload.GoalProgressPayload
import app.frank.widgetpayload.WidgetWeight
import java.util.Locale
import kotlin.math.abs


@Composable
internal fun GoalProgressWidget(dataJson: String, nav: WidgetNav = WidgetNav.NoOp, live: LiveNutrition? = null) {
    val locale = uiLocale()
    val dateFormat = LocalDateFormat.current
    val today = widgetToday()
    val parsed = remember(dataJson) { parseWidgetPayload<GoalProgressPayload>(dataJson) }
    // Memoized on the store snapshot: live.day() walks the meal/water lists, and
    // this scope re-runs on every streaming token while the message grows.
    val data = remember(parsed, live, today) {
        parsed?.let { base -> live?.day(base.date ?: today)?.let(base::mergedWith) ?: base }
    }
    if (data == null) {
        WidgetEmpty("widget-goal-progress", stringResource(R.string.widget_empty_goal_progress))
        return
    }
    val dayName = dayLabel(data.date, dateFormat, locale).ifBlank { data.date.orEmpty() }
    // The row follows the live weigh-in/goal when the store has weight state; the
    // payload's snapshot stays the fallback.
    val weight = live?.takeIf { it.hasWeight }?.liveWeight(data.weight?.unit) ?: data.weight
    val nothingLogged = data.mealCount == 0 && data.waterEntries == 0 &&
        data.goals?.waterMl == null &&
        !(weight != null && (weight.current != null || weight.target != null))
    if (nothingLogged) {
        WidgetEmpty("widget-goal-progress", stringResource(R.string.widget_nothing_logged, dayName))
        return
    }
    // Empty ≠ Zero: no meals → no macro strip; a water-only day keeps the
    // water row and its honest meta line.
    val waterEntries = data.waterEntries
    val mealsMeta =
        pluralStringResource(R.plurals.widget_meals_meta, data.mealCount, data.mealCount)
    val watersMeta = pluralStringResource(R.plurals.widget_waters_meta, waterEntries, waterEntries)
    val sub = if (data.mealCount == 0 && waterEntries == 0) {
        stringResource(R.string.widget_nothing_logged, dayName)
    } else null

    // The calorie value rides in the panel description: the merged panel drops
    // the ring's own contentDescription (see WidgetPanel), so TalkBack only gets
    // the headline number through this string.
    val calorieBits = data.totals?.calories?.let {
        macroBits(it, data.goals?.calories, ceiling = data.goals?.isHardCeiling(GoalLimit.CALORIES) ?: false)
    }

    WidgetPanel(
        "widget-goal-progress",
        stringResource(R.string.widget_cd_goal_progress) +
            (calorieBits?.let { " · " + calorieRingDesc(it) }.orEmpty()),
        // Day-scoped nutrition payload (date, meals, water, macros; weight is
        // optional) — the diary day is the matching destination, like the sibling
        // day cards. Measurements would show nothing related when weight == null.
        onClick = { nav.openDiary(data.date) },
        onClickLabel = stringResource(R.string.widget_open_diary),
        mergeSemantics = false,
    ) {
        WidgetHeader(
            stringResource(R.string.widget_goal_progress_title),
            // The meta carries the day's own numbers ("10 Jul · 5 meals · 6
            // water entries") on its own line, where the whole card width is
            // its budget. When the card has nothing to report, the note below
            // already names the day: a second line counting zero meals and
            // zero water would only repeat it.
            meta = if (sub == null) {
                stringResource(R.string.widget_goal_meta, dayName, mealsMeta, watersMeta)
            } else {
                null
            },
            sub = sub,
        )
        // Empty ≠ Zero: no meals → no macro strip; a water-only day keeps the
        // water row and its honest meta line.
        if (data.mealCount > 0) {
            WidgetCalorieBlock(
                vals = data.totals,
                goals = data.goals,
                calLabel = stringResource(R.string.widget_cal_label_today),
            )
            WidgetMacroStrip(
                vals = data.totals,
                goals = data.goals,
            )
        } else {
            WidgetWaterRow(vals = data.totals, goals = data.goals)
        }
        if (weight != null) GoalProgressWeightRow(weight, dateFormat, locale)
    }
}

@Composable
private fun GoalProgressWeightRow(weight: WidgetWeight, dateFormat: String?, locale: Locale) {
    val unit =
        stringResource(if ((weight.unit ?: "kg") == "lb") R.string.unit_lb else R.string.unit_kg)
    val precision = weight.precision
    val current = weight.current
    val target = weight.target
    val noteColor = MaterialTheme.colorScheme.onSurfaceVariant
    if (current == null) {
        Text(
            if (target != null) {
                stringResource(
                    R.string.widget_weight_none_target,
                    widgetWeight(target, precision, locale),
                    unit
                )
            } else {
                stringResource(R.string.widget_weight_none)
            },
            style = MaterialTheme.typography.bodySmall,
            color = noteColor,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = Dimens.space8),
        )
        return
    }
    if (target == null) {
        val whenPart = weight.loggedOn?.let { dayLabel(it, dateFormat, locale) }
        Text(
            if (whenPart != null) {
                stringResource(
                    R.string.widget_weight_no_goal_on,
                    widgetWeight(current, precision, locale),
                    unit,
                    whenPart
                )
            } else {
                stringResource(
                    R.string.widget_weight_no_goal,
                    widgetWeight(current, precision, locale),
                    unit
                )
            },
            style = MaterialTheme.typography.bodySmall,
            color = noteColor,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = Dimens.space8),
        )
        return
    }
    val atTarget = abs(current - target) < 0.05
    // One value line next to the track: the marker positions already say how far
    // the current weight sits from the target, and the "at target" word rides in
    // the value line itself.

    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = Dimens.space8)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.weight_title),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(Dimens.space8))
            WeightTrack(
                current = current,
                target = target,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(Dimens.space8))
            // One line: a wrapping value would shift the WeightTrack at large
            // font scales. The current weight leads; the target or status sits
            // beside it in the smaller muted style.
            val currentText = widgetWeight(current, precision, locale)
            if (atTarget) {
                val currentWithUnit = stringResource(R.string.widget_weight_value, currentText, unit)
                val atTargetLabel = stringResource(R.string.widget_at_target)
                Text(
                    text = widgetValueWithSecondary(currentWithUnit, atTargetLabel),
                    style = FrankTextStyles.widgetValue(MaterialTheme.typography),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                val targetText = widgetWeight(target, precision, locale)
                val targetWithUnit = stringResource(R.string.widget_weight_value, targetText, unit)
                val description = stringResource(
                    R.string.widget_weight_target_desc,
                    currentText,
                    unit,
                    targetText,
                )
                Text(
                    text = widgetValueWithSecondary(currentText, targetWithUnit),
                    style = FrankTextStyles.widgetValue(MaterialTheme.typography),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { contentDescription = description },
                )
            }
        }
    }
}
