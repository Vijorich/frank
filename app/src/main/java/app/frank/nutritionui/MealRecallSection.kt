package app.frank.nutritionui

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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.frank.R
import app.frank.nutrition.MealVariation
import app.frank.nutrition.normalizeMealDescription
import app.frank.nutrition.rankMealVariations
import app.frank.ui.Dimens
import app.frank.ui.ExpressiveListItem
import app.frank.ui.FrankTextStyles
import app.frank.ui.SectionHeader
import app.frank.ui.stackedListItemPosition
import app.frank.ui.uiLocale

/** The two recall placements of one draft: the fixed "frequent meals" starter list and
 *  the matches the description query adds under the field. */
internal data class MealRecall(
    val frequent: List<MealVariation> = emptyList(),
    val matches: List<MealVariation> = emptyList(),
)

/**
 * The recall blocks' query logic. The starter list is a FIXED slice, not a live filter
 * of the description: a list that sits above the focused field must never change height
 * while the user types, or the field (and the caret in it) is dragged up out of
 * position, which is what a live filter did (232dp at the second keystroke). Typing
 * therefore produces its matches UNDER the field, where a change moves only content
 * below it, and the starter list keeps its rows and rank key after a tap: hiding the
 * exact match would shrink the block right under the field it just filled, and
 * re-ranking on the recalled meal's type would swap the neighbouring rows away.
 *
 * The matches are the rows the shelf above does not already show: with the same rows
 * twice on one screen the panel read as a duplicated list, and a shelf row is one small
 * scroll away. Add-only by design ([isNew]): recall fills a NEW entry's draft from past
 * meals, so editing an existing meal keeps both lists out of the dialog.
 */
internal fun mealRecall(
    variations: List<MealVariation>,
    description: String,
    isNew: Boolean,
    mealType: String? = null,
): MealRecall {
    if (!isNew) return MealRecall()
    // The shelf leads with the draft's current/default meal type, then fills from
    // the existing count/recency order; it is a fixed slice independent of the
    // description, so typing never changes or reorders it.
    val frequent = rankMealVariations(variations, mealType)
    val query = normalizeMealDescription(description)
    val frequentKeys = frequent.mapTo(HashSet()) { it.description }
    val matches = if (query.length >= 2) {
        variations
            .filter { it.description.contains(query) && it.description != query }
            .filterNot { it.description in frequentKeys }
            .take(5)
    } else {
        emptyList()
    }
    return MealRecall(frequent = frequent, matches = matches)
}

/** The "frequent meals" starter block. It leads the scroll, so its title carries no
 *  leading space of its own (the host already pads the content top) and the block
 *  closes with the same section gap the other blocks use, so the description field
 *  below reads as the next block rather than as part of the list. */
// Three siblings emitted straight into the dialog's column: the host owns the gaps.
@Suppress("ComposeMultipleContentEmitters")
@Composable
internal fun MealRecallShelf(
    variations: List<MealVariation>,
    onPick: (MealVariation) -> Unit,
) {
    SectionHeader(
        title = stringResource(R.string.nutrition_frequent),
        horizontalPadding = 0.dp,
        topSpacing = 0.dp,
        contentGap = Dimens.space8,
    )
    RecallList(variations = variations, tagPrefix = "mealRecallItem", onPick = onPick)
    Spacer(Modifier.height(Dimens.space16))
}

/** Past meals matching what is being typed: 8dp above keeps them attached to the field
 *  they answer, and growth here pushes only the content below it. */
// Two siblings emitted straight into the dialog's column, like the shelf above.
@Suppress("ComposeMultipleContentEmitters")
@Composable
internal fun MealRecallMatches(
    variations: List<MealVariation>,
    onPick: (MealVariation) -> Unit,
) {
    Spacer(Modifier.height(Dimens.space8))
    RecallList(variations = variations, tagPrefix = "mealRecallMatch", onPick = onPick)
}

/** One stacked run of recall rows, shared by the dialog's two placements. The caller
 *  owns the query logic and the fill; this only renders rows at their segmented
 *  position (`stackedListItemPosition`) with the count and kcal trailing, so
 *  both lists read as the same control. */
@Composable
private fun RecallList(
    variations: List<MealVariation>,
    tagPrefix: String,
    onPick: (MealVariation) -> Unit,
) {
    // Every recall row prints the meal's kcal: one formatter for the list.
    val whole = rememberWholeNumberText(uiLocale())
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.stackedListGap)) {
        variations.forEachIndexed { index, v ->
            ExpressiveListItem(
                headline = v.display,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("$tagPrefix-$index"),
                // Merge the group's corners like every other stacked list; the 2dp
                // seam only reads as connected when the shapes follow the position.
                position = stackedListItemPosition(index, variations.size),
                trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (v.count > 1) {
                            Text(
                                stringResource(R.string.meal_variation_count, v.count),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.width(Dimens.space8))
                        }
                        v.calories?.let {
                            Text(
                                stringResource(R.string.nutrition_kcal, whole(it.toDouble())),
                                style = FrankTextStyles.rowValue(MaterialTheme.typography),
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                },
                onClick = { onPick(v) },
            )
        }
    }
}
