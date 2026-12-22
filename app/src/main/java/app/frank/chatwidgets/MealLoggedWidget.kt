@file:OptIn(androidx.compose.foundation.style.ExperimentalFoundationStyleApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.frank.chatwidgets

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.frank.R
import app.frank.ui.Dimens
import app.frank.ui.FrankTextStyles
import app.frank.ui.nutritionSeries
import app.frank.ui.uiLocale
import app.frank.widgetpayload.MealLoggedPayload


@Composable
internal fun MealLoggedWidget(dataJson: String, nav: WidgetNav = WidgetNav.NoOp) {
    val locale = uiLocale()
    val data = remember(dataJson) { parseWidgetPayload<MealLoggedPayload>(dataJson) }
    if (data == null) {
        // Every sibling renders an explicit empty plate; a silent blank gap hides
        // that a card existed at all (DESIGN.md §6.7).
        WidgetEmpty(
            tag = "widget-meal-logged",
            text = stringResource(R.string.widget_payload_invalid),
        )
        return
    }
    // No goals is not "no widget": the macro strip renders the logged totals with a
    // "No goal set" caption per figure (WidgetMacroStrip handles a null goal), so the
    // card still confirms what was logged instead of leaving an empty gap.
    val meal = data.loggedMeal
    val batchCount = data.loggedCount
    val isBatch = batchCount != null && batchCount > 1
    val sub = if (isBatch) null else listOfNotNull(
        meal?.description,
        meal?.mealType?.takeIf { it.isNotBlank() })
        .joinToString(" · ")
        .takeIf { it.isNotBlank() }
    val addedKcal = if (isBatch) data.addedKcal else meal?.calories
    // fmtInt carries the card's grouping and its half-up whole-kcal rounding.
    val added = addedKcal?.let { stringResource(R.string.widget_kcal_added, fmtInt(it, locale)) }

    WidgetPanel(
        "widget-meal-logged",
        // The merged card replaces its children, so the description must carry
        // the logged meal and its kcal, not just the widget title.
        listOfNotNull(
            stringResource(R.string.widget_cd_meal_logged),
            sub,
            added,
        ).joinToString(" · "),
        onClick = { nav.openDiary(data.date) },
        onClickLabel = stringResource(R.string.widget_open_diary),
    ) {
        WidgetHeader(
            title = if (isBatch) {
                pluralStringResource(R.plurals.widget_meals_logged_title, batchCount, batchCount)
            } else {
                stringResource(if (data.action == "updated") R.string.widget_meal_updated_title else R.string.widget_meal_logged_title)
            },
            sub = sub,
        )
        // The confirmation's one number, at widget-value scale: what this log added.
        added?.let { value ->
            Spacer(Modifier.height(Dimens.space8))
            Text(
                value,
                style = FrankTextStyles.widgetValue(MaterialTheme.typography),
                color = nutritionSeries().calories,
                modifier = Modifier.testTag("widgetMealAdded"),
            )
        }
        // No day strip here: the confirmation is about what was just logged, and the
        // full ring/macros/limits block belongs to SummaryWidget and the hero widget.
    }
}
