@file:OptIn(androidx.compose.foundation.style.ExperimentalFoundationStyleApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.frank.chatwidgets
import app.frank.nutrition.GoalLimit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.frank.R
import app.frank.settings.LocalDateFormat
import app.frank.ui.Dimens
import app.frank.ui.nutritionSeries
import app.frank.ui.uiLocale
import app.frank.widgetpayload.NutritionHeroPayload
import app.frank.widgetpayload.WidgetGoals
import app.frank.widgetpayload.WidgetTotals


@Composable
internal fun NutritionHeroWidget(
    dataJson: String,
    nav: WidgetNav = WidgetNav.NoOp,
    /** Transcript-resolved wide flag (see WidgetSlot): the wide/compact split is
     *  decided once above the lazy list instead of measured per item. */
    wide: Boolean = false,
    live: LiveNutrition? = null,
) {
    val locale = uiLocale()
    val dateFormat = LocalDateFormat.current
    val today = widgetToday()
    val parsed = remember(dataJson) { parseWidgetPayload<NutritionHeroPayload>(dataJson) }
    // Memoized on the store snapshot: live.day() walks the meal/water lists, and
    // this scope re-runs on every streaming token while the message grows.
    val data = remember(parsed, live, today) {
        parsed?.let { base -> live?.day(base.date ?: today)?.let(base::mergedWith) ?: base }
    }
    if (data == null) {
        WidgetEmpty("widget-nutrition-hero", stringResource(R.string.widget_payload_invalid))
        return
    }
    val dayName = dayLabel(data.date, dateFormat, locale).ifBlank { data.date.orEmpty() }
    if (data.mealCount == 0 && data.waterEntries == 0 && data.goals?.waterMl == null) {
        WidgetEmpty(
            "widget-nutrition-hero",
            stringResource(R.string.widget_nothing_logged, dayName)
        )
        return
    }
    WidgetPanel(
        "widget-nutrition-hero",
        stringResource(R.string.widget_cd_nutrition_hero),
        onClick = { nav.openDiary(data.date) },
        onClickLabel = stringResource(R.string.widget_open_diary),
        mergeSemantics = false,
    ) {
        NutritionHeroContent(data = data, dayName = dayName, wide = wide)
    }
}

@Composable
private fun NutritionHeroContent(
    data: NutritionHeroPayload,
    dayName: String,
    wide: Boolean,
) {
    val series = nutritionSeries()
    val vals = data.totals ?: WidgetTotals()
    val goals = data.goals
    val calories = vals.calories?.let {
        macroBits(it, goals?.calories, ceiling = goals?.isHardCeiling(GoalLimit.CALORIES) ?: false)
    }
    val protein = vals.proteinG?.let { macroBits(it, goals?.proteinG, ceiling = false) }
    val carbs = vals.carbsG?.let { macroBits(it, goals?.carbsG, ceiling = false) }
    val fat = vals.fatG?.let { macroBits(it, goals?.fatG, ceiling = false) }
    val calLabel = stringResource(R.string.widget_cal_label_today)
    val proteinLabel = stringResource(R.string.nutrition_protein)
    val carbsLabel = stringResource(R.string.nutrition_carbs)
    val fatLabel = stringResource(R.string.nutrition_fat)

    // Empty ≠ Zero (DESIGN.md §6.1): a water-only day shows no calorie/macro
    // strip at all — the water row is the honest content.
    val hasMeals = data.mealCount > 0

    Column(Modifier.fillMaxWidth()) {
        WidgetHeader(
            stringResource(R.string.widget_hero_title),
            meta = dayName,
        )
        Spacer(Modifier.height(Dimens.space8))
        if (hasMeals) {
            if (wide) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Dimens.space16),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (calories != null) WidgetCalorieColumn(label = calLabel, bits = calories)
                    val macros = listOfNotNull(
                        protein?.let { Triple(proteinLabel, it, series.protein) },
                        carbs?.let { Triple(carbsLabel, it, series.carbs) },
                        fat?.let { Triple(fatLabel, it, series.fat) },
                    )
                    if (macros.isNotEmpty()) {
                        Column(
                            Modifier
                                .weight(1f)
                                .testTag("widget-hero-macros-column"),
                            verticalArrangement = Arrangement.spacedBy(Dimens.space8),
                        ) {
                            macros.forEach { (label, bits, color) ->
                                HeroMacroTile(bits = bits, label = label, color = color)
                            }
                        }
                    }
                }
            } else {
                if (calories != null) WidgetCalorieHead(label = calLabel, bits = calories)
                val macros = listOfNotNull(
                    protein?.let { Triple(proteinLabel, it, series.protein) },
                    carbs?.let { Triple(carbsLabel, it, series.carbs) },
                    fat?.let { Triple(fatLabel, it, series.fat) },
                )
                if (macros.isNotEmpty()) {
                    Spacer(Modifier.height(Dimens.space8))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .testTag("widget-hero-macros-row"),
                        horizontalArrangement = Arrangement.spacedBy(Dimens.space8),
                    ) {
                        macros.forEach { (label, bits, color) ->
                            HeroMacroTile(
                                bits = bits,
                                label = label,
                                color = color,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
        if (widgetHasExtras(vals, goals)) {
            // Rendered directly: the grid self-caps to set/used cells, so the card
            // needs no expand toggle.
            Column(
                Modifier
                    .fillMaxWidth()
                    .testTag("widget-hero-nutrients")
            ) {
                WidgetLimitGrid(vals = vals, goals = goals, columns = if (wide) 3 else 2)
                WidgetWaterRow(vals = vals, goals = goals)
            }
        }
    }
}

@Composable
private fun HeroMacroTile(
    bits: MacroBits,
    label: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    val figure = floorValue(bits)
    WidgetTile(
        spec = WidgetTileSpec(
            label = label,
            value = figure.value,
            goal = figure.goal,
            progress = bits.frac,
            color = color,
            over = false,
        ),
        modifier = modifier,
    )
}

private fun widgetHasExtras(
    vals: WidgetTotals,
    goals: WidgetGoals?
): Boolean =
    vals.sugarG != null || goals?.sugarG != null ||
        vals.fiberG != null || goals?.fiberG != null ||
        vals.caffeineMg != null || goals?.caffeineMg != null ||
        vals.sodiumMg != null || goals?.sodiumMg != null ||
        (vals.waterMl ?: 0) > 0 || goals?.waterMl != null
