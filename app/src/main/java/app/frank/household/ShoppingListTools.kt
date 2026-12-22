package app.frank.household

import app.frank.tools.ToolSchemas
import app.frank.tools.d
import app.frank.tools.requireStr
import app.frank.tools.str
import app.frank.widgetpayload.ShoppingListPayload
import app.frank.widgetpayload.toStructuredContent
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

class ShoppingListTools(private val repo: HouseholdRepository) {

    val tools: List<HouseholdTool> = listOf(
        GetShoppingList(), AddShoppingItem(), UpdateShoppingItem(),
        SetShoppingItemPurchased(), RemoveShoppingItem(), ClearPurchasedItems(),
        MergeShoppingProducts(), SearchProducts(),
    )

    private fun unitOf(args: JsonObject): String? = args.str("unit")?.trim()?.ifEmpty { null }

    private fun boolOf(args: JsonObject, key: String): Boolean? =
        (args[key] as? JsonPrimitive)?.let { it.booleanOrNull ?: it.contentOrNull?.toBooleanStrictOrNull() }

    private fun requireBool(args: JsonObject, key: String): Boolean =
        boolOf(args, key) ?: throw IllegalArgumentException("Missing required field: $key")

    private fun activeItems(): List<ShoppingItem> = repo.shoppingItems.value
        .filter { !it.isPurchased }
        .sortedBy { it.createdAtIso }

    private fun purchasedItems(): List<ShoppingItem> = repo.shoppingItems.value
        .filter { it.isPurchased }
        .sortedBy { it.purchasedAtIso ?: it.createdAtIso }

    private fun countText(count: Int, singular: String): String =
        "$count $singular${if (count == 1) "" else "s"}"

    private fun itemLine(item: ShoppingItem, product: Product?, markPurchased: Boolean): String {
        val who = if (item.addedBy == HouseholdActor.COACH) {
            "added by the coach, reason: " + item.reason.orEmpty()
        } else {
            "added by you"
        }
        val name = (product?.name ?: "") + if (markPurchased) " (purchased)" else ""
        return "- " + name + " · " + qtyText(item.quantity, item.unit ?: product?.defaultUnit) +
            " · $who [item: ${item.id} | product: ${item.productId}]"
    }

    private inner class GetShoppingList : HouseholdTool {
        override val name = "get_shopping_list"
        override val def = def(
            "get_shopping_list",
            "Read the Shopping list: every item with its id, product, quantity, who added it and, for " +
                "coach-added items, the reason it appeared. scope defaults to the active (not yet Purchased) " +
                "rows; pass \"all\" for both or \"purchased\" for only the bought rows. The result renders a " +
                "shopping-list card previewing the active items, even when scope returns bought rows. Use the item " +
                "ids for update_shopping_item, set_shopping_item_purchased and remove_shopping_item.",
            ToolSchemas.obj(
                "scope" to ToolSchemas.str(
                    "active (default): not yet Purchased; all: both; purchased: only the bought rows",
                    enum = listOf("active", "all", "purchased"),
                ),
            ),
        )

        override suspend fun execute(args: JsonObject): HouseholdToolResult {
            val scope = args.str("scope")?.trim()?.lowercase()?.ifEmpty { null } ?: "active"
            if (scope !in SHOPPING_SCOPES) {
                throw IllegalArgumentException(
                    "Unknown scope: ${args.str("scope")}. Expected one of: " + SHOPPING_SCOPES.joinToString(", ") + ".",
                )
            }
            val products = repo.products.value
            val active = if (scope == "purchased") emptyList() else activeItems()
            val purchased = if (scope == "active") emptyList() else purchasedItems()
            val total = active.size + purchased.size
            val text = if (total == 0) {
                when (scope) {
                    "purchased" -> "No purchased items on the Shopping list."
                    "all" -> "The Shopping list is empty."
                    else -> "The Shopping list is empty."
                }
            } else {
                "Shopping list ($total):\n" +
                    (active + purchased).joinToString("\n") { item ->
                        val product = products.firstOrNull { it.id == item.productId }
                        itemLine(item, product, markPurchased = item.isPurchased)
                    }
            }
            // Names preview the ACTIVE list only, like the card's live path: a
            // scope="all"/"purchased" call must not list bought items as to-buy.
            val names = active.take(3).mapNotNull { item -> repo.productById(item.productId)?.name }
            return HouseholdToolResult(
                text = text,
                widgetUri = app.frank.chatwidgets.BundledWidgetUris.SHOPPING_LIST_WIDGET_URI,
                structuredContent = ShoppingListPayload(
                    activeCount = active.size,
                    names = names,
                ).toStructuredContent(),
            )
        }
    }

