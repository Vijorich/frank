package app.frank.household

import app.frank.nutrition.nf
import app.frank.tools.Arg
import app.frank.tools.ToolSchemas
import app.frank.tools.arg
import app.frank.tools.d
import app.frank.tools.i
import app.frank.tools.requireStr
import app.frank.tools.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class RecipeTools(private val repo: HouseholdRepository) {

    val tools: List<HouseholdTool> = listOf(
        GetRecipes(), GetRecipe(), CreateRecipe(), UpdateRecipe(), DeleteRecipe(),
    )

    private fun recipeOrThrow(recipeId: String): Recipe =
        repo.recipeById(recipeId) ?: throw IllegalArgumentException("No recipe found: $recipeId.")

    /** The per-ingredient object shared by create_recipe and update_recipe. */
    private fun ingredientItemSchema(): JsonObject = ToolSchemas.obj(
        "name" to ToolSchemas.str(ToolSchemas.PRODUCT_NAME_DESC),
        "quantity" to ToolSchemas.num(
            "How much goes into the dish (default 1)",
            exclusiveMinimum = 0.0,
            maximum = MAX_QUANTITY
        ),
        "unit" to ToolSchemas.str(ToolSchemas.UNIT_DESC),
        required = listOf("name"),
    )

    private fun ingredientInputs(raw: JsonArray): List<IngredientInput> {
        if (raw.isEmpty()) throw IllegalArgumentException("A recipe needs at least one ingredient.")
        return raw.map { element ->
            val obj = element.jsonObject
            val name = obj.str("name")?.takeIf { it.isNotBlank() }
                ?: throw IllegalArgumentException("Missing required field: ingredients[].name")
            val quantity = obj.d("quantity")?.let { bounded(it) } ?: 1.0
            IngredientInput(
                name = name,
                quantity = quantity,
                unit = obj.str("unit")?.trim()?.ifEmpty { null },
            )
        }
    }

    private fun stepsOf(args: JsonObject, key: String = "steps"): List<String>? {
        if (!args.containsKey(key)) return null
        return args[key]?.jsonArray?.map { it.jsonPrimitive.contentOrNull.orEmpty() }
    }

    /** Matches or exceeds the schema bound and RecipeOps.validateServings: a
     *  fractional serving count made the macro math double the logged portion. */
    private fun boundedServings(v: Double): Double {
        if (v !in 1.0..MAX_SERVINGS) {
            throw IllegalArgumentException("servings must be at least 1 and at most ${MAX_SERVINGS.toLong()}: ${nf(v)}")
        }
        return v
    }

    private fun servingsOf(args: JsonObject): Double? =
        args.d("servings")?.let(::boundedServings)

    private fun boundedTime(v: Int): Int {
        if (v !in 1..MAX_TIME_MINUTES) {
            throw IllegalArgumentException("time_minutes must be positive and at most $MAX_TIME_MINUTES: $v")
        }
        return v
    }

    private fun timeOf(args: JsonObject): Int? =
        args.i("time_minutes")?.let(::boundedTime)

    /** Nutrition totals are stored for the whole dish (the UI editor and
     *  [recipeMacrosFor] both treat them that way), bounded like the editor's fields. */
    private fun boundedNutrition(key: String, v: Double): Double {
        if (v !in 0.0..MAX_NUTRITION) {
            throw IllegalArgumentException("$key must be between 0 and ${MAX_NUTRITION.toLong()}: ${nf(v)}")
        }
        return v
    }

    private fun nutritionOf(args: JsonObject, key: String): Double? =
        args.d(key)?.let { boundedNutrition(key, it) }

    // update_recipe's null-aware reads. [Arg] keeps an absent key and an explicit
    // JSON null apart; the value path applies the same bounds as create_recipe. A
    // present value that does not parse arrives as Arg.Value(null) and clears the
    // field.
    private fun servingsArg(args: JsonObject): Arg<Double?> =
        args.arg("servings") { element ->
            element.jsonPrimitive.doubleOrNull?.let(::boundedServings)
        }

    private fun timeArg(args: JsonObject): Arg<Int?> =
        args.arg("time_minutes") { element ->
            element.jsonPrimitive.intOrNull?.let(::boundedTime)
        }

    private fun nutritionArg(args: JsonObject, key: String): Arg<Double?> =
        args.arg(key) { element ->
            element.jsonPrimitive.doubleOrNull?.let { boundedNutrition(key, it) }
        }

    /** The stored totals divided by the recipe's servings, the same math the diary uses. */
    private fun nutritionLine(recipe: Recipe): String? {
        if (recipe.caloriesKcal == null && recipe.proteinG == null &&
            recipe.carbsG == null && recipe.fatG == null &&
            recipe.fiberG == null && recipe.sugarG == null && recipe.sodiumMg == null
        ) {
            return null
        }
        val perServing = recipeMacrosFor(recipe, portions = 1)
        val parts = listOfNotNull(
            perServing.calories?.let { "${HouseholdRepository.formatQuantity(it)} kcal" },
            perServing.proteinG?.let { "${HouseholdRepository.formatQuantity(it)} g protein" },
            perServing.carbsG?.let { "${HouseholdRepository.formatQuantity(it)} g carbs" },
            perServing.fatG?.let { "${HouseholdRepository.formatQuantity(it)} g fat" },
            perServing.fiberG?.let { "${HouseholdRepository.formatQuantity(it)} g fiber" },
            perServing.sugarG?.let { "${HouseholdRepository.formatQuantity(it)} g sugar" },
            perServing.sodiumMg?.let { "${HouseholdRepository.formatQuantity(it)} mg sodium" },
        )
        return "Per serving: ${parts.joinToString(" · ")}."
    }

    /** One-line summary for get_recipes: servings and the per-serving calories. */
    private fun summaryLine(recipe: Recipe): String {
        val parts = mutableListOf(
            "${recipe.ingredients.size} ingredient" + (if (recipe.ingredients.size == 1) "" else "s"),
        )
        recipe.servings?.let { parts += "${HouseholdRepository.formatQuantity(it)} servings" }
        recipeMacrosFor(recipe, portions = 1).calories?.let {
            parts += "${HouseholdRepository.formatQuantity(it)} kcal/serving"
        }
        return "- ${recipe.title} · ${parts.joinToString(" · ")} [recipe: ${recipe.id}]"
    }

    private fun cardText(recipe: Recipe): String {
        val products = repo.products.value
        val parts = mutableListOf("Recipe: ${recipe.title} [recipe: ${recipe.id}]")
        recipe.servings?.let { parts += "Servings: ${HouseholdRepository.formatQuantity(it)}" }
        recipe.timeMinutes?.let { parts += "Time: $it min" }
        nutritionLine(recipe)?.let { parts += it }
        if (recipe.ingredients.isNotEmpty()) {
            parts += "Ingredients (${recipe.ingredients.size}):"
            parts += recipe.ingredients.map { ingredient ->
                val product = products.firstOrNull { it.id == ingredient.productId }
                "- " + (product?.name ?: "") + " · " +
                    qtyText(ingredient.quantity, ingredient.unit ?: product?.defaultUnit) +
                    " [product: ${ingredient.productId}]"
            }
        }
        if (recipe.steps.isNotEmpty()) {
            parts += "Steps (${recipe.steps.size}):"
            parts += recipe.steps.mapIndexed { index, step -> "${index + 1}. $step" }
        }
        recipe.notes?.let { parts += "Notes: $it" }
        return parts.joinToString("\n")
    }

    private fun hintText(hints: List<IngredientMergeHint>): String {
        if (hints.isEmpty()) return ""
        return hints.joinToString("\n", prefix = "\n\n") { (name, hint) ->
            "Note: the ingredient «$name» looks similar to the existing product «${hint.name}» " +
                "[product: ${hint.id}]. If they are the same thing, tell the user; merge only with their " +
                "explicit confirmation (merge_shopping_products)."
        }
    }

    private inner class GetRecipes : HouseholdTool {
        override val name = "get_recipes"
        override val def = def(
            "get_recipes",
            "Read the saved Recipes: each dish with its id, title, ingredient count, servings and per-serving " +
                "calories. Pass query to match a title or an ingredient name. Use the recipe ids for get_recipe, " +
                "update_recipe, delete_recipe and set_menu_slot.",
            ToolSchemas.obj(
                "query" to ToolSchemas.str("Only recipes whose title or an ingredient name contains this text"),
            ),
        )

        override suspend fun execute(args: JsonObject): HouseholdToolResult {
            val query = args.str("query")?.trim()?.ifEmpty { null }
            val productsById = repo.products.value.associateBy { it.id }
            val all = repo.recipes.value.sortedBy { it.createdAtIso }
            val recipes = if (query == null) {
                all
            } else {
                val needle = HouseholdRepository.normalizeProductName(query)
                all.filter { recipe ->
                    HouseholdRepository.normalizeProductName(recipe.title).contains(needle) ||
                        recipe.ingredients.any { ingredient ->
                            val name = productsById[ingredient.productId]?.name ?: return@any false
                            HouseholdRepository.normalizeProductName(name).contains(needle)
                        }
                }
            }
            if (recipes.isEmpty()) {
                return HouseholdToolResult(
                    if (query == null) "No recipes yet." else "No recipes match «$query».",
                )
            }
            val header = if (query == null) {
                "Recipes (${recipes.size}):"
            } else {
                "Recipes matching «$query» (${recipes.size}):"
            }
            return HouseholdToolResult(header + "\n" + recipes.joinToString("\n") { summaryLine(it) })
        }
    }

    private inner class GetRecipe : HouseholdTool {
        override val name = "get_recipe"
        override val def = def(
            "get_recipe",
            "Read one saved Recipe as a card: ingredients with quantities, steps, servings, time, notes and " +
                "nutrition per serving. Pass the recipe id from get_recipes.",
            ToolSchemas.obj(
                "recipe_id" to ToolSchemas.str("The recipe id from get_recipes"),
                required = listOf("recipe_id"),
            ),
        )

        override suspend fun execute(args: JsonObject): HouseholdToolResult {
            val recipe = recipeOrThrow(requireStr(args, "recipe_id"))
            return HouseholdToolResult(cardText(recipe))
        }
    }

    private inner class CreateRecipe : HouseholdTool {
        override val name = "create_recipe"
        override val def = def(
            "create_recipe",
            "Save a Recipe (a dish with ingredients, steps, servings, time, notes and nutrition). Autonomous: no " +
                "confirmation needed, but the call MUST carry the reason. The user can undo it from the Recipes " +
                "screen's snackbar (the undo journal is session-only). Ingredients resolve to products by name: " +
                "existing products are reused, new names create them. When an ingredient only looks like an " +
                "existing product, the response says so: point it out to the user and merge only with their " +
                "explicit confirmation. " + ToolSchemas.WHOLE_DISH_NOTE,
            ToolSchemas.obj(
                "title" to ToolSchemas.str("Recipe title as the user would say it"),
                "ingredients" to ToolSchemas.arr(
                    "Ingredients: at least one, each with a product name, quantity and unit",
                    ingredientItemSchema(),
                ),
                "steps" to ToolSchemas.arr(
                    "Preparation steps in order",
                    ToolSchemas.str("One step")
                ),
                "servings" to ToolSchemas.num(
                    "How many servings the recipe makes",
                    minimum = 1.0,
                    maximum = MAX_SERVINGS
                ),
                "time_minutes" to ToolSchemas.int(
                    "Cooking time in minutes",
                    exclusiveMinimum = 0,
                    maximum = MAX_TIME_MINUTES
                ),
                "calories_kcal" to ToolSchemas.num(
                    "Total calories in the dish",
                    minimum = 0.0,
                    maximum = MAX_NUTRITION
                ),
                "protein_g" to ToolSchemas.num(
                    "Total protein in grams",
                    minimum = 0.0,
                    maximum = MAX_NUTRITION
                ),
                "carbs_g" to ToolSchemas.num(
                    "Total carbohydrates in grams",
                    minimum = 0.0,
                    maximum = MAX_NUTRITION
                ),
                "fat_g" to ToolSchemas.num(
                    "Total fat in grams",
                    minimum = 0.0,
                    maximum = MAX_NUTRITION
                ),
                "fiber_g" to ToolSchemas.num(
                    "Total fiber in grams",
                    minimum = 0.0,
                    maximum = MAX_NUTRITION
                ),
                "sugar_g" to ToolSchemas.num(
                    "Total sugar in grams",
                    minimum = 0.0,
                    maximum = MAX_NUTRITION
                ),
                "sodium_mg" to ToolSchemas.num(
                    "Total sodium in milligrams",
                    minimum = 0.0,
                    maximum = MAX_NUTRITION
                ),
                "notes" to ToolSchemas.str("Free-form notes"),
                "reason" to ToolSchemas.str(ToolSchemas.REASON_DESC),
                "idempotency_key" to ToolSchemas.str(ToolSchemas.IDEMPOTENCY_DESC),
                required = listOf("title", "ingredients", "reason"),
            ),
        )

        override suspend fun execute(args: JsonObject): HouseholdToolResult {
            val reason = requireReasonForChange(args)
            val title = requireStr(args, "title")
            val raw = args["ingredients"]?.jsonArray
                ?: throw IllegalArgumentException("Missing required field: ingredients")
            val ingredients = ingredientInputs(raw)
            val steps = stepsOf(args) ?: emptyList()
            val servings = if (args.containsKey("servings")) servingsOf(args) else null
            val timeMinutes = if (args.containsKey("time_minutes")) timeOf(args) else null
            val caloriesKcal = nutritionOf(args, "calories_kcal")
            val proteinG = nutritionOf(args, "protein_g")
            val carbsG = nutritionOf(args, "carbs_g")
            val fatG = nutritionOf(args, "fat_g")
            val fiberG = nutritionOf(args, "fiber_g")
            val sugarG = nutritionOf(args, "sugar_g")
            val sodiumMg = nutritionOf(args, "sodium_mg")
            val notes = if (args.containsKey("notes")) args.str("notes")?.trim()
                ?.ifEmpty { null } else null
            val idempotencyKey = args.str("idempotency_key")?.trim().orEmpty().ifEmpty {
                val ingredientParts = buildList<Any?> {
                    ingredients.forEach {
                        add(it.name)
                        add(it.quantity)
                        add(it.unit)
                    }
                }.toTypedArray()
                contentKey(
                    "recipe",
                    title,
                    *ingredientParts,
                    steps.joinToString("|"),
                    servings,
                    timeMinutes,
                    notes,
                    caloriesKcal,
                    proteinG,
                    carbsG,
                    fatG,
                    fiberG,
                    sugarG,
                    sodiumMg,
                )
            }
            val result = repo.createRecipe(
                draft = RecipeDraft(
                    title = title,
                    ingredients = ingredients,
                    steps = steps,
                    servings = servings,
                    timeMinutes = timeMinutes,
                    notes = notes,
                    caloriesKcal = caloriesKcal,
                    proteinG = proteinG,
                    carbsG = carbsG,
                    fatG = fatG,
                    fiberG = fiberG,
                    sugarG = sugarG,
                    sodiumMg = sodiumMg,
                ),
                actor = HouseholdActor.COACH,
                reason = reason,
                idempotencyKey = idempotencyKey,
            )
            if (result.deduplicated) {
                return HouseholdToolResult(
                    "Already saved (idempotent replay): ${result.recipe.title}; nothing changed. [recipe: ${result.recipe.id}]",
                )
            }
            val created = if (result.newProducts.isEmpty()) "" else
                " New products created: " + result.newProducts.joinToString(", ") { it.name } + "."
            return HouseholdToolResult(
                "Saved recipe: ${result.recipe.title} · ${result.recipe.ingredients.size} ingredient" +
                    (if (result.recipe.ingredients.size == 1) "" else "s") +
                    " (reason: $reason). [recipe: ${result.recipe.id}]$created" + hintText(result.mergeHints),
            )
        }
    }

    private inner class UpdateRecipe : HouseholdTool {
        override val name = "update_recipe"
        override val def = def(
            "update_recipe",
            "Edit a saved Recipe: title, ingredients, steps, servings, time, notes or nutrition. Autonomous: no " +
                "confirmation needed. Only the provided fields change; omitted fields keep their values, " +
                "explicit null clears servings, time, notes or nutrition. " + ToolSchemas.WHOLE_DISH_NOTE +
                " Replacing ingredients re-resolves product identity like create_recipe.",
            ToolSchemas.obj(
                "recipe_id" to ToolSchemas.str("The recipe id from get_recipes"),
                "title" to ToolSchemas.str("New title"),
                "ingredients" to ToolSchemas.arr(
                    "Replacement ingredients (the whole list, not a patch)",
                    ingredientItemSchema(),
                ),
                "steps" to ToolSchemas.arr(
                    "Replacement steps in order",
                    ToolSchemas.str("One step")
                ),
                "servings" to ToolSchemas.nullableNum(
                    "New servings; null clears it",
                    MAX_SERVINGS,
                    minimum = 1.0
                ),
                "time_minutes" to ToolSchemas.nullableInt(
                    "New cooking time in minutes; null clears it",
                    MAX_TIME_MINUTES,
                    exclusiveMinimum = 0
                ),
                "calories_kcal" to ToolSchemas.nullableNum(
                    "New total calories; null clears them",
                    MAX_NUTRITION,
                ),
                "protein_g" to ToolSchemas.nullableNum(
                    "New total protein in grams; null clears it",
                    MAX_NUTRITION,
                ),
                "carbs_g" to ToolSchemas.nullableNum(
                    "New total carbohydrates in grams; null clears them",
                    MAX_NUTRITION,
                ),
                "fat_g" to ToolSchemas.nullableNum(
                    "New total fat in grams; null clears it",
                    MAX_NUTRITION,
                ),
                "fiber_g" to ToolSchemas.nullableNum(
                    "New total fiber in grams; null clears it",
                    MAX_NUTRITION,
                ),
                "sugar_g" to ToolSchemas.nullableNum(
                    "New total sugar in grams; null clears it",
                    MAX_NUTRITION,
                ),
                "sodium_mg" to ToolSchemas.nullableNum(
                    "New total sodium in milligrams; null clears it",
                    MAX_NUTRITION,
                ),
                "notes" to ToolSchemas.nullableStr("New notes; null clears them"),
                "reason" to ToolSchemas.str(ToolSchemas.REASON_DESC),
                required = listOf("recipe_id", "reason"),
            ),
        )

        override suspend fun execute(args: JsonObject): HouseholdToolResult {
            val reason = requireReasonForChange(args)
            val recipeId = requireStr(args, "recipe_id")
            val current = recipeOrThrow(recipeId)
            if (args["ingredients"] is JsonNull) throw IllegalArgumentException(
                "ingredients must be an array of objects; it cannot be null. A recipe always keeps at least one " +
                    "ingredient: send the full replacement list, or delete the recipe instead.",
            )
            if (args["steps"] is JsonNull) throw IllegalArgumentException(
                "steps must be an array of strings; it cannot be null. Send [] to remove all steps.",
            )
            val result = repo.updateRecipe(
                id = recipeId,
                // Named arguments evaluate in the order written, so the field a
                // two-error call reports first stays stable.
                patch = RecipePatch(
                    title = args.str("title")?.takeIf { it.isNotBlank() },
                    ingredients = args["ingredients"]?.jsonArray?.let { ingredientInputs(it) },
                    steps = stepsOf(args),
                    servings = servingsArg(args),
                    timeMinutes = timeArg(args),
                    caloriesKcal = nutritionArg(args, "calories_kcal"),
                    proteinG = nutritionArg(args, "protein_g"),
                    carbsG = nutritionArg(args, "carbs_g"),
                    fatG = nutritionArg(args, "fat_g"),
                    fiberG = nutritionArg(args, "fiber_g"),
                    sugarG = nutritionArg(args, "sugar_g"),
                    sodiumMg = nutritionArg(args, "sodium_mg"),
                    notes = args.arg("notes") { it.jsonPrimitive.contentOrNull },
                ),
                actor = HouseholdActor.COACH,
                reason = reason,
            ) ?: throw IllegalArgumentException("No recipe found: $recipeId.")
            if (result.unchanged) {
                return HouseholdToolResult("No change: ${current.title} is already up to date. [recipe: ${current.id}]")
            }
            val created = if (result.newProducts.isEmpty()) "" else
                " New products created: " + result.newProducts.joinToString(", ") { it.name } + "."
            return HouseholdToolResult(
                "Updated recipe: ${result.recipe.title}. [recipe: ${result.recipe.id}]$created" +
                    hintText(result.mergeHints),
            )
        }
    }

    private inner class DeleteRecipe : HouseholdTool {
        override val name = "delete_recipe"
        override val def = def(
            "delete_recipe",
            "Delete a saved Recipe (its products stay; they are a shared identity). The delete is one reversible " +
                "step: the user can undo it from the Recipes screen's snackbar, and the undo also restores the " +
                "plan slots it emptied (the undo journal is session-only). No confirmation is needed. The call " +
                "MUST carry the reason.",
            ToolSchemas.obj(
                "recipe_id" to ToolSchemas.str("The recipe id from get_recipes"),
                "reason" to ToolSchemas.str("Why the recipe is deleted"),
                required = listOf("recipe_id", "reason"),
            ),
        )

        override suspend fun execute(args: JsonObject): HouseholdToolResult {
            val recipeId = requireStr(args, "recipe_id")
            val reason = requireReasonForChange(args)
            val removed = repo.deleteRecipe(recipeId, HouseholdActor.COACH, reason)
                ?: throw IllegalArgumentException("No recipe found: $recipeId.")
            val cleared = if (removed.clearedSlots.isEmpty()) "" else {
                val slots = removed.clearedSlots
                    .sortedWith(compareBy({ it.date }, { it.slot.ordinal }))
                    .joinToString(", ") { "${it.date} ${it.slot.mealType}" }
                " Cleared ${removed.clearedSlots.size} menu-plan slot" +
                    (if (removed.clearedSlots.size == 1) "" else "s") + ": $slots."
            }
            return HouseholdToolResult(
                "Deleted recipe: ${removed.recipe.title}. Its products stay.$cleared",
            )
        }
    }

    companion object {
        private const val MAX_SERVINGS = 10_000.0
        private const val MAX_TIME_MINUTES = 100_000

        /** Matches the recipe editor's nutrition fields (0..100,000). */
        private const val MAX_NUTRITION = 100_000.0
    }
}
