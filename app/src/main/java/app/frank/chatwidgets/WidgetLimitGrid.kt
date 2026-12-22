@file:OptIn(androidx.compose.foundation.style.ExperimentalFoundationStyleApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.frank.chatwidgets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.frank.R
import app.frank.nutrition.GoalLimit
import app.frank.ui.Dimens
import app.frank.ui.nutritionSeries
import app.frank.ui.uiLocale
import app.frank.widgetpayload.WidgetGoals
import app.frank.widgetpayload.WidgetTotals


@Composable
internal fun WidgetLimitGrid(vals: WidgetTotals?, goals: WidgetGoals?, columns: Int) {
    val series = nutritionSeries()
    val locale = uiLocale()
    val noneLogged = stringResource(R.string.widget_none_logged)
    val gramsValueTemplate = stringResource(R.string.value_grams)
    val mgValueTemplate = stringResource(R.string.value_mg)

    val sugarCeiling = goals?.isHardCeiling(GoalLimit.SUGAR) ?: false
    val caffeineCeiling = goals?.isHardCeiling(GoalLimit.CAFFEINE) ?: false
    val sodiumCeiling = goals?.isHardCeiling(GoalLimit.SODIUM) ?: false

    val sugar = if (vals?.sugarG != null || goals?.sugarG != null) {
        macroBits(vals?.sugarG ?: 0.0, goals?.sugarG, ceiling = sugarCeiling)
    } else null
    val fiber = if (vals?.fiberG != null || goals?.fiberG != null) {
        macroBits(vals?.fiberG ?: 0.0, goals?.fiberG, ceiling = false)
    } else null
    val caffeine = if (vals?.caffeineMg != null || goals?.caffeineMg != null) {
        macroBits(vals?.caffeineMg ?: 0.0, goals?.caffeineMg, ceiling = caffeineCeiling)
    } else null
    val sodium = if (vals?.sodiumMg != null || goals?.sodiumMg != null) {
        macroBits(vals?.sodiumMg ?: 0.0, goals?.sodiumMg, ceiling = sodiumCeiling)
    } else null

    // The value text is decided by the logged raw value, not by the bits: a goal
    // alone still draws the tile (macroBits gets a 0 fallback for the bar), but
    // only an absent value reads "none logged". A logged zero is a formatted 0,
    // the same data the trends logic treats as recorded.
    fun limitValueText(bits: MacroBits, logged: Double?, isMg: Boolean): String = when {
        logged == null -> noneLogged
        bits.pct != null -> fmt1(bits.value, locale)
        else -> String.format(
            locale,
            if (isMg) mgValueTemplate else gramsValueTemplate,
            fmt1(bits.value, locale)
        )
    }

    val limitCells = buildList {
        sugar?.let { sugar ->
            add(
                WidgetTileSpec(
                    label = stringResource(R.string.nutrition_sugar),
                    value = limitValueText(sugar, vals?.sugarG, isMg = false),
                    progress = sugar.frac,
                    color = series.sugar,
                    over = sugar.over,
                ),
            )
        }
        caffeine?.let { caffeine ->
            add(
                WidgetTileSpec(
                    label = stringResource(R.string.nutrition_caffeine),
                    value = limitValueText(caffeine, vals?.caffeineMg, isMg = true),
                    progress = caffeine.frac,
                    color = series.caffeine,
                    over = caffeine.over,
                ),
            )
        }
        sodium?.let { sodium ->
            add(
                WidgetTileSpec(
                    label = stringResource(R.string.nutrition_sodium),
                    value = limitValueText(sodium, vals?.sodiumMg, isMg = true),
                    progress = sodium.frac,
                    color = series.sodium,
                    over = sodium.over,
                ),
            )
        }
        fiber?.let { fiber ->
            add(
                WidgetTileSpec(
                    label = stringResource(R.string.nutrition_fiber),
                    value = limitValueText(fiber, vals?.fiberG, isMg = false),
                    progress = fiber.frac,
                    color = series.fiber,
                    over = false,
                ),
            )
        }
    }
    if (limitCells.isNotEmpty()) {
        Spacer(Modifier.height(Dimens.space8))
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.space8)) {
            limitCells.chunked(columns).forEach { rowCells ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Dimens.space8)
                ) {
                    rowCells.forEach { spec -> WidgetTile(spec, Modifier.weight(1f)) }
                    repeat(columns - rowCells.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}