    private inner class AddShoppingItem : HouseholdTool {
        override val name = "add_shopping_item"
        override val def = def(
            "add_shopping_item",
            "Add one or more items to the household Shopping list in one call. Autonomous (no confirmation " +
                "needed), but the call MUST carry the single reason the items are needed; the user sees it on " +
                "each row. An item whose product is already on the list is summed into its active row instead " +
                "of duplicated. When a name only looks like an existing product, the response says so: point it " +
                "out to the user and merge only with their explicit confirmation.",
            ToolSchemas.obj(
                "items" to ToolSchemas.arr(
                    "Items to add (1..$MAX_BATCH): each with a product name and optional quantity/unit",
                    shoppingItemSchema(),
                ),
                "reason" to ToolSchemas.str(ToolSchemas.REASON_DESC),
                "idempotency_key" to ToolSchemas.str(ToolSchemas.IDEMPOTENCY_DESC),
                required = listOf("items", "reason"),
            ),
        )

        override suspend fun execute(args: JsonObject): HouseholdToolResult {
            val reason = requireReasonForShopping(args)
            val raw = args["items"] as? JsonArray
                ?: throw IllegalArgumentException("Missing required field: items")
            val requests = parseBatch(raw, "items", MAX_BATCH) { element, label ->
                val obj = element as? JsonObject
                    ?: throw IllegalArgumentException("$label must be an object")
                AddRequest(
                    name = obj.str("name")?.takeIf { it.isNotBlank() }
                        ?: throw IllegalArgumentException("$label: missing required field: name"),
                    quantity = obj.d("quantity")?.let { bounded(it) } ?: 1.0,
                    unit = obj.str("unit")?.trim()?.ifEmpty { null },
                )
            }
            val explicitKey = args.str("idempotency_key")?.trim().orEmpty()
            val results = requests.mapIndexed { index, request ->
                val normalized = HouseholdRepository.normalizeProductName(request.name)
                val key = if (explicitKey.isEmpty()) {
                    // The index keeps two identical lines inside one batch summing into
                    // each other instead of replaying; a replay of the same call keeps
                    // the same order, so the keys still match.
                    contentKey("shopping", index, normalized, request.quantity, request.unit)
                } else {
                    "$explicitKey:$index:$normalized"
                }
                repo.addItem(
                    name = request.name,
                    quantity = request.quantity,
                    unit = request.unit,
                    actor = HouseholdActor.COACH,
                    reason = reason,
                    idempotencyKey = key,
                )
            }
            val lines = results.joinToString("\n") { result -> addResultLine(result, reason) }
            val hints = results.flatMap { result ->
                listOfNotNull(result.mergeHint?.let { "the name looks similar to the existing product «${it.name}» [product: ${it.id}]" })
            }.distinct()
            val hint = if (hints.isEmpty()) "" else {
                "\n\nNote: " + hints.joinToString("; ") + ". " +
                    "If they are the same thing, tell the user; merge only with their explicit confirmation " +
                    "(merge_shopping_products)."
            }
            return HouseholdToolResult(lines + hint)
        }

        private fun addResultLine(result: HouseholdRepository.AddedItem, reason: String): String {
            val product = result.product
            return when {
                result.deduplicated ->
                    "Already on the Shopping list (idempotent replay): ${product.name}; nothing changed. " +
                        "[item: ${result.item.id}]"

                result.mergedIntoExisting ->
                    "${product.name} was already on the Shopping list; summed into the active row " +
                        "(now ${qtyText(result.item.quantity, result.item.unit ?: product.defaultUnit)}). " +
                        "[item: ${result.item.id}]"

                else ->
                    "Added to the Shopping list: ${product.name} · " +
                        qtyText(result.item.quantity, result.item.unit ?: product.defaultUnit) +
                        " (reason: $reason). [item: ${result.item.id}]" +
                        (if (result.createdProduct) " New product created." else "")
            }
        }
    }

