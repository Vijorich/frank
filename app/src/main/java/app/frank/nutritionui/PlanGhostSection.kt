package app.frank.nutritionui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.frank.R
import app.frank.household.HouseholdRepository
import app.frank.household.MenuPlanSlot
import app.frank.household.MenuSlotOrder
import app.frank.household.Product
import app.frank.household.Recipe
import app.frank.household.mealType
import app.frank.householdui.PortionsDialog
import app.frank.householdui.menuSlotText
import app.frank.ui.AppFilledTonalButton
import app.frank.ui.AppTextButton
import app.frank.ui.Dimens
import app.frank.ui.ExpressiveListItem
import app.frank.ui.ExpressiveStackedGroup
import app.frank.ui.StackedListItemPosition
import app.frank.ui.screenGutter
import app.frank.ui.stackedListItemPosition
import app.frank.ui.uiLocale
import kotlin.math.roundToInt

@Composable
fun PlanGhostSection(
    date: String,
    today: String,
    /** The household lists, collected by the host: the section renders inside the
     *  diary's lazy item, and an item must not own a flow subscription. */
    plan: List<MenuPlanSlot>,
    recipes: List<Recipe>,
    products: List<Product>,
    /** The host's single plan-logging action (PlanMealService); this section only
     *  renders and collects the description/portions choice. */
    onLogRequested: (slot: MenuPlanSlot, description: String, portions: Int, note: String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (date != today) return
    val ghosts = remember(plan, recipes, products, date) {
        plan.filter { it.date == date && it.isPlanned && ghostResolves(it, recipes, products) }
            .sortedWith(compareBy({ MenuSlotOrder.indexOf(it.slot) }, { it.position }, { it.id }))
    }
    if (ghosts.isEmpty()) return
    val ghostSlotCounts = remember(ghosts) { ghosts.groupingBy { it.slot }.eachCount() }
    var adding by remember { mutableStateOf<MenuPlanSlot?>(null) }

    fun titleOf(slot: MenuPlanSlot): String =
        if (slot.recipeId != null) {
            recipes.firstOrNull { it.id == slot.recipeId }?.title.orEmpty()
        } else {
            products.firstOrNull { it.id == slot.productId }?.name.orEmpty()
        }

    fun defaultPortions(slot: MenuPlanSlot): Int =
        if (slot.recipeId != null) {
            slot.quantity.roundToInt().coerceIn(1, 100)
        } else {
            1
        }

    Column(modifier.testTag("planGhostSection")) {
        // The section owns the gap above itself, so a day without ghosts leaves no spacer.
        Spacer(Modifier.height(Dimens.sectionHeaderTop))
        SectionTitle(
            stringResource(R.string.menu_plan_ghost_title),
            Modifier.padding(horizontal = screenGutter()),
        )
        Spacer(Modifier.height(Dimens.sectionHeaderGap))
        ExpressiveStackedGroup(Modifier.padding(horizontal = screenGutter())) {
            ghosts.forEachIndexed { index, slot ->
                val title = titleOf(slot)
                val servingsText = if (slot.recipeId != null && slot.quantity != 1.0) {
                    " · ${HouseholdRepository.formatQuantity(slot.quantity)}"
                } else {
                    ""
                }
                val defaultPortions = defaultPortions(slot)
                val defaultNote = if (slot.recipeId != null && defaultPortions > 1) {
                    pluralStringResource(
                        R.plurals.menu_plan_ghost_portions_note,
                        defaultPortions,
                        HouseholdRepository.formatQuantity(defaultPortions.toDouble(), uiLocale()),
                    )
                } else {
                    null
                }
                val duplicateInSlot = (ghostSlotCounts[slot.slot] ?: 1) > 1
                val rowTag = if (duplicateInSlot) "ghost-row-${slot.id}" else "ghost-row-${slot.slot.mealType}"
                val addTag = if (duplicateInSlot) "ghost-add-${slot.id}" else "ghost-add-${slot.slot.mealType}"
                val portionsTag =
                    if (duplicateInSlot) "ghost-portions-${slot.id}" else "ghost-portions-${slot.slot.mealType}"
                GhostRow(
                    title = title,
                    supporting = menuSlotText(slot.slot) + servingsText,
                    onAdd = { onLogRequested(slot, title, defaultPortions, defaultNote) },
                    onAddPortions = if (slot.recipeId != null) {
                        { adding = slot }
                    } else {
                        null
                    },
                    position = stackedListItemPosition(index, ghosts.size),
                    modifier = Modifier.testTag(rowTag),
                    addTag = addTag,
                    portionsTag = portionsTag,
                )
            }
        }
    }

    adding?.let { slot ->
        val title = titleOf(slot)
        PortionsDialog(
            titleRes = R.string.menu_plan_ghost_add_title,
            slotLabel = menuSlotText(slot.slot),
            initialDescription = title,
            confirmRes = R.string.action_add,
            tagPrefix = "ghost",
            confirmTag = "ghostSave",
            stateKey = slot.id,
            maxPortions = 100,
            initialPortions = defaultPortions(slot).toString(),
            showPortions = slot.recipeId != null,
            onConfirm = { description, portions, note ->
                onLogRequested(slot, description, portions, note)
                adding = null
            },
            onDismiss = { adding = null },
        )
    }
}

private fun ghostResolves(
    slot: MenuPlanSlot,
    recipes: List<Recipe>,
    products: List<Product>
): Boolean =
    (slot.recipeId != null && recipes.any { it.id == slot.recipeId }) ||
        (slot.productId != null && products.any { it.id == slot.productId })

@Composable
private fun GhostRow(
    title: String,
    supporting: String,
    onAdd: () -> Unit,
    onAddPortions: (() -> Unit)?,
    addTag: String,
    portionsTag: String,
    modifier: Modifier = Modifier,
    position: StackedListItemPosition = StackedListItemPosition.SINGLE,
) {
    ExpressiveListItem(
        headline = title,
        supportingText = supporting,
        position = position,
        modifier = modifier,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Both secondary styling: the diary screen's primary action is the FAB, so
                // ghost rows must not add competing filled-primary buttons.
                if (onAddPortions != null) {
                    AppTextButton(
                        onClick = onAddPortions,
                        modifier = Modifier.testTag(portionsTag),
                    ) {
                        Text(stringResource(R.string.menu_plan_ghost_portions_action))
                    }
                }
                AppFilledTonalButton(onClick = onAdd, modifier = Modifier.testTag(addTag)) {
                    Text(stringResource(R.string.action_add))
                }
            }
        },
    )
}
