package app.frank.householdui

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.frank.R
import app.frank.household.HouseholdRepository
import app.frank.household.MealSlot
import app.frank.household.Product
import app.frank.household.RecipeIngredient
import app.frank.household.ShoppingItem
import app.frank.ui.AppButton
import app.frank.ui.AppTextButton
import app.frank.settings.LocalDateFormat
import app.frank.ui.uiLocale

@Composable
fun quantityUnitText(item: ShoppingItem, product: Product?): String =
    qtyWithUnit(
        HouseholdRepository.formatQuantity(item.quantity, uiLocale()),
        item.unit ?: product?.defaultUnit
    )

@Composable
fun quantityUnitText(ingredient: RecipeIngredient, product: Product?): String =
    qtyWithUnit(
        HouseholdRepository.formatQuantity(ingredient.quantity, uiLocale()),
        ingredient.unit ?: product?.defaultUnit
    )

@Composable
private fun qtyWithUnit(quantity: String, unit: String?): String =
    if (unit.isNullOrBlank()) quantity else stringResource(
        R.string.shopping_qty_unit,
        quantity,
        unit
    )

@Composable
fun menuSlotText(slot: MealSlot): String = stringResource(
    when (slot) {
        MealSlot.BREAKFAST -> R.string.meal_type_breakfast
        MealSlot.LUNCH -> R.string.meal_type_lunch
        MealSlot.DINNER -> R.string.meal_type_dinner
        MealSlot.SNACK -> R.string.meal_type_snack
    },
)

@Composable
fun MergeHintDialog(
    createdName: String,
    looksLikeName: String,
    onMerge: () -> Unit,
    onKeep: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onKeep,
        title = { Text(stringResource(R.string.merge_title)) },
        text = {
            Text(
                stringResource(R.string.merge_text, createdName, looksLikeName),
                modifier = Modifier.verticalScroll(rememberScrollState()),
            )
        },
        confirmButton = {
            // Merging absorbs the just-created row with no undo, so the confirm
            // carries the destructive styling like every other data-reducing action.
            AppButton(
                onClick = onMerge,
                destructive = true,
                modifier = Modifier.testTag("mergeConfirm")
            ) {
                Text(stringResource(R.string.merge_confirm))
            }
        },
        dismissButton = {
            AppTextButton(onClick = onKeep) { Text(stringResource(R.string.merge_keep)) }
        },
    )
}

@Composable
internal fun mediumDayLabel(date: String): String =
    app.frank.nutrition.NutritionFormats.formatDate(date, LocalDateFormat.current, uiLocale())
