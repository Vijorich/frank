package app.frank.householdui

import androidx.compose.runtime.Immutable
import app.frank.household.HouseholdActor
import app.frank.household.HouseholdRepository
import app.frank.household.IngredientMergeHint
import app.frank.household.Product
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** A suggestion to merge a just-created product into an existing similar one. */
@Immutable
data class MergeHint(val created: Product, val looksLike: Product)

/**
 * Single merge suggestion shown as a dialog right after an add
 * (ShoppingList, MenuPlan). Owns the hint state so the ViewModels
 * don't repeat the add-result mapping and the merge/dismiss sequencing.
 */
internal class SingleMergeHint(private val repo: HouseholdRepository) {

    private val _hint = MutableStateFlow<MergeHint?>(null)
    val state: StateFlow<MergeHint?> = _hint.asStateFlow()

    fun show(result: HouseholdRepository.AddedItem) {
        _hint.value = result.mergeHint?.let { MergeHint(result.product, it) }
    }

    fun show(result: HouseholdRepository.SetPlanSlotResult) {
        val created = result.newProduct
        val looksLike = result.mergeHint
        if (created != null && looksLike != null) _hint.value = MergeHint(created, looksLike)
    }

    fun dismiss() {
        _hint.value = null
    }

    /**
     * Merges the suggested pair. Returns false — and keeps the hint so the caller can
     * surface the failure — when a concurrent merge/delete already removed one side;
     * a "Merge" tap must never just silently dismiss the dialog.
     */
    fun merge(created: Product, looksLike: Product): Boolean {
        if (!repo.mergeProducts(created.id, looksLike.id, HouseholdActor.USER)) return false
        dismiss()
        return true
    }
}

/**
 * Merge suggestions queued after recipe adds; the top one is
 * shown first (Recipes, RecipeDetail).
 */
internal class MergeHintQueue(private val repo: HouseholdRepository) {

    private val _hints = MutableStateFlow<List<MergeHint>>(emptyList())
    val state: StateFlow<List<MergeHint>> = _hints.asStateFlow()

    fun show(newProducts: List<Product>, hints: List<IngredientMergeHint>) {
        _hints.update { current ->
            current + hints.mapNotNull { hint ->
                val created = newProducts.firstOrNull { it.id == hint.productId }
                    ?: repo.products.value.firstOrNull { it.id == hint.productId }
                    ?: return@mapNotNull null
                MergeHint(created, hint.hint)
            }
        }
    }

    /** Merges the top hint; false (and the hint stays) when the merge no longer resolves. */
    fun mergeTop(): Boolean {
        val hint = _hints.value.firstOrNull() ?: return true
        if (!repo.mergeProducts(
                hint.created.id,
                hint.looksLike.id,
                HouseholdActor.USER
            )
        ) return false
        dropTop()
        return true
    }

    fun keepTop() = dropTop()

    private fun dropTop() = _hints.update { it.drop(1) }
}
