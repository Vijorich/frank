package app.frank.household

import app.frank.tools.ToolSchemas
import app.frank.tools.str
import kotlinx.serialization.json.JsonObject

class NeededIngredientsTools(private val repo: HouseholdRepository) {

    val tools: List<HouseholdTool> = listOf(
        GetNeededIngredients(), AddNeededToShoppingList(),
    )

    private fun neededOrThrow(recipeId: String): Pair<Recipe, List<NeededIngredient>> {
        val recipe = repo.recipeById(recipeId)
            ?: throw IllegalArgumentException("No recipe found: $recipeId.")
        return recipe to (repo.computeNeededIngredients(recipeId) ?: throw IllegalArgumentException(
            "No recipe found: $recipeId."
        ))
    }

    /** The shared read shape: one line per product/unit with required, covered and shortfall amounts. */
    private fun neededSummary(what: String, needed: List<NeededIngredient>): String =
        "$what needs (${needed.size}):\n" + needed.joinToString("\n") { line ->
            val status = when {
                line.onList -> "already fully on the Shopping list"
                line.coveredQuantity > 1e-9 ->
                    "on the Shopping list ${qtyText(line.coveredQuantity, line.unit)}; " +
                        "short ${qtyText(line.shortfallQuantity, line.unit)}"
                else -> "not on the Shopping list; short ${qtyText(line.shortfallQuantity, line.unit)}"
            }
            "- ${line.productName} · need ${qtyText(line.quantity, line.unit)} · $status [product: ${line.productId}]"
        }

    private fun JsonObject.scope(): Triple<String?, String?, String?> = Triple(
        str("recipe_id")?.trim()?.ifEmpty { null },
        str("start_date")?.trim()?.ifEmpty { null },
        str("end_date")?.trim()?.ifEmpty { null },
    )

    private fun requireScope(recipeId: String?, start: String?, end: String?) {
        require(recipeId == null || (start == null && end == null)) {
            "pass either recipe_id or a start_date/end_date plan range, not both"
        }
        if (start != null) require(isDayKey(start)) { "start_date must be YYYY-MM-DD: $start" }
        if (end != null) require(isDayKey(end)) { "end_date must be YYYY-MM-DD: $end" }
    }

    /** The added rows' ids, so the model can update or remove exactly those rows. */
    private fun addedIds(result: HouseholdRepository.AddedIngredientsResult): String {
        val ids = result.added.map { it.item.id }.distinct()
        return if (ids.isEmpty()) "" else " [items: ${ids.joinToString(", ")}]"
    }

    /** Auto-idempotency includes the current requirement and shortfall: replaying an
     *  unchanged call is absorbed, while growing the plan/range produces a new key
     *  and tops up the list (even when the shortfall digit itself is unchanged). */
    private fun shortfallSignature(lines: List<NeededIngredient>): String =
        lines.filter { it.shortfallQuantity > 1e-9 }
            .sortedWith(compareBy({ it.productId }, { Units.key(it.unit) }))
            .joinToString(";") { line ->
                "${line.productId}|${Units.key(line.unit)}|" +
                    "${HouseholdRepository.formatQuantity(line.quantity)}|" +
                    HouseholdRepository.formatQuantity(line.shortfallQuantity)
            }

    private inner class GetNeededIngredients : HouseholdTool {
        override val name = "get_needed_ingredients"
        override val def = def(
            "get_needed_ingredients",
            "Read what a saved Recipe or the Menu plan needs: every ingredient with its amount and whether it is " +
                "already on the active Shopping list, so nothing is double-bought. One scope per call: recipe_id " +
                "covers a saved Recipe's ingredients; start_date and end_date cover the Menu plan in that range, " +
                "aggregated per product, and either bound may be omitted; with no scope arguments the whole Menu " +
                "plan is read. Nothing is added; use add_needed_to_shopping_list with the same scope to stock the " +
                "list. " + ToolSchemas.PLAN_SEMANTICS_DESC,
            ToolSchemas.obj(
                "recipe_id" to ToolSchemas.str(ToolSchemas.RECIPE_ID_SCOPE_DESC),
                "start_date" to ToolSchemas.str(ToolSchemas.PLAN_START_DESC),
                "end_date" to ToolSchemas.str(ToolSchemas.PLAN_END_DESC),
            ),
        )

        override suspend fun execute(args: JsonObject): HouseholdToolResult {
            val (recipeId, start, end) = args.scope()
            requireScope(recipeId, start, end)
            if (recipeId != null) {
                val (recipe, needed) = neededOrThrow(recipeId)
                if (needed.isEmpty()) {
                    return HouseholdToolResult("«${recipe.title}» has no known ingredients.")
                }
                return HouseholdToolResult(neededSummary("«${recipe.title}»", needed))
            }
            val needed = repo.computePlanNeeds(startDateIso = start, endDateIso = end)
            if (needed.isEmpty()) {
                return HouseholdToolResult(
                    if (start == null && end == null) {
                        "«Menu plan» needs nothing."
                    } else {
                        "«Menu plan» needs nothing in that range."
                    },
                )
            }
            return HouseholdToolResult(neededSummary("«Menu plan»", needed))
        }
    }

