package app.frank.household

import kotlinx.coroutines.CancellationException
import timber.log.Timber
import java.util.UUID

internal class JournalOps(private val store: HouseholdStore) {

    fun append(
        actor: HouseholdActor,
        reason: String?,
        op: ChangeOp,
        atIso: String
    ): ChangeJournalEntry {
        var created: ChangeJournalEntry? = null
        store.updateJournal { list ->
            val seq = (list.maxOfOrNull { it.seq } ?: 0L) + 1
            val entry = ChangeJournalEntry(
                id = UUID.randomUUID().toString(),
                seq = seq,
                actor = actor,
                reason = reason,
                op = op,
                createdAtIso = atIso,
            )
            created = entry
            (list + entry).takeLast(JOURNAL_WINDOW)
        }
        return created ?: error("journal append failed")
    }

    /**
     * Inverts the picked journal entry and everything after it. The inverse state is
     * computed and committed in ONE shot inside [HouseholdStore.replaceAll]'s critical
     * section (the backup-restore pattern): readers never see a half-undone state, a
     * concurrent mutation cannot be lost between snapshot and publish, and a failed
     * transaction leaves DB, read models and journal untouched.
     *
     * Suspending: the commit runs on an IO thread, and a failed commit is returned as
     * [HouseholdRepository.RollbackResult.Failed] — it is never thrown at UI callers.
     */
    suspend fun rollbackTo(entryId: String): HouseholdRepository.RollbackResult =
        rollbackWhere { entries ->
            val index = entries.indexOfFirst { it.id == entryId }
            if (index < 0) emptyList() else entries.subList(index, entries.size).toList()
        }

    /**
     * Inverts exactly the entries in (afterSeq, throughSeq] — the batch one announced
     * action appended — and removes only those from the journal. Entries a concurrent
     * writer added outside that window are left untouched (the undo snackbar must not
     * roll back a coach change that merely landed in the same window). Same atomicity
     * and outcome contract as [rollbackTo].
     */
    suspend fun rollbackRange(
        afterSeq: Long,
        throughSeq: Long
    ): HouseholdRepository.RollbackResult =
        rollbackWhere { entries -> entries.filter { it.seq > afterSeq && it.seq <= throughSeq } }

