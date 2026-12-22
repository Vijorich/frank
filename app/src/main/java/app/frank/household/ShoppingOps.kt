package app.frank.household

import java.util.UUID

internal class ShoppingOps(
    private val store: HouseholdStore,
    private val journalOps: JournalOps,
) {
    private val productOps = ProductOps(store, journalOps)

    fun addItem(
        name: String,
        quantity: Double,
        unit: String?,
        actor: HouseholdActor,
        reason: String?,
        atIso: String,
        idempotencyKey: String,
    ): HouseholdRepository.AddedItem {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "product name must not be blank" }
        require(quantity > 0.0 && quantity.isFinite()) { "quantity must be positive" }
        val effectiveReason = changeReason(actor, reason, keepUserReason = true)

        if (idempotencyKey.isNotEmpty()) {
            val replay = store.shoppingItems.value.firstOrNull {
                it.idempotencyKey == idempotencyKey && !it.isPurchased
            }
            if (replay != null) {
                val product = store.products.value.firstOrNull { it.id == replay.productId }
                if (product != null) {
                    return HouseholdRepository.AddedItem(
                        item = replay,
                        product = product,
                        createdProduct = false,
                        mergedIntoExisting = false,
                        deduplicated = true,
                        mergeHint = null,
                    )
                }
                // Orphaned replay row (product gone — e.g. a foreign backup restored
                // via replaceAll without referential integrity): fall through to the
                // normal add instead of crashing the caller.
            }
        }

        val normalized = HouseholdRepository.normalizeProductName(name)
        val existing = productOps.byNormalizedName(normalized)
        if (existing != null) {
            val incomingUnit = unit?.trim()?.ifEmpty { null } ?: existing.defaultUnit
            val active = store.shoppingItems.value.firstOrNull { item ->
                if (item.isPurchased || item.productId != existing.id) return@firstOrNull false
                val itemUnit = item.unit?.trim()?.ifEmpty { null } ?: existing.defaultUnit
                HouseholdRepository.comparableUnits(itemUnit, incomingUnit)
            }
            if (active != null) {
                // Compatible units may still differ in scale (g/kg, ml/l): convert
                // the incoming amount into the active row's effective unit before
                // merging. A missing unit inherits the product default on both sides.
                val fromUnit = incomingUnit
                val toUnit = active.unit?.trim()?.ifEmpty { null } ?: existing.defaultUnit
                val converted = Units.convert(quantity, fromUnit, toUnit) ?: quantity
                val bumped = active.copy(
                    quantity = active.quantity + converted,
                    idempotencyKey = idempotencyKey.ifEmpty { active.idempotencyKey },
                )
                store.updateShoppingItems { list -> list.map { if (it.id == active.id) bumped else it } }
                journalOps.append(
                    actor = actor,
                    reason = effectiveReason,
                    op = ChangeOp.UpdateItemQuantity(
                        itemId = active.id,
                        productName = existing.name,
                        oldQuantity = active.quantity,
                        newQuantity = bumped.quantity,
                        oldUnit = active.unit,
                        newUnit = active.unit,
                    ),
                    atIso = atIso,
                )
                return HouseholdRepository.AddedItem(
                    bumped,
                    existing,
                    createdProduct = false,
                    mergedIntoExisting = true,
                    deduplicated = false,
                    mergeHint = null
                )
            }
            val item =
                newItem(existing.id, quantity, unit, effectiveReason, actor, atIso, idempotencyKey)
            store.updateShoppingItems { it + item }
            journalOps.append(
                actor,
                effectiveReason,
                ChangeOp.AddItem(item, existing.name, newProduct = null),
                atIso
            )
            return HouseholdRepository.AddedItem(
                item,
                existing,
                createdProduct = false,
                mergedIntoExisting = false,
                deduplicated = false,
                mergeHint = null
            )
        }

        val hint = productOps.lookAlike(normalized)
        val product = productOps.create(name, defaultUnit = unit, atIso = atIso)
        val item =
            newItem(product.id, quantity, unit, effectiveReason, actor, atIso, idempotencyKey)
        store.updateShoppingItems { it + item }
        journalOps.append(
            actor,
            effectiveReason,
            ChangeOp.AddItem(item, product.name, newProduct = product),
            atIso
        )
        return HouseholdRepository.AddedItem(
            item,
            product,
            createdProduct = true,
            mergedIntoExisting = false,
            deduplicated = false,
            mergeHint = hint
        )
    }

    fun updateItemQuantity(
        itemId: String,
        quantity: Double,
        unit: String?,
        actor: HouseholdActor,
        reason: String?,
        atIso: String,
    ): ShoppingItem? {
        require(quantity > 0.0 && quantity.isFinite()) { "quantity must be positive" }
        val effectiveReason = changeReason(actor, reason, keepUserReason = true)
        val item = store.shoppingItems.value.firstOrNull { it.id == itemId && !it.isPurchased }
            ?: return null
        if (item.quantity == quantity && item.unit == unit) return item
        val updated = item.copy(quantity = quantity, unit = unit)
        store.updateShoppingItems { list -> list.map { if (it.id == itemId) updated else it } }
        journalOps.append(
            actor = actor,
            reason = effectiveReason,
            op = ChangeOp.UpdateItemQuantity(
                itemId = itemId,
                productName = productName(item.productId),
                oldQuantity = item.quantity,
                newQuantity = quantity,
                oldUnit = item.unit,
                newUnit = unit,
            ),
            atIso = atIso,
        )
        return updated
    }

    fun purchaseItem(
        itemId: String,
        actor: HouseholdActor,
        reason: String?,
        atIso: String
    ): ShoppingItem? {
        val effectiveReason = changeReason(actor, reason, keepUserReason = true)
        val item = store.shoppingItems.value.firstOrNull { it.id == itemId && !it.isPurchased }
            ?: return null
        val purchased = item.copy(purchasedAtIso = atIso)
        store.updateShoppingItems { list -> list.map { if (it.id == itemId) purchased else it } }
        journalOps.append(
            actor = actor,
            reason = effectiveReason,
            op = ChangeOp.PurchaseItem(
                itemId = itemId,
                productName = productName(item.productId),
                purchasedAtIso = atIso
            ),
            atIso = atIso,
        )
        return purchased
    }

    /** Removes every purchased item in one write (one ChangeOp.RemoveItem per
     *  item); a journal rollback to the first appended entry inverts the whole
     *  batch. Returns how many items were removed. */
    fun clearPurchased(actor: HouseholdActor, reason: String?, atIso: String): Int {
        val effectiveReason = changeReason(actor, reason, keepUserReason = true)
        val purchased = store.shoppingItems.value.filter { it.isPurchased }
        if (purchased.isEmpty()) return 0
        // O(1) per-item product lookup: products grows unboundedly, a firstOrNull
        // scan per item is O(items x products).
        val productsById = store.products.value.associateBy { it.id }
        val removedIds = purchased.mapTo(mutableSetOf()) { it.id }
        store.updateShoppingItems { list -> list.filterNot { it.id in removedIds } }
        purchased.forEach { item ->
            journalOps.append(
                actor = actor,
                reason = effectiveReason,
                op = ChangeOp.RemoveItem(
                    item = item,
                    productName = productsById[item.productId]?.name ?: ""
                ),
                atIso = atIso,
            )
        }
        return purchased.size
    }

    /**
     * Applies a requested active-item order. Ids the request does not know about —
     * an item a concurrent writer added while the user was still dragging — are kept
     * (appended after the requested ones) instead of discarding the whole reorder and
     * snapping the rows back. Returns true when the stored order changed.
     */
    fun reorderActive(orderedIds: List<String>): Boolean {
        val actives = store.shoppingItems.value.filter { !it.isPurchased }
        if (actives.isEmpty()) return false
        val activeIds = actives.mapTo(mutableSetOf()) { it.id }
        val known = orderedIds.filter { it in activeIds }.distinct()
        val knownIds = known.toSet()
        val order = known + actives.sortedWith(ActiveShoppingOrder).map { it.id }
            .filterNot { it in knownIds }
        val indexById = order.withIndex().associate { it.value to it.index }
        if (actives.all { it.sortIndex == indexById[it.id] }) return false
        val updated = store.shoppingItems.value.map { item ->
            if (item.isPurchased || !indexById.containsKey(item.id)) item
            else {
                val idx = indexById.getValue(item.id)
                if (item.sortIndex == idx) item else item.copy(sortIndex = idx)
            }
        }
        store.updateShoppingItems { updated }
        return true
    }

    fun removeItem(
        itemId: String,
        actor: HouseholdActor,
        reason: String?,
        atIso: String
    ): ShoppingItem? {
        val effectiveReason = changeReason(actor, reason, keepUserReason = true)
        // Purchased rows are removable too: they are still journaled rows, and the
        // undo restores the exact (purchased) row.
        val item = store.shoppingItems.value.firstOrNull { it.id == itemId } ?: return null
        store.updateShoppingItems { list -> list.filterNot { it.id == itemId } }
        journalOps.append(
            actor = actor,
            reason = effectiveReason,
            op = ChangeOp.RemoveItem(item = item, productName = productName(item.productId)),
            atIso = atIso,
        )
        return item
    }

    fun returnItem(
        itemId: String,
        actor: HouseholdActor,
        reason: String?,
        atIso: String,
    ): ShoppingItem? {
        val effectiveReason = changeReason(actor, reason, keepUserReason = true)
        val item = store.shoppingItems.value.firstOrNull { it.id == itemId && it.isPurchased }
            ?: return null
        val restored = item.copy(purchasedAtIso = null, sortIndex = nextSortIndex())
        store.updateShoppingItems { list -> list.map { if (it.id == itemId) restored else it } }
        journalOps.append(
            actor = actor,
            reason = effectiveReason,
            op = ChangeOp.ReturnItem(
                itemId = itemId,
                productName = productName(item.productId),
                purchasedAtIso = item.purchasedAtIso,
                returnedAtIso = atIso,
            ),
            atIso = atIso,
        )
        return restored
    }

    private fun productName(productId: String): String =
        store.products.value.firstOrNull { it.id == productId }?.name ?: ""

    private fun newItem(
        productId: String,
        quantity: Double,
        unit: String?,
        reason: String?,
        actor: HouseholdActor,
        atIso: String,
        idempotencyKey: String,
    ) = ShoppingItem(
        id = UUID.randomUUID().toString(),
        productId = productId,
        quantity = quantity,
        unit = unit,
        reason = reason,
        addedBy = actor,
        createdAtIso = atIso,
        idempotencyKey = idempotencyKey,
        sortIndex = nextSortIndex(),
    )

    private fun nextSortIndex(): Int =
        (store.shoppingItems.value.maxOfOrNull { it.sortIndex } ?: -1) + 1
}
