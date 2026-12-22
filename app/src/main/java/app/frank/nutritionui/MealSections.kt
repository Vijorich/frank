package app.frank.nutritionui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import app.frank.R
import app.frank.nutrition.Meal
import app.frank.nutrition.diaryDayKey
import app.frank.nutrition.logZone
import app.frank.nutrition.sortedByLoggedAt
import app.frank.ui.AppActionsMenu
import app.frank.ui.AppIconButton
import app.frank.ui.Dimens
import app.frank.ui.ExpressiveListItem
import app.frank.ui.FrankTextStyles
import app.frank.ui.MenuAction
import app.frank.ui.RowMenuState
import app.frank.ui.StackedListItemPosition
import app.frank.ui.animatedListItem
import app.frank.ui.heading
import app.frank.ui.pressPosition
import app.frank.ui.rememberIs24Hour
import app.frank.ui.screenGutter
import app.frank.ui.stackedListItemPosition
import app.frank.ui.uiLocale
import kotlinx.collections.immutable.toImmutableList

/** Meal rows grouped by type in display order. Pure, so the diary page can remember
 *  the grouping instead of rebuilding it inside the lazy scope on every recomposition. */
internal fun mealSectionsOf(meals: List<Meal>): List<Pair<String, List<Meal>>> {
    val grouped = meals.groupBy { it.mealType }
    return (MEAL_TYPES + (grouped.keys - MEAL_TYPES.toSet())).mapNotNull { type ->
        grouped[type]?.let { rows -> type to rows.sortedByLoggedAt { it.loggedAtIso } }
    }
}

fun LazyListScope.mealSections(
    sections: List<Pair<String, List<Meal>>>,
    zone: java.time.ZoneId,
    /** Today's diary day key: a row on a past day says "Log again today", a row
     *  on today says "Duplicate"; the action itself always logs the copy to today. */
    today: String,
    /** Whole-kcal formatter for the rows: the caller remembers it above the list,
     *  so a composed row never builds its own `NumberFormat`. */
    wholeKcal: (Double) -> String,
    onEdit: (Meal) -> Unit,
    onDelete: (Meal) -> Unit,
    onDuplicate: (Meal) -> Unit,
) {
    sections.forEach { (type, list) ->

        item(key = "header_$type", contentType = "header") {
            // In-list group label, not a page section: titleSmall/onSurfaceVariant
            // matches DateGroupHeader and leaves the 16sp meal rows as the stronger
            // level. The 12/4 rhythm binds the label to its own group and matches
            // the diary search result groups. The label settles with its rows
            // (DESIGN.md §3.5 "Keyed list rows").
            Text(
                text = stringResource(mealTypeLabelRes(type)),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = animatedListItem()
                    .padding(
                        start = screenGutter(),
                        end = screenGutter(),
                        top = Dimens.space12,
                        bottom = Dimens.space4,
                    )
                    .heading(),
            )
        }

        itemsIndexed(
            items = list,
            key = { _, meal -> meal.id },
            contentType = { _, _ -> "meal_row" } // Helps Compose reuse item compositions (like a RecyclerView view type).
        ) { index, m ->
            // Rows of one meal type are a stacked group: the seam lives on the
            // rows (the hosting LazyColumn applies no list-level spacing), and the
            // group's corners come from the shared stacked-card shape.
            MealRow(
                meal = m,
                zone = zone,
                today = today,
                wholeKcal = wholeKcal,
                onEdit = onEdit,
                onDelete = onDelete,
                onDuplicate = onDuplicate,
                isFirst = index == 0,
                isLast = index == list.lastIndex,
                modifier = animatedListItem(),
            )
        }
    }
}

@Composable
private fun MealRow(
    meal: Meal,
    zone: java.time.ZoneId,
    today: String,
    wholeKcal: (Double) -> String,
    onEdit: (Meal) -> Unit,
    onDelete: (Meal) -> Unit,
    onDuplicate: (Meal) -> Unit,
    modifier: Modifier = Modifier,
    isFirst: Boolean = true,
    isLast: Boolean = true,
) {
    val position = when {
        isFirst && isLast -> StackedListItemPosition.SINGLE
        isFirst -> StackedListItemPosition.TOP
        isLast -> StackedListItemPosition.BOTTOM
        else -> StackedListItemPosition.MIDDLE
    }
    val menuState = remember { RowMenuState() }
    val moreLabel = stringResource(R.string.cd_more)
    val editLabel = stringResource(R.string.action_edit)
    val deleteLabel = stringResource(R.string.action_delete)
    val duplicateLabel = stringResource(
        if (meal.diaryDayKey(zone) == today) R.string.meal_duplicate
        else R.string.meal_log_again_today
    )
    // Row-local display values: the clock follows the system 12/24-hour setting
    // like the picker; the kcal formatter is the list's (see `mealSections`).
    val locale = uiLocale()
    val is24Hour = rememberIs24Hour()
    Column(modifier) {
        // The seam and gutter sit outside the unpadded anchor shared by the row and
        // its popup; pressPosition coordinates must use the same origin.
        Box(
            Modifier
                .fillMaxWidth()
                .then(if (!isFirst) Modifier.padding(top = Dimens.stackedListGap) else Modifier)
                .padding(horizontal = screenGutter())
        ) {
            Box(Modifier.fillMaxWidth()) {
                ExpressiveListItem(
                    headline = meal.description,
                    // The meal's time leads the supporting line; the macros stay out
                    // of the row: kcal already sits in the trailing value and the
                    // P/C/F string squeezed the time to the point of wrapping.
                    supportingText = listOfNotNull(
                        // The meal's own zone, like its diary day: a profile-zone
                        // change must not show a clock time that disagrees with the
                        // day the row sits under.
                        timeOf(meal.loggedAtIso, meal.logZone(zone), is24Hour, locale),
                        meal.notes?.takeIf { it.isNotBlank() },
                    ).joinToString(" · ").ifEmpty { null },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("meal-row-${meal.id}"),
                    position = position,
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (meal.calories != null) {
                                Text(
                                    stringResource(R.string.nutrition_kcal, wholeKcal(meal.calories)),
                                    style = FrankTextStyles.rowValue(MaterialTheme.typography),
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Spacer(Modifier.width(Dimens.space8))
                            }
                            // The long-press menu's visible tap twin (§5.4): one
                            // overflow owns Edit + Delete, same as every other row.
                            AppIconButton(
                                onClick = { menuState.openAtLastPress() },
                                modifier = Modifier
                                    .pressPosition(menuState)
                                    .testTag("meal-menu-${meal.id}"),
                            ) {
                                Icon(
                                    ImageVector.vectorResource(R.drawable.more_vert),
                                    contentDescription = moreLabel,
                                )
                            }
                        }
                    },
                    // One predictable primary action: the meal editor contains the
                    // food list, totals, time and notes. There is no hidden "expand"
                    // mode that exists only for meals with items.
                    onClick = { onEdit(meal) },
                    onClickLabel = editLabel,
                    onLongClickLabel = moreLabel,
                    menuState = menuState,
                )
                AppActionsMenu(
                    expanded = menuState.expanded,
                    onDismissRequest = { menuState.close() },
                    offset = menuState.offset,
                    dragState = menuState,
                    actions = listOf(
                        MenuAction(editLabel) { onEdit(meal) },
                        MenuAction(duplicateLabel, tag = "meal-duplicate-${meal.id}") {
                            onDuplicate(meal)
                        },
                        MenuAction(deleteLabel, destructive = true) { onDelete(meal) },
                    ).toImmutableList(),
                )
            }
        }
    }
}
