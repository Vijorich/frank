package app.frank.nutritionui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SearchBarState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import app.frank.R
import app.frank.nutrition.MealItemInput
import app.frank.nutrition.formatQuantity
import app.frank.ui.AppActionsMenu
import app.frank.ui.AppIconButton
import app.frank.ui.Dimens
import app.frank.ui.ExpressiveListItem
import app.frank.ui.FrankTextStyles
import app.frank.ui.MenuAction
import app.frank.ui.VerticalDisclosure
import app.frank.ui.stackedListItemPosition
import app.frank.ui.uiLocale
import kotlinx.collections.immutable.toImmutableList

/**
 * The meal form's foods section: the heading with its add action, the two acquisition
 * paths, and the draft rows with their per-row overflow.
 *
 * Two visible acquisition paths, not three stacked ones (Hick's): search is the
 * frequent path and stays one tap; the other two camera paths share one menu trigger.
 * They live inside this section because every one of them writes here: search and
 * barcode add rows, estimate by photo drafts a meal for the coach, so the trigger
 * always sits next to its result (group by meaning).
 *
 * [onDelete] runs in the dialog, which owns the undo snackbar: deleting a draft row is
 * one mis-tap away from the row's editor target, so it must be reversible.
 */
@Composable
internal fun MealItemsSection(
    drafts: List<MealItemInput>,
    barcodeBusy: Boolean,
    acquireMenuOpen: Boolean,
    onOpenAcquireMenu: () -> Unit,
    onDismissAcquireMenu: () -> Unit,
    onAdd: () -> Unit,
    onEdit: (index: Int) -> Unit,
    onDelete: (index: Int) -> Unit,
    onSearch: () -> Unit,
    onScan: () -> Unit,
    onEstimate: (() -> Unit)?,
    estimateEnabled: Boolean,
    searchBarState: SearchBarState? = null,
) {
    // One whole-number formatter for every draft row: a row is created, edited and
    // removed while this section stays composed.
    val whole = rememberWholeNumberText(uiLocale())
    Column {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SectionTitle(stringResource(R.string.meal_items_title))
            // Icon-only creation action: the row list already reads as "foods", so a
            // bare add glyph suffices visually; the accessible name carries the label.
            AppIconButton(
                onClick = onAdd,
                modifier = Modifier.testTag("meal-item-add"),
            ) {
                Icon(
                    ImageVector.vectorResource(R.drawable.add),
                    contentDescription = stringResource(R.string.meal_items_add),
                )
            }
        }
        Spacer(Modifier.height(Dimens.space8))
        // Label-photo OCR used to be the third menu item; the closed-source ML Kit
        // engine behind it was removed (2026-12, no FOSS replacement adopted), so the
        // item and its extraction seam are gone rather than a permanent "failed scan"
        // offer. Seam history is in CHANGELOG.md.
        MealAcquireControls(
            busy = barcodeBusy,
            menuOpen = acquireMenuOpen,
            onOpenMenu = onOpenAcquireMenu,
            onDismissMenu = onDismissAcquireMenu,
            onSearch = onSearch,
            onScan = onScan,
            onEstimate = onEstimate,
            estimateEnabled = estimateEnabled,
            searchBarState = searchBarState,
        )
        // Retain the last non-empty draft rows while the disclosure shrinks: deleting
        // the final draft must fold the real rows away, not collapse an already-empty
        // strip (the retention idiom the connect-error card and goal-pace note use for
        // the same reason). Handlers keep operating on the live list; the retained
        // rows are exit visuals only. The write happens after successful composition
        // (SideEffect, before layout), not during it, so a speculative pass cannot
        // publish rows this frame never draws.
        val retainedDrafts = remember { mutableStateOf(emptyList<MealItemInput>()) }
        SideEffect(drafts) { if (drafts.isNotEmpty()) retainedDrafts.value = drafts }
        // Exit visuals are inert: the live list is empty, so the retained rows'
        // indices no longer address a draft. A tap during the ~300 ms shrink must not
        // open the editor or a row menu for content that is already gone.
        val retainedRowsExiting = drafts.isEmpty()
        // The gap between the acquisition pair and the first draft row rides inside the
        // disclosure (Motion.kt's contract), so it folds away with the rows instead of
        // leaving a dead band under the buttons: the pair stays adjacent to the foods
        // list it fills, but the rows no longer sit flush against it.
        VerticalDisclosure(visible = drafts.isNotEmpty(), leadingGap = Dimens.space12) {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.stackedListGap)) {
                retainedDrafts.value.forEachIndexed { index, item ->
                    // One overflow per row holds Edit and Delete (the row tap already
                    // edits, but the menu keeps the actions discoverable); positional
                    // remember follows the index-based tags across list changes.
                    var rowMenuOpen by remember(index) { mutableStateOf(false) }
                    Box {
                        ExpressiveListItem(
                            headline = item.name,
                            supportingText = item.grams?.let {
                                stringResource(R.string.value_grams, formatQuantity(it, uiLocale()))
                            },
                            position = stackedListItemPosition(index, retainedDrafts.value.size),
                            trailing = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    item.calories?.let {
                                        Text(
                                            stringResource(R.string.nutrition_kcal, whole(it)),
                                            style = FrankTextStyles.rowValue(MaterialTheme.typography),
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                    }
                                    AppIconButton(
                                        onClick = { if (!retainedRowsExiting) rowMenuOpen = true },
                                        modifier = Modifier.testTag("meal-item-menu-$index"),
                                    ) {
                                        Icon(
                                            ImageVector.vectorResource(R.drawable.more_vert),
                                            contentDescription = stringResource(R.string.cd_more),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            },
                            onClick = {
                                if (!retainedRowsExiting) onEdit(index)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("meal-item-draft-$index"),
                        )
                        AppActionsMenu(
                            expanded = rowMenuOpen,
                            onDismissRequest = { rowMenuOpen = false },
                            actions = listOf(
                                MenuAction(
                                    label = stringResource(R.string.action_edit),
                                    leadingIcon = ImageVector.vectorResource(R.drawable.edit),
                                    tag = "meal-item-edit-$index",
                                    onClick = {
                                        if (!retainedRowsExiting) onEdit(index)
                                    },
                                ),
                                MenuAction(
                                    label = stringResource(R.string.action_delete),
                                    leadingIcon = ImageVector.vectorResource(R.drawable.delete),
                                    destructive = true,
                                    tag = "meal-item-remove-$index",
                                    onClick = {
                                        if (!retainedRowsExiting) onDelete(index)
                                    },
                                ),
                            ).toImmutableList(),
                        )
                    }
                }
            }
        }
    }
}
