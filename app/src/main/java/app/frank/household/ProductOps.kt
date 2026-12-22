package app.frank.household

import java.util.UUID

internal class ProductOps(
    private val store: HouseholdStore,
    private val journalOps: JournalOps,
) {
    fun byNormalizedName(normalized: String): Product? =
        store.products.value.firstOrNull { it.normalizedName == normalized }

    fun lookAlike(normalized: String): Product? =
        store.products.value
            .mapNotNull { p ->
                lookAlikeScore(
                    normalized,
                    p.normalizedName
                )?.let { score -> p to score }
            }
            .minByOrNull { it.second }
            ?.first

    fun create(name: String, defaultUnit: String?, atIso: String): Product {
        val product = Product(
            id = UUID.randomUUID().toString(),
            name = name.trim().replace(Regex("\\s+"), " "),
            normalizedName = HouseholdRepository.normalizeProductName(name),
            defaultUnit = defaultUnit,
            createdAtIso = atIso,
        )
        store.updateProducts { it + product }
        return product
    }

    fun mergeProducts(
        sourceId: String,
        targetId: String,
        actor: HouseholdActor,
        reason: String?,
        atIso: String
    ): Boolean {
        val effectiveReason = changeReason(actor, reason, keepUserReason = false)
        val source = store.products.value.firstOrNull { it.id == sourceId } ?: return false
        val target = store.products.value.firstOrNull { it.id == targetId } ?: return false
        if (source.id == target.id) return false
        val repointed = store.shoppingItems.value.filter { it.productId == source.id }.map { it.id }
        val repointedRecipes = store.recipes.value.flatMap { recipe ->
            recipe.ingredients.mapIndexedNotNull { index, ingredient ->
                if (ingredient.productId == source.id) RecipeIngredientRef(
                    recipe.id,
                    index
                ) else null
            }
        }
        val repointedPlan = store.menuPlan.value
            .filter { it.productId == source.id }
            .map { it.id }
        store.updateShoppingItems { list ->
            list.map { item -> if (item.productId == source.id) item.copy(productId = target.id) else item }
        }
        if (repointedRecipes.isNotEmpty()) {
            val byRecipe = repointedRecipes.groupBy { it.recipeId }
            store.updateRecipes { list ->
                list.map { recipe ->
                    val refs = byRecipe[recipe.id] ?: return@map recipe
                    val indices = refs.map { it.ingredientIndex }.toSet()
                    recipe.copy(
                        ingredients = recipe.ingredients.mapIndexed { index, ingredient ->
                            if (index in indices) ingredient.copy(productId = target.id) else ingredient
                        },
                    )
                }
            }
        }
        if (repointedPlan.isNotEmpty()) {
            val ids = repointedPlan.toSet()
            store.updateMenuPlan { list ->
                list.map { slot -> if (slot.id in ids) slot.copy(productId = target.id) else slot }
            }
        }
        store.updateProducts { list -> list.filterNot { it.id == source.id } }
        journalOps.append(
            actor = actor,
            reason = effectiveReason,
            op = ChangeOp.MergeProducts(
                source = source,
                targetId = target.id,
                targetName = target.name,
                repointedItemIds = repointed,
                repointedRecipeIngredients = repointedRecipes,
                repointedPlanSlotIds = repointedPlan,
            ),
            atIso = atIso,
        )
        return true
    }

    companion object {
        fun lookAlikeScore(a: String, b: String): Int? {
            val shorter = if (a.length <= b.length) a else b
            val longer = if (a.length <= b.length) b else a
            if (shorter.length >= 3 && longer.contains(shorter)) return longer.length - shorter.length
            if (shorter.length >= 4) {
                val distance = levenshtein(a, b)
                if (distance <= 2) return distance
            }
            return null
        }

        fun levenshtein(a: String, b: String): Int {
            if (a == b) return 0
            if (a.isEmpty()) return b.length
            if (b.isEmpty()) return a.length
            var prev = IntArray(b.length + 1) { it }
            for (i in 1..a.length) {
                val curr = IntArray(b.length + 1)
                curr[0] = i
                for (j in 1..b.length) {
                    val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                    curr[j] = minOf(curr[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
                }
                prev = curr
            }
            return prev[b.length]
        }
    }
}