    private inner class AddNeededToShoppingList : HouseholdTool {
        override val name = "add_needed_to_shopping_list"
        override val def = def(
            "add_needed_to_shopping_list",
            "Add ingredients to the Shopping list in one action, skipping anything already covered by an active " +
                "row. One scope per call: recipe_id covers a saved Recipe's ingredients; start_date and end_date " +
                "cover the Menu plan in that range (either bound may be omitted), and with no scope arguments the " +
                "whole Menu plan is used. Autonomous (no confirmation needed), but the call MUST carry the reason; " +
                "every generated item names its Recipe or the Menu plan. Amounts merge into active rows for the " +
                "same product instead of duplicating, and the response lists the affected item ids. " +
                ToolSchemas.PLAN_SEMANTICS_DESC,
            ToolSchemas.obj(
                "recipe_id" to ToolSchemas.str(ToolSchemas.RECIPE_ID_SCOPE_DESC),
                "start_date" to ToolSchemas.str(ToolSchemas.PLAN_START_DESC),
                "end_date" to ToolSchemas.str(ToolSchemas.PLAN_END_DESC),
                "reason" to ToolSchemas.str(ToolSchemas.REASON_DESC),
                "idempotency_key" to ToolSchemas.str(ToolSchemas.IDEMPOTENCY_DESC),
                required = listOf("reason"),
            ),
        )

        override suspend fun execute(args: JsonObject): HouseholdToolResult {
            val reason = requireReasonForShopping(args)
            val (recipeId, start, end) = args.scope()
            requireScope(recipeId, start, end)
            val explicitKey = args.str("idempotency_key")?.trim().orEmpty()
            if (recipeId != null) {
                val key = explicitKey.ifEmpty {
                    contentKey(
                        "needed-recipe",
                        recipeId,
                        shortfallSignature(repo.computeNeededIngredients(recipeId).orEmpty()),
                    )
                }
                val result = repo.addRecipeIngredientsToShoppingList(
                    recipeId = recipeId,
                    actor = HouseholdActor.COACH,
                    reason = reason,
                    idempotencyKey = key,
                ) ?: throw IllegalArgumentException("No recipe found: $recipeId.")
                if (result.allOnList) {
                    return HouseholdToolResult(
                        "Nothing to add: everything for «${result.recipeTitle}» is already on the Shopping list.",
                    )
                }
                if (result.deduplicatedCount == result.added.size && result.added.isNotEmpty()) {
                    return HouseholdToolResult(
                        "Already added (idempotent replay) for «${result.recipeTitle}»: nothing changed.",
                    )
                }
                return HouseholdToolResult(
                    "Shopping list updated for «${result.recipeTitle}»: " +
                        "${result.newCount} new, ${result.mergedCount} merged into existing rows " +
                        "(reason: $reason)." + addedIds(result),
                )
            }
            val key = explicitKey.ifEmpty {
                contentKey(
                    "needed-plan",
                    start,
                    end,
                    shortfallSignature(repo.computePlanNeeds(start, end)),
                )
            }
            val result = repo.addPlanNeedsToShoppingList(
                startDateIso = start,
                endDateIso = end,
                actor = HouseholdActor.COACH,
                reason = reason,
                idempotencyKey = key,
            )
            if (result.allOnList) {
                return HouseholdToolResult(
                    if (start == null && end == null) {
                        "Nothing to add: the Menu plan needs nothing beyond what is already on the Shopping list " +
                            "(completed meals are not shopped for again)."
                    } else {
                        "Nothing to add: the Menu plan in that range needs nothing beyond what is already on the " +
                            "Shopping list (completed meals are not shopped for again)."
                    },
                )
            }
            if (result.deduplicatedCount == result.added.size && result.added.isNotEmpty()) {
                return HouseholdToolResult(
                    "Already added (idempotent replay) for the Menu plan: nothing changed.",
                )
            }
            val ids = result.added.map { it.item.id }.distinct()
            return HouseholdToolResult(
                "Shopping list updated for the Menu plan: " +
                    "${result.newCount} new, ${result.mergedCount} merged into existing rows " +
                    "(reason: $reason)." +
                    (if (ids.isEmpty()) "" else " [items: ${ids.joinToString(", ")}]"),
            )
        }
    }
}