    private inner class UpdateShoppingItem : HouseholdTool {
        override val name = "update_shopping_item"
        override val def = def(
            "update_shopping_item",
            "Change the quantity (and unit) of an active Shopping-list item. Autonomous: no confirmation needed. " +
                "Pass the item id from get_shopping_list; pass unit explicitly to change it, or null to clear it.",
            ToolSchemas.obj(
                "item_id" to ToolSchemas.str("The Shopping-list item id to update"),
                "quantity" to ToolSchemas.num(
                    "New quantity (default: keep the current one)",
                    exclusiveMinimum = 0.0,
                    maximum = MAX_QUANTITY
                ),
                "unit" to ToolSchemas.nullableStr("New unit; null clears it back to a plain count / the product default"),
                "reason" to ToolSchemas.str(
                    "Why the quantity changed: the user sees the reason on the item",
                ),
                required = listOf("item_id", "reason"),
            ),
        )

        override suspend fun execute(args: JsonObject): HouseholdToolResult {
            val reason = requireReasonForShopping(args)
            val itemId = requireStr(args, "item_id")
            val item = repo.shoppingItems.value.firstOrNull { it.id == itemId }
                ?: throw IllegalArgumentException("No Shopping-list item found: $itemId.")
            if (item.isPurchased) {
                throw IllegalArgumentException("Item $itemId was already Purchased and left the active list.")
            }
            val product = repo.productById(item.productId)
            val quantity = args.d("quantity")?.let { bounded(it) } ?: item.quantity
            val unit = if (args.containsKey("unit")) unitOf(args) else item.unit
            val oldQty = qtyText(item.quantity, item.unit ?: product?.defaultUnit)
            val newQty = qtyText(quantity, unit ?: product?.defaultUnit)
            if (item.quantity == quantity && item.unit == unit) {
                return HouseholdToolResult("No change: ${product?.name.orEmpty()} is already $oldQty. [item: ${item.id}]")
            }
            repo.updateItemQuantity(item.id, quantity, unit, HouseholdActor.COACH, reason)
            return HouseholdToolResult("Updated ${product?.name.orEmpty()}: $oldQty → $newQty. [item: ${item.id}]")
        }
    }

    private inner class SetShoppingItemPurchased : HouseholdTool {
        override val name = "set_shopping_item_purchased"
        override val def = def(
            "set_shopping_item_purchased",
            "Mark one or more Shopping-list items as Purchased (purchased: true), or return purchased items to " +
                "the active list (purchased: false). Reversible, so no confirmation is needed, but the call MUST " +
                "carry the reason. Use get_shopping_list for the ids; pass scope \"all\" or \"purchased\" to find a " +
                "bought item's id.",
            ToolSchemas.obj(
                "item_ids" to ToolSchemas.arr(
                    "Shopping-list item ids (1..$MAX_BATCH)",
                    ToolSchemas.str("A Shopping-list item id"),
                ),
                "purchased" to ToolSchemas.bool(
                    "true marks the items Purchased; false returns purchased items to the active list",
                ),
                "reason" to ToolSchemas.str(ToolSchemas.REASON_DESC),
                required = listOf("item_ids", "purchased", "reason"),
            ),
        )

        override suspend fun execute(args: JsonObject): HouseholdToolResult {
            val reason = requireReasonForShopping(args)
            val purchased = requireBool(args, "purchased")
            val ids = stringBatch(args, "item_ids", MAX_BATCH)
            val atIso = java.time.Instant.now().toString()
            val done = ids.mapIndexed { index, itemId ->
                val item = if (purchased) {
                    repo.purchaseItem(itemId, HouseholdActor.COACH, reason, atIso)
                        ?: throw IllegalArgumentException("item_ids[$index]: no active Shopping-list item found: $itemId")
                } else {
                    repo.returnShoppingItem(itemId, HouseholdActor.COACH, reason, atIso)
                        ?: throw IllegalArgumentException("item_ids[$index]: no purchased Shopping-list item found: $itemId")
                }
                (repo.productById(item.productId)?.name.orEmpty()) to item.id
            }
            val verb = if (purchased) "Purchased" else "Returned to the Shopping list"
            return HouseholdToolResult(
                if (done.size == 1) {
                    "$verb: ${done.single().first}. [item: ${done.single().second}]"
                } else {
                    "$verb ${done.size} items:\n" + done.joinToString("\n") { (name, id) -> "- $name [item: $id]" }
                },
            )
        }
    }

