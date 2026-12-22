package app.frank.household

import kotlinx.coroutines.flow.StateFlow
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

class HouseholdRepository(
    private val store: HouseholdStore,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
) {

    val products: StateFlow<List<Product>> = store.products
    val shoppingItems: StateFlow<List<ShoppingItem>> = store.shoppingItems
    val recipes: StateFlow<List<Recipe>> = store.recipes
    val menuPlan: StateFlow<List<MenuPlanSlot>> = store.menuPlan
    val journal: StateFlow<List<ChangeJournalEntry>> = store.journal
    val lastWriteFailed: StateFlow<Boolean> = store.lastWriteFailed

    private val journalOps = JournalOps(store)
    private val productOps = ProductOps(store, journalOps)
    private val shoppingOps = ShoppingOps(store, journalOps)
    private val recipeOps = RecipeOps(store, journalOps)
    private val neededOps = NeededIngredientsOps(store, shoppingOps)
    private val menuPlanOps = MenuPlanOps(store, journalOps, shoppingOps)

    data class AddedItem(
        val item: ShoppingItem,
        val product: Product,
        val createdProduct: Boolean,
        val mergedIntoExisting: Boolean,
        val deduplicated: Boolean,
        val mergeHint: Product?,
    )

    data class AddedRecipe(
        val recipe: Recipe,
        val newProducts: List<Product>,
        val mergeHints: List<IngredientMergeHint>,
        val deduplicated: Boolean = false,
    )

    data class UpdatedRecipe(
        val recipe: Recipe,
        val newProducts: List<Product>,
        val mergeHints: List<IngredientMergeHint> = emptyList(),
        val unchanged: Boolean = false,
    )

    /** The deleted dish plus the menu-plan slots the delete emptied: those slots stay
     *  planned but lost their recipe (their recipeId is now null). */
    data class DeletedRecipe(
        val recipe: Recipe,
        val clearedSlots: List<MenuPlanSlot>,
    )

    data class SetPlanSlotResult(
        val slot: MenuPlanSlot,
        val newProduct: Product?,
        val mergeHint: Product?,
        val unchanged: Boolean = false,
    )

    data class AddedPlanNeedsResult(
        val added: List<AddedItem>,
        val allOnList: Boolean = false,
    ) {
        val newCount: Int get() = added.count { !it.mergedIntoExisting && !it.deduplicated }

        val mergedCount: Int get() = added.count { it.mergedIntoExisting }

        val deduplicatedCount: Int get() = added.count { it.deduplicated }
    }

    data class AddedIngredientsResult(
        val recipeTitle: String,
        val added: List<AddedItem>,
        val allOnList: Boolean = false,
    ) {
        val newCount: Int get() = added.count { !it.mergedIntoExisting && !it.deduplicated }

        val mergedCount: Int get() = added.count { it.mergedIntoExisting }

        val deduplicatedCount: Int get() = added.count { it.deduplicated }
    }

    sealed class RollbackResult {
        data class RolledBack(val invertedCount: Int) : RollbackResult()

        data object BeyondWindow : RollbackResult()

        /** The commit failed: DB, read models and journal are left untouched. */
        data class Failed(val cause: Throwable) : RollbackResult()
    }

    fun addItem(
        name: String,
        quantity: Double = 1.0,
        unit: String? = null,
        actor: HouseholdActor = HouseholdActor.USER,
        reason: String? = null,
        atIso: String = Instant.now().toString(),
        idempotencyKey: String = "",
    ): AddedItem = shoppingOps.addItem(name, quantity, unit, actor, reason, atIso, idempotencyKey)

    fun updateItemQuantity(
        itemId: String,
        quantity: Double,
        unit: String?,
        actor: HouseholdActor = HouseholdActor.USER,
        reason: String? = null,
        atIso: String = Instant.now().toString(),
    ): ShoppingItem? = shoppingOps.updateItemQuantity(itemId, quantity, unit, actor, reason, atIso)

    fun purchaseItem(
        itemId: String,
        actor: HouseholdActor = HouseholdActor.USER,
        reason: String? = null,
        atIso: String = Instant.now().toString(),
    ): ShoppingItem? = shoppingOps.purchaseItem(itemId, actor, reason, atIso)

    fun createRecipe(
        draft: RecipeDraft,
        actor: HouseholdActor = HouseholdActor.USER,
        reason: String? = null,
        atIso: String = Instant.now().toString(),
        idempotencyKey: String = "",
    ): AddedRecipe = recipeOps.createRecipe(draft, actor, reason, atIso, idempotencyKey)

    /** Full replacement from the editor: every field in [draft] is written. */
    fun replaceRecipe(
        id: String,
        draft: RecipeDraft,
        actor: HouseholdActor = HouseholdActor.USER,
        reason: String? = null,
        atIso: String = Instant.now().toString(),
    ): UpdatedRecipe? = recipeOps.replaceRecipe(id, draft, actor, reason, atIso)

    /** Per-field edit used by update_recipe; see [RecipePatch] for the null contract. */
    internal fun updateRecipe(
        id: String,
        patch: RecipePatch,
        actor: HouseholdActor = HouseholdActor.USER,
        reason: String? = null,
        atIso: String = Instant.now().toString(),
    ): UpdatedRecipe? = recipeOps.updateRecipe(id, patch, actor, reason, atIso)

    /** One-tap favorite mark; not journaled (see [RecipeOps.setFavorite]). */
    fun setRecipeFavorite(id: String, favorite: Boolean): Recipe? =
        recipeOps.setFavorite(id, favorite)

    fun deleteRecipe(
        id: String,
        actor: HouseholdActor = HouseholdActor.USER,
        reason: String? = null,
        atIso: String = Instant.now().toString(),
    ): DeletedRecipe? = recipeOps.deleteRecipe(id, actor, reason, atIso)

    fun computeNeededIngredients(recipeId: String): List<NeededIngredient>? =
        neededOps.compute(recipeId)

    fun addRecipeIngredientsToShoppingList(
        recipeId: String,
        actor: HouseholdActor = HouseholdActor.USER,
        reason: String? = null,
        atIso: String = Instant.now().toString(),
        idempotencyKey: String = "",
    ): AddedIngredientsResult? =
        neededOps.addToShoppingList(recipeId, actor, reason, atIso, idempotencyKey)

    fun setPlanSlot(
        dateIso: String,
        slot: MealSlot,
        recipeId: String? = null,
        productName: String? = null,
        quantity: Double = 1.0,
        unit: String? = null,
        actor: HouseholdActor = HouseholdActor.USER,
        reason: String? = null,
        atIso: String = Instant.now().toString(),
    ): SetPlanSlotResult = menuPlanOps.setPlanSlot(
        dateIso, slot, recipeId, productName, quantity, unit, actor, reason, atIso,
    )

    /** Adds one entry to the slot, preserving sibling entries already planned there. */
    fun addPlanSlot(
        dateIso: String,
        slot: MealSlot,
        recipeId: String? = null,
        productName: String? = null,
        quantity: Double = 1.0,
        unit: String? = null,
        note: String? = null,
        actor: HouseholdActor = HouseholdActor.USER,
        reason: String? = null,
        atIso: String = Instant.now().toString(),
    ): SetPlanSlotResult = menuPlanOps.addPlanSlot(
        dateIso, slot, recipeId, productName, quantity, unit, note, actor, reason, atIso,
    )

    /** Updates/moves an existing entry by stable id; other entries in the slot survive. */
    fun updatePlanSlot(
        id: String,
        dateIso: String,
        slot: MealSlot,
        recipeId: String? = null,
        productName: String? = null,
        quantity: Double = 1.0,
        unit: String? = null,
        note: String? = null,
        actor: HouseholdActor = HouseholdActor.USER,
        reason: String? = null,
        atIso: String = Instant.now().toString(),
    ): SetPlanSlotResult = menuPlanOps.updatePlanSlot(
        id, dateIso, slot, recipeId, productName, quantity, unit, note, actor, reason, atIso,
    )

    fun clearPlanSlotById(
        id: String,
        actor: HouseholdActor = HouseholdActor.USER,
        reason: String? = null,
        atIso: String = Instant.now().toString(),
    ): MenuPlanSlot? = menuPlanOps.clearPlanSlotById(id, actor, reason, atIso)

    fun clearPlanSlot(
        dateIso: String,
        slot: MealSlot,
        actor: HouseholdActor = HouseholdActor.USER,
        reason: String? = null,
        atIso: String = Instant.now().toString(),
    ): MenuPlanSlot? = menuPlanOps.clearPlanSlot(dateIso, slot, actor, reason, atIso)

    fun completePlanSlotById(
        id: String,
        loggedMealId: String? = null,
        actor: HouseholdActor = HouseholdActor.USER,
        reason: String? = null,
        atIso: String = Instant.now().toString(),
    ): MenuPlanSlot? =
        menuPlanOps.completePlanSlotById(id, loggedMealId, actor, reason, atIso)

    fun skipPlanSlotById(
        id: String,
        actor: HouseholdActor = HouseholdActor.USER,
        reason: String? = null,
        atIso: String = Instant.now().toString(),
    ): MenuPlanSlot? = menuPlanOps.skipPlanSlotById(id, actor, reason, atIso)

    fun reopenPlanSlotById(
        id: String,
        actor: HouseholdActor = HouseholdActor.USER,
        reason: String? = null,
        atIso: String = Instant.now().toString(),
    ): MenuPlanSlot? = menuPlanOps.reopenPlanSlotById(id, actor, reason, atIso)

    fun planEntryById(id: String): MenuPlanSlot? = menuPlan.value.firstOrNull { it.id == id }

    fun planFor(dateIso: String): List<MenuPlanSlot> = menuPlanOps.planFor(dateIso)

    fun getPlan(
        startDateIso: String? = null,
        endDateIso: String? = null,
        limit: Int = MenuPlanOps.DEFAULT_PLAN_LIMIT,
    ): List<MenuPlanSlot> = menuPlanOps.getPlan(startDateIso, endDateIso, limit)

    fun planSlotTitle(slot: MenuPlanSlot): String = menuPlanOps.slotTitle(slot)

    fun computePlanNeeds(
        startDateIso: String? = null,
        endDateIso: String? = null,
    ): List<NeededIngredient> = menuPlanOps.computePlanNeeds(startDateIso, endDateIso)

    fun addPlanNeedsToShoppingList(
        startDateIso: String? = null,
        endDateIso: String? = null,
        actor: HouseholdActor = HouseholdActor.USER,
        reason: String? = null,
        atIso: String = Instant.now().toString(),
        idempotencyKey: String = "",
    ): AddedPlanNeedsResult =
        menuPlanOps.addPlanNeeds(startDateIso, endDateIso, actor, reason, atIso, idempotencyKey)

    fun removeItem(
        itemId: String,
        actor: HouseholdActor = HouseholdActor.USER,
        reason: String? = null,
        atIso: String = Instant.now().toString(),
    ): ShoppingItem? = shoppingOps.removeItem(itemId, actor, reason, atIso)

    fun returnShoppingItem(
        itemId: String,
        actor: HouseholdActor = HouseholdActor.USER,
        reason: String? = null,
        atIso: String = Instant.now().toString(),
    ): ShoppingItem? = shoppingOps.returnItem(itemId, actor, reason, atIso)

    /**
     * Removes every purchased item in one write, mirroring how [removeItem] flows
     * repository → store mutation + journal append (one [ChangeOp.RemoveItem] per
     * item). A rollback to the first entry this appends inverts all of them, so the
     * Undo snackbar restores the whole cleared batch. Returns how many items were
     * removed.
     */
    fun clearPurchasedItems(
        actor: HouseholdActor = HouseholdActor.USER,
        reason: String? = null,
        atIso: String = Instant.now().toString(),
    ): Int = shoppingOps.clearPurchased(actor, reason, atIso)

    fun reorderActiveShoppingItems(orderedIds: List<String>): Boolean =
        shoppingOps.reorderActive(orderedIds)

    fun mergeProducts(
        sourceId: String,
        targetId: String,
        actor: HouseholdActor = HouseholdActor.USER,
        reason: String? = null,
        atIso: String = Instant.now().toString(),
    ): Boolean = productOps.mergeProducts(sourceId, targetId, actor, reason, atIso)

    suspend fun rollbackTo(entryId: String): RollbackResult = journalOps.rollbackTo(entryId)

    /** Inverts exactly the journal window in (afterSeq, throughSeq] (one action's batch). */
    suspend fun rollbackRange(afterSeq: Long, throughSeq: Long): RollbackResult =
        journalOps.rollbackRange(afterSeq, throughSeq)

    suspend fun awaitReady() = store.awaitReady()

    /**
     * Re-attempts any failed pending write now instead of waiting out the retry
     * backoff (the failed-write banner calls this): the store re-drives its pending
     * queue and drains it inside this call, and a successful drain clears
     * [lastWriteFailed] on its own — there is no separate flag to reset.
     */
    suspend fun retryWrite() = store.retryWrite()

    fun productById(id: String): Product? = store.products.value.firstOrNull { it.id == id }

    fun recipeById(id: String): Recipe? = store.recipes.value.firstOrNull { it.id == id }

    fun zone(): ZoneId = zone.invoke()

    companion object {
        fun normalizeProductName(raw: String): String =
            raw.trim().lowercase().replace(Regex("\\s+"), " ")

        fun comparableUnits(a: String?, b: String?): Boolean = Units.compatible(a, b)

        /** Integers print bare; fractions keep two decimals with trailing zeros trimmed.
         *  [locale] only affects the separator and digit shapes: UI call sites pass
         *  `app.frank.ui.uiLocale()` because the household screens are localized,
         *  while coach/tool text keeps the [Locale.US] default so it stays ASCII.
         *  Delegates to the shared formatter, so the rounding and zero trimming are
         *  the app's, not a second implementation's.
         *
         *  A non-finite quantity keeps the explicit machine token (`NaN`,
         *  `Infinity`): tool text must say what it got, not show the UI's "no
         *  value" placeholder. */
        fun formatQuantity(q: Double, locale: Locale = Locale.US): String {
            if (!q.isFinite()) return q.toString()
            return app.frank.nutrition.formatQuantity(q, locale, decimals = 2)
        }

        /** UI-side ceilings for shopping-item text fields (names, units). */
        const val MAX_ITEM_NAME_CHARS = 200
        const val MAX_UNIT_CHARS = 50
    }
}

/** Reason guard for coach changes: a coach write must carry one. A user's own reason
 *  is kept only where ops journal it ([keepUserReason]); the rest drop it. */
internal fun changeReason(
    actor: HouseholdActor,
    reason: String?,
    keepUserReason: Boolean
): String? {
    require(actor != HouseholdActor.COACH || !reason.isNullOrBlank()) { "coach changes require a reason" }
    return when {
        actor == HouseholdActor.COACH -> reason?.trim()
        keepUserReason -> reason?.trim()?.ifEmpty { null }
        else -> null
    }
}
