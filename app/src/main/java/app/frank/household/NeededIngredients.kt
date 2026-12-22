package app.frank.household

/**
 * An ingredient a recipe (or the menu plan) needs, aggregated per product and
 * compatible unit. `onList` now means the active Shopping list fully covers the
 * required amount; partial coverage leaves a positive [shortfallQuantity], which
 * is what add-time writes. Coverage is quantity-aware, never a row-exists flag.
 */
data class NeededIngredient(
    val productId: String,
    val productName: String,
    /** Required amount in [unit]. */
    val quantity: Double,
    val unit: String?,
    /** True when active Shopping-list rows cover the full required amount. */
    val onList: Boolean,
    /** Active Shopping-list amount converted to [unit] (may exceed [quantity]). */
    val coveredQuantity: Double = 0.0,
    /** Amount still missing, in [unit]; zero when fully covered. */
    val shortfallQuantity: Double = quantity,
)

internal fun computeNeededIngredients(
    ingredients: List<RecipeIngredient>,
    products: List<Product>,
    shoppingItems: List<ShoppingItem>,
): List<NeededIngredient> {
    if (ingredients.isEmpty()) return emptyList()
    val byId = products.associateBy { it.id }
    val activeByProduct = shoppingItems
        .filter { !it.isPurchased }
        .groupBy { it.productId }

    data class Row(
        val product: Product,
        var quantity: Double,
        val unit: String?,
    )

    val rows = mutableListOf<Row>()
    for (ingredient in ingredients) {
        val product = byId[ingredient.productId] ?: continue
        // A missing unit is the product's default unit when the catalog defines one;
        // both aggregation and coverage resolve that effective unit identically.
        val effectiveUnit = ingredient.unit?.trim()?.ifEmpty { null } ?: product.defaultUnit
        val existing = rows.firstOrNull {
            it.product.id == product.id && Units.compatible(it.unit, effectiveUnit)
        }
        if (existing == null) {
            rows += Row(product, ingredient.quantity, effectiveUnit)
        } else {
            val converted = Units.convert(ingredient.quantity, effectiveUnit, existing.unit)
                ?: ingredient.quantity
            existing.quantity += converted
        }
    }
    return rows.map { row ->
        val needUnit = row.unit
        val covered = activeByProduct[row.product.id].orEmpty().sumOf { item ->
            val itemUnit = item.unit?.trim()?.ifEmpty { null } ?: row.product.defaultUnit
            Units.convert(item.quantity, itemUnit, needUnit) ?: 0.0
        }
        val shortfall = (row.quantity - covered).coerceAtLeast(0.0)
        NeededIngredient(
            productId = row.product.id,
            productName = row.product.name,
            quantity = row.quantity,
            unit = row.unit,
            onList = shortfall <= 1e-9,
            coveredQuantity = covered,
            shortfallQuantity = if (shortfall <= 1e-9) 0.0 else shortfall,
        )
    }
}

internal class NeededIngredientsOps(
    private val store: HouseholdStore,
    private val shoppingOps: ShoppingOps,
) {
    fun compute(recipeId: String): List<NeededIngredient>? {
        val recipe = store.recipes.value.firstOrNull { it.id == recipeId } ?: return null
        return computeNeededIngredients(
            recipe.ingredients,
            store.products.value,
            store.shoppingItems.value
        )
    }

    fun addToShoppingList(
        recipeId: String,
        actor: HouseholdActor,
        reason: String?,
        atIso: String,
        idempotencyKey: String,
    ): HouseholdRepository.AddedIngredientsResult? {
        val recipe = store.recipes.value.firstOrNull { it.id == recipeId } ?: return null
        val effectiveReason = changeReason(actor, reason, keepUserReason = true)
        val needed = computeNeededIngredients(
            recipe.ingredients,
            store.products.value,
            store.shoppingItems.value
        )
            .filter { it.shortfallQuantity > 1e-9 }
        if (needed.isEmpty()) {
            return HouseholdRepository.AddedIngredientsResult(
                recipeTitle = recipe.title,
                added = emptyList(),
                allOnList = true,
            )
        }
        val added = needed.map { line ->
            shoppingOps.addItem(
                name = line.productName,
                quantity = line.shortfallQuantity,
                unit = line.unit,
                actor = actor,
                reason = itemReason(effectiveReason, recipe.title),
                atIso = atIso,
                idempotencyKey = if (idempotencyKey.isEmpty()) "" else {
                    "$idempotencyKey:${line.productId}:${Units.key(line.unit)}"
                },
            )
        }
        return HouseholdRepository.AddedIngredientsResult(
            recipeTitle = recipe.title,
            added = added,
            allOnList = false,
        )
    }

    private fun itemReason(provided: String?, recipeTitle: String): String {
        val base = provided ?: return recipeTitle
        return if (base.contains(recipeTitle, ignoreCase = true)) base else "$base · $recipeTitle"
    }
}