    private inner class RemoveShoppingItem : HouseholdTool {
        override val name = "remove_shopping_item"
        override val def = def(
            "remove_shopping_item",
            "Remove an item from the Shopping list, active or already Purchased. The removal is one reversible " +
                "step: the user can undo it from the Shopping screen's snackbar (the undo journal is session-only), " +
                "so no confirmation is needed. The call MUST carry the reason.",
            ToolSchemas.obj(
                "item_id" to ToolSchemas.str("The Shopping-list item id to remove"),
                "reason" to ToolSchemas.str("Why the item is removed"),
                required = listOf("item_id", "reason"),
            ),
        )

        override suspend fun execute(args: JsonObject): HouseholdToolResult {
            val itemId = requireStr(args, "item_id")
            val item = repo.shoppingItems.value.firstOrNull { it.id == itemId }
                ?: throw IllegalArgumentException("No Shopping-list item found: $itemId")
            val reason = requireReasonForShopping(args)
            val productName = repo.productById(item.productId)?.name.orEmpty()
            repo.removeItem(item.id, HouseholdActor.COACH, reason)
            return HouseholdToolResult(
                "Removed from the Shopping list: $productName" +
                    (if (item.isPurchased) " (it was Purchased)." else "."),
            )
        }
    }

    private inner class ClearPurchasedItems : HouseholdTool {
        override val name = "clear_purchased_items"
        override val def = def(
            "clear_purchased_items",
            "Delete every purchased item from the Shopping list in one action (one undo step for the whole " +
                "batch). DESTRUCTIVE: ask the user first; the call is refused without their confirmation.",
            ToolSchemas.obj(
                "reason" to ToolSchemas.str("Why the purchased items are cleared"),
                "confirm" to ToolSchemas.CONFIRM_DESC,
                required = listOf("reason"),
            ),
        )

        override suspend fun execute(args: JsonObject): HouseholdToolResult {
            // Gate first, then reason: an unconfirmed destructive call is refused
            // (and marked) even when there is nothing to clear.
            requireConfirmed(args, "clearing purchased items from the Shopping list")
            val reason = requireReasonForShopping(args)
            val cleared = repo.clearPurchasedItems(HouseholdActor.COACH, reason)
            return HouseholdToolResult(
                "Cleared ${countText(cleared, "purchased item")} from the Shopping list.",
            )
        }
    }

    private inner class MergeShoppingProducts : HouseholdTool {
        override val name = "merge_shopping_products"
        override val def = def(
            "merge_shopping_products",
            "Merge two products that are actually the same thing: every Shopping-list row, Recipe ingredient and " +
                "Menu-plan slot that references the source moves to the target product, then the source is " +
                "removed. DESTRUCTIVE: ask the user first; the call is refused without their confirmation. Use " +
                "search_products to find the two product ids and where they are used.",
            ToolSchemas.obj(
                "source_product_id" to ToolSchemas.str("The product id to merge AWAY (removed)"),
                "target_product_id" to ToolSchemas.str("The product id to merge INTO (kept)"),
                "reason" to ToolSchemas.str("Why the products are the same"),
                "confirm" to ToolSchemas.CONFIRM_DESC,
                required = listOf("source_product_id", "target_product_id", "reason"),
            ),
        )

        override suspend fun execute(args: JsonObject): HouseholdToolResult {
            // Gate first, then resolve: a stale id must still refuse (and mark) the turn.
            requireConfirmed(args, "merging products")
            val sourceId = requireStr(args, "source_product_id")
            val targetId = requireStr(args, "target_product_id")
            val source = repo.productById(sourceId)
                ?: throw IllegalArgumentException("Product not found: $sourceId.")
            val target = repo.productById(targetId)
                ?: throw IllegalArgumentException("Product not found: $targetId.")
            if (source.id == target.id) throw IllegalArgumentException("Cannot merge a product into itself.")
            val reason = requireReasonForShopping(args)
            val repointedItems = repo.shoppingItems.value.count { it.productId == source.id }
            val repointedIngredients = repo.recipes.value.sumOf { recipe ->
                recipe.ingredients.count { it.productId == source.id }
            }
            val repointedSlots = repo.menuPlan.value.count { it.productId == source.id }
            if (!repo.mergeProducts(source.id, target.id, HouseholdActor.COACH, reason)) {
                throw IllegalArgumentException(
                    "Could not merge «${source.name}» into «${target.name}»: a product changed while the " +
                        "call was running. Read the current products again and retry.",
                )
            }
            val text = if (repointedItems + repointedIngredients + repointedSlots == 0) {
                "Merged «${source.name}» into «${target.name}» (nothing referenced it)."
            } else {
                "Merged «${source.name}» into «${target.name}»: " +
                    "${countText(repointedItems, "item row")}, " +
                    "${countText(repointedIngredients, "recipe ingredient row")}, " +
                    "${countText(repointedSlots, "plan slot")} repointed."
            }
            return HouseholdToolResult(text)
        }
    }