    /** Inverts [pick]'s entries (reverse journal order) and drops exactly those. */
    private suspend fun rollbackWhere(
        pick: (List<ChangeJournalEntry>) -> List<ChangeJournalEntry>,
    ): HouseholdRepository.RollbackResult {
        var invertedCount = 0
        var applied = false
        return try {
            store.replaceAll { ws ->
                val victims = pick(ws.journal)
                if (victims.isEmpty()) return@replaceAll false
                applied = true
                for (entry in victims.asReversed()) applyInverse(ws, entry.op)
                invertedCount = victims.size
                val ids = victims.mapTo(HashSet()) { it.id }
                ws.journal = ws.journal.filterNot { it.id in ids }
                true
            }
            if (applied) {
                HouseholdRepository.RollbackResult.RolledBack(invertedCount)
            } else {
                HouseholdRepository.RollbackResult.BeyondWindow
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.e(e, "JournalOps: rollback failed")
            HouseholdRepository.RollbackResult.Failed(e)
        }
    }

    private fun applyInverse(ws: WorkingSet, op: ChangeOp) {
        when (op) {
            is ChangeOp.AddItem -> undoAddItem(ws, op)
            is ChangeOp.UpdateItemQuantity -> undoUpdateItemQuantity(ws, op)
            is ChangeOp.PurchaseItem -> undoPurchaseItem(ws, op)
            is ChangeOp.ReturnItem -> undoReturnItem(ws, op)
            is ChangeOp.RemoveItem -> undoRemoveItem(ws, op)
            is ChangeOp.MergeProducts -> undoMergeProducts(ws, op)
            is ChangeOp.AddRecipe -> undoAddRecipe(ws, op)
            is ChangeOp.UpdateRecipe -> undoUpdateRecipe(ws, op)
            is ChangeOp.RemoveRecipe -> undoRemoveRecipe(ws, op)
            is ChangeOp.SetPlanSlot -> undoSetPlanSlot(ws, op)
            is ChangeOp.ClearPlanSlot -> undoClearPlanSlot(ws, op)
        }
    }

    private fun undoAddItem(ws: WorkingSet, op: ChangeOp.AddItem) {
        ws.shoppingItems = ws.shoppingItems.filterNot { it.id == op.item.id }
        if (op.newProduct != null) {
            ws.products = ws.products.filterNot { it.id == op.newProduct.id }
        }
    }

    private fun undoUpdateItemQuantity(ws: WorkingSet, op: ChangeOp.UpdateItemQuantity) {
        ws.shoppingItems = ws.shoppingItems.map {
            if (it.id == op.itemId) it.copy(quantity = op.oldQuantity, unit = op.oldUnit) else it
        }
    }

    private fun undoPurchaseItem(ws: WorkingSet, op: ChangeOp.PurchaseItem) {
        ws.shoppingItems = ws.shoppingItems.map {
            if (it.id == op.itemId) it.copy(purchasedAtIso = null) else it
        }
    }

    private fun undoReturnItem(ws: WorkingSet, op: ChangeOp.ReturnItem) {
        ws.shoppingItems = ws.shoppingItems.map {
            if (it.id == op.itemId) it.copy(purchasedAtIso = op.purchasedAtIso) else it
        }
    }

    private fun undoRemoveItem(ws: WorkingSet, op: ChangeOp.RemoveItem) {
        ws.shoppingItems =
            if (ws.shoppingItems.any { it.id == op.item.id }) ws.shoppingItems else ws.shoppingItems + op.item
    }

    private fun undoMergeProducts(ws: WorkingSet, op: ChangeOp.MergeProducts) {
        ws.products =
            if (ws.products.any { it.id == op.source.id }) ws.products else ws.products + op.source
        ws.shoppingItems = ws.shoppingItems.map {
            if (it.id in op.repointedItemIds) it.copy(productId = op.source.id) else it
        }
        if (op.repointedRecipeIngredients.isNotEmpty()) {
            val byRecipe = op.repointedRecipeIngredients.groupBy { it.recipeId }
            ws.recipes = ws.recipes.map { recipe ->
                val refs = byRecipe[recipe.id] ?: return@map recipe
                val indices = refs.map { it.ingredientIndex }.toSet()
                recipe.copy(
                    ingredients = recipe.ingredients.mapIndexed { index, ingredient ->
                        if (index in indices) ingredient.copy(productId = op.source.id) else ingredient
                    },
                )
            }
        }
        if (op.repointedPlanSlotIds.isNotEmpty()) {
            val ids = op.repointedPlanSlotIds.toSet()
            ws.menuPlan = ws.menuPlan.map { slot ->
                if (slot.id in ids) slot.copy(productId = op.source.id) else slot
            }
        }
    }

    private fun undoAddRecipe(ws: WorkingSet, op: ChangeOp.AddRecipe) {
        ws.recipes = ws.recipes.filterNot { it.id == op.recipe.id }
        if (op.newProducts.isNotEmpty()) {
            val ids = op.newProducts.map { it.id }.toSet()
            ws.products = ws.products.filterNot { it.id in ids }
        }
    }

    private fun undoUpdateRecipe(ws: WorkingSet, op: ChangeOp.UpdateRecipe) {
        // The favorite mark is outside the journaled snapshot: starring writes no
        // entry of its own, so the edit's inverse must not un-star a mark applied
        // after the edit it is undoing.
        ws.recipes = ws.recipes.map { current ->
            if (current.id == op.before.id) {
                op.before.copy(isFavorite = current.isFavorite)
            } else {
                current
            }
        }
        if (op.newProducts.isNotEmpty()) {
            val ids = op.newProducts.map { it.id }.toSet()
            ws.products = ws.products.filterNot { it.id in ids }
        }
    }

    private fun undoRemoveRecipe(ws: WorkingSet, op: ChangeOp.RemoveRecipe) {
        ws.recipes =
            if (ws.recipes.any { it.id == op.recipe.id }) ws.recipes else ws.recipes + op.recipe
        // The recipe comes back, so its slots get their references back too: the
        // recipes re-insert before the menu plan in the same replaceAll transaction.
        if (op.clearedPlanSlots.isNotEmpty()) {
            val before = op.clearedPlanSlots.associateBy { it.id }
            ws.menuPlan = ws.menuPlan.map { slot -> before[slot.id] ?: slot }
        }
    }

    private fun undoSetPlanSlot(ws: WorkingSet, op: ChangeOp.SetPlanSlot) {
        val before = op.before
        val id = op.after.id
        ws.menuPlan = when {
            before == null -> ws.menuPlan.filterNot { it.id == id } + op.removed
            ws.menuPlan.any { it.id == id } ->
                ws.menuPlan.map { if (it.id == id) before else it } + op.removed
            else -> ws.menuPlan + before + op.removed
        }
        if (op.newProduct != null) {
            ws.products = ws.products.filterNot { it.id == op.newProduct.id }
        }
    }

    private fun undoClearPlanSlot(ws: WorkingSet, op: ChangeOp.ClearPlanSlot) {
        ws.menuPlan =
            if (ws.menuPlan.any { it.id == op.slot.id }) ws.menuPlan else ws.menuPlan + op.slot
    }
}