    private inner class SearchProducts : HouseholdTool {
        override val name = "search_products"
        override val def = def(
            "search_products",
            "Resolve a product name to its product id(s) and see where each product is used: Shopping-list rows, " +
                "Recipe ingredients and Menu-plan slots. Use it before set_menu_slot(product_name) or " +
                "merge_shopping_products, or when the user names something that may already exist under a " +
                "slightly different name. Returns exact and look-alike matches.",
            ToolSchemas.obj(
                "query" to ToolSchemas.str("The product name as the user said it"),
                required = listOf("query"),
            ),
        )

        override suspend fun execute(args: JsonObject): HouseholdToolResult {
            val raw = requireStr(args, "query")
            val query = HouseholdRepository.normalizeProductName(raw)
            val products = repo.products.value
            val exact = products.filter { it.normalizedName == query }
            val alike = products
                .mapNotNull { product ->
                    if (product.normalizedName == query) null
                    else ProductOps.lookAlikeScore(query, product.normalizedName)?.let { product to it }
                }
                .sortedBy { it.second }
                .map { it.first }
            val matches = exact + alike
            if (matches.isEmpty()) {
                return HouseholdToolResult("No product matches «${raw.trim()}».")
            }
            val lines = matches.map { product ->
                val usage = productUsage(product.id)
                if (usage.isEmpty()) {
                    "- ${product.name} [product: ${product.id}] · not used anywhere yet"
                } else {
                    "- ${product.name} [product: ${product.id}] · used in " +
                        usage.entries.joinToString(", ") { (where, count) -> "$count $where" }
                }
            }
            return HouseholdToolResult(
                "Products matching «${raw.trim()}» (${matches.size}):\n" + lines.joinToString("\n"),
            )
        }

        /** Where a product is referenced, as human counts for the tool result. */
        private fun productUsage(productId: String): Map<String, Int> {
            val shopping = repo.shoppingItems.value.count { it.productId == productId }
            val recipeHits = repo.recipes.value.count { recipe ->
                recipe.ingredients.any { it.productId == productId }
            }
            val planSlots = repo.menuPlan.value.count { it.productId == productId }
            return buildMap {
                if (shopping > 0) put("Shopping list row${if (shopping == 1) "" else "s"}", shopping)
                if (recipeHits > 0) put("Recipe ingredient${if (recipeHits == 1) "" else "s"}", recipeHits)
                if (planSlots > 0) put("Menu-plan slot${if (planSlots == 1) "" else "s"}", planSlots)
            }
        }
    }

    private data class AddRequest(
        val name: String,
        val quantity: Double,
        val unit: String?,
    )

    private fun shoppingItemSchema(): JsonObject = ToolSchemas.obj(
        "name" to ToolSchemas.str(ToolSchemas.PRODUCT_NAME_DESC),
        "quantity" to ToolSchemas.num(
            "How much to buy (default 1)",
            exclusiveMinimum = 0.0,
            maximum = MAX_QUANTITY,
        ),
        "unit" to ToolSchemas.str(ToolSchemas.UNIT_DESC),
        required = listOf("name"),
    )

    /** Shared bounded-batch parsing with index-named failures. */
    private fun <T> parseBatch(
        raw: JsonArray,
        field: String,
        max: Int,
        parse: (JsonElement, String) -> T,
    ): List<T> {
        if (raw.size !in 1..max) {
            throw IllegalArgumentException("$field must hold between 1 and $max entries: ${raw.size} given")
        }
        return raw.mapIndexed { index, element ->
            val label = "$field[$index]"
            parse(element, label)
        }
    }

    private fun stringBatch(args: JsonObject, field: String, max: Int): List<String> {
        val raw = args[field] as? JsonArray
            ?: throw IllegalArgumentException("Missing required field: $field")
        return parseBatch(raw, field, max) { element, label ->
            (element as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: throw IllegalArgumentException("$label must be a non-blank string")
        }
    }

    companion object {
        /** One batch never holds more entries than this. */
        const val MAX_BATCH = 50

        private val SHOPPING_SCOPES = listOf("active", "all", "purchased")
    }
}
