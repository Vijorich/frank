package app.frank.household

import app.frank.tools.Arg
import app.frank.tools.NullPolicy
import app.frank.tools.resolve
import java.util.UUID

internal class RecipeOps(
    private val store: HouseholdStore,
    private val journalOps: JournalOps,
) {
    private val productOps = ProductOps(store, journalOps)

    fun createRecipe(
        draft: RecipeDraft,
        actor: HouseholdActor,
        reason: String?,
        atIso: String,
        idempotencyKey: String,
    ): HouseholdRepository.AddedRecipe {
        val clean = validated(draft)
        val effectiveReason = changeReason(actor, reason, keepUserReason = false)

        if (idempotencyKey.isNotEmpty()) {
            val replay = store.recipes.value.firstOrNull { it.idempotencyKey == idempotencyKey }
            if (replay != null) {
                return HouseholdRepository.AddedRecipe(
                    recipe = replay,
                    newProducts = emptyList(),
                    mergeHints = emptyList(),
                    deduplicated = true,
                )
            }
        }

        val resolved = clean.ingredients.map { resolveIngredient(it, atIso) }
        val recipe = Recipe(
            id = UUID.randomUUID().toString(),
            title = clean.title,
            ingredients = resolved.map { it.ingredient },
            steps = clean.steps,
            servings = clean.servings,
            timeMinutes = clean.timeMinutes,
            notes = clean.notes,
            images = clean.images,
            caloriesKcal = clean.caloriesKcal,
            proteinG = clean.proteinG,
            carbsG = clean.carbsG,
            fatG = clean.fatG,
            fiberG = clean.fiberG,
            sugarG = clean.sugarG,
            sodiumMg = clean.sodiumMg,
            createdAtIso = atIso,
            idempotencyKey = idempotencyKey,
        )
        store.updateRecipes { it + recipe }
        val newProducts = resolved.mapNotNull { it.newProduct }
        journalOps.append(actor, effectiveReason, ChangeOp.AddRecipe(recipe, newProducts), atIso)
        return HouseholdRepository.AddedRecipe(
            recipe = recipe,
            newProducts = newProducts,
            mergeHints = resolved.mapNotNull { it.hint },
            deduplicated = false,
        )
    }

    /** Full replacement from the editor: every stored field comes from [draft]. */
    fun replaceRecipe(
        id: String,
        draft: RecipeDraft,
        actor: HouseholdActor,
        reason: String?,
        atIso: String,
    ): HouseholdRepository.UpdatedRecipe? {
        val effectiveReason = changeReason(actor, reason, keepUserReason = false)
        val current = store.recipes.value.firstOrNull { it.id == id } ?: return null
        val clean = validated(draft)
        val resolved = clean.ingredients.map { resolveIngredient(it, atIso) }
        val updated = current.copy(
            title = clean.title,
            ingredients = resolved.map { it.ingredient },
            steps = clean.steps,
            servings = clean.servings,
            timeMinutes = clean.timeMinutes,
            notes = clean.notes,
            images = clean.images,
            caloriesKcal = clean.caloriesKcal,
            proteinG = clean.proteinG,
            carbsG = clean.carbsG,
            fatG = clean.fatG,
            fiberG = clean.fiberG,
            sugarG = clean.sugarG,
            sodiumMg = clean.sodiumMg,
        )
        if (updated == current) return HouseholdRepository.UpdatedRecipe(
            current,
            emptyList(),
            unchanged = true
        )
        val newProducts = resolved.mapNotNull { it.newProduct }
        store.updateRecipes { list -> list.map { if (it.id == id) updated else it } }
        journalOps.append(
            actor,
            effectiveReason,
            ChangeOp.UpdateRecipe(current, updated, newProducts),
            atIso
        )
        return HouseholdRepository.UpdatedRecipe(
            updated,
            newProducts,
            resolved.mapNotNull { it.hint },
            unchanged = false
        )
    }

    /**
     * Marks a saved recipe as a favorite (or clears the mark). Deliberately not
     * journaled: a one-tap mark is not a content edit, needs no undo, and must not
     * displace a pending Undo for the edit that just happened.
     */
    fun setFavorite(id: String, favorite: Boolean): Recipe? {
        var updated: Recipe? = null
        store.updateRecipes { list ->
            val current = list.firstOrNull { it.id == id }
            if (current == null) {
                list
            } else if (current.isFavorite == favorite) {
                updated = current
                list
            } else {
                val changed = current.copy(isFavorite = favorite)
                updated = changed
                list.map { if (it.id == id) changed else it }
            }
        }
        return updated
    }

    fun updateRecipe(
        id: String,
        patch: RecipePatch,
        actor: HouseholdActor,
        reason: String?,
        atIso: String,
    ): HouseholdRepository.UpdatedRecipe? {
        val effectiveReason = changeReason(actor, reason, keepUserReason = false)
        val current = store.recipes.value.firstOrNull { it.id == id } ?: return null
        val cleanTitle = patch.title?.trim()?.replace(Regex("\\s+"), " ")
        require(cleanTitle == null || cleanTitle.isNotEmpty()) { "recipe title must not be blank" }
        val cleanSteps = patch.steps?.let { validateSteps(it) }
        val cleanServings =
            patchValue<Double>(patch.servings, NullPolicy.CLEAR, current.servings) { validateServings(it) }
        val cleanTime =
            patchValue<Int>(patch.timeMinutes, NullPolicy.CLEAR, current.timeMinutes) { validateTime(it) }
        val cleanNotes =
            patchValue<String>(patch.notes, NullPolicy.CLEAR, current.notes) { it?.trim()?.ifEmpty { null } }
        val cleanCalories =
            patchValue<Double>(patch.caloriesKcal, NullPolicy.CLEAR, current.caloriesKcal) { validateNutrition(it) }
        val cleanProtein =
            patchValue<Double>(patch.proteinG, NullPolicy.CLEAR, current.proteinG) { validateNutrition(it) }
        val cleanCarbs =
            patchValue<Double>(patch.carbsG, NullPolicy.CLEAR, current.carbsG) { validateNutrition(it) }
        val cleanFat =
            patchValue<Double>(patch.fatG, NullPolicy.CLEAR, current.fatG) { validateNutrition(it) }
        val cleanFiber =
            patchValue<Double>(patch.fiberG, NullPolicy.CLEAR, current.fiberG) { validateNutrition(it) }
        val cleanSugar =
            patchValue<Double>(patch.sugarG, NullPolicy.CLEAR, current.sugarG) { validateNutrition(it) }
        val cleanSodium =
            patchValue<Double>(patch.sodiumMg, NullPolicy.CLEAR, current.sodiumMg) { validateNutrition(it) }

        var newProducts = emptyList<Product>()
        var mergeHints = emptyList<IngredientMergeHint>()
        var resolved: List<RecipeIngredient>? = null
        patch.ingredients?.let { ingredients ->
            require(ingredients.isNotEmpty()) { "a recipe needs at least one ingredient" }
            val out = ingredients.map { resolveIngredient(it, atIso) }
            resolved = out.map { it.ingredient }
            newProducts = out.mapNotNull { it.newProduct }
            mergeHints = out.mapNotNull { it.hint }
        }
        val updated = current.copy(
            title = cleanTitle ?: current.title,
            ingredients = resolved ?: current.ingredients,
            steps = cleanSteps ?: current.steps,
            servings = cleanServings,
            timeMinutes = cleanTime,
            notes = cleanNotes,
            images = current.images,
            caloriesKcal = cleanCalories,
            proteinG = cleanProtein,
            carbsG = cleanCarbs,
            fatG = cleanFat,
            fiberG = cleanFiber,
            sugarG = cleanSugar,
            sodiumMg = cleanSodium,
        )
        if (updated == current) return HouseholdRepository.UpdatedRecipe(
            current,
            emptyList(),
            unchanged = true
        )
        store.updateRecipes { list -> list.map { if (it.id == id) updated else it } }
        journalOps.append(
            actor,
            effectiveReason,
            ChangeOp.UpdateRecipe(current, updated, newProducts),
            atIso
        )
        return HouseholdRepository.UpdatedRecipe(
            updated,
            newProducts,
            mergeHints,
            unchanged = false
        )
    }

    /**
     * Normalises and validates every field; create and replace store exactly this.
     * The field order (title, steps, servings, time, notes, images, nutrition, then
     * the ingredient count) decides which error a malformed call reports first.
     */
    private fun validated(draft: RecipeDraft): RecipeDraft {
        val cleanTitle = draft.title.trim().replace(Regex("\\s+"), " ")
        require(cleanTitle.isNotEmpty()) { "recipe title must not be blank" }
        val cleanSteps = validateSteps(draft.steps)
        val cleanServings = validateServings(draft.servings)
        val cleanTime = validateTime(draft.timeMinutes)
        val cleanNotes = draft.notes?.trim()?.ifEmpty { null }
        val cleanImages = draft.images.map { it.trim() }.filter { it.isNotEmpty() }
        val cleanCalories = validateNutrition(draft.caloriesKcal)
        val cleanProtein = validateNutrition(draft.proteinG)
        val cleanCarbs = validateNutrition(draft.carbsG)
        val cleanFat = validateNutrition(draft.fatG)
        val cleanFiber = validateNutrition(draft.fiberG)
        val cleanSugar = validateNutrition(draft.sugarG)
        val cleanSodium = validateNutrition(draft.sodiumMg)
        require(draft.ingredients.isNotEmpty()) { "a recipe needs at least one ingredient" }
        return draft.copy(
            title = cleanTitle,
            steps = cleanSteps,
            servings = cleanServings,
            timeMinutes = cleanTime,
            notes = cleanNotes,
            images = cleanImages,
            caloriesKcal = cleanCalories,
            proteinG = cleanProtein,
            carbsG = cleanCarbs,
            fatG = cleanFat,
            fiberG = cleanFiber,
            sugarG = cleanSugar,
            sodiumMg = cleanSodium,
        )
    }

    /**
     * Resolves one patch field against the stored [current] value. An absent key
     * keeps it **without** re-validating: a recipe stored by an older release may not
     * pass today's bounds, and editing an unrelated field must not fail on it. A
     * present key goes through the call site's [policy], so an explicit null clears
     * the field, and [clean] validates whatever the policy produced.
     */
    private fun <T : Any> patchValue(
        arg: Arg<T?>,
        policy: NullPolicy,
        current: T?,
        clean: (T?) -> T?,
    ): T? = if (arg is Arg.Absent) current else clean(arg.resolve(policy, current, null))

    fun deleteRecipe(
        id: String,
        actor: HouseholdActor,
        reason: String?,
        atIso: String,
    ): HouseholdRepository.DeletedRecipe? {
        val effectiveReason = changeReason(actor, reason, keepUserReason = false)
        val current = store.recipes.value.firstOrNull { it.id == id } ?: return null
        store.updateRecipes { list -> list.filterNot { it.id == id } }
        // The slot survives, its content dangles: mirror the DB's ON DELETE SET NULL
        // in the same in-memory mutation (both columns are nullable), or the next
        // MENU_PLAN write would re-insert the dangling recipeId and fail the FK.
        // The snapshot is captured INSIDE the transform, which runs under the store
        // lock, so the journal entry can never miss a slot cleared concurrently.
        var clearedSlots: List<MenuPlanSlot> = emptyList()
        store.updateMenuPlan { list ->
            clearedSlots = list.filter { it.recipeId == id }
            if (clearedSlots.isEmpty()) list
            else list.map { if (it.recipeId == id) it.copy(recipeId = null) else it }
        }
        journalOps.append(
            actor,
            effectiveReason,
            ChangeOp.RemoveRecipe(current, clearedSlots),
            atIso
        )
        return HouseholdRepository.DeletedRecipe(current, clearedSlots)
    }

    private data class ResolvedIngredient(
        val ingredient: RecipeIngredient,
        val newProduct: Product?,
        val hint: IngredientMergeHint?,
    )

    private fun resolveIngredient(input: IngredientInput, atIso: String): ResolvedIngredient {
        val trimmed = input.name.trim().replace(Regex("\\s+"), " ")
        require(trimmed.isNotEmpty()) { "ingredient name must not be blank" }
        require(input.quantity > 0.0 && input.quantity.isFinite()) { "ingredient quantity must be positive" }
        val normalized = HouseholdRepository.normalizeProductName(input.name)
        val existing = productOps.byNormalizedName(normalized)
        if (existing != null) {
            return ResolvedIngredient(
                RecipeIngredient(existing.id, input.quantity, input.unit),
                newProduct = null,
                hint = null
            )
        }
        val alike = productOps.lookAlike(normalized)
        val product = productOps.create(input.name, defaultUnit = input.unit, atIso = atIso)
        val hint = alike?.let { IngredientMergeHint(trimmed, it, product.id) }
        return ResolvedIngredient(
            RecipeIngredient(product.id, input.quantity, input.unit),
            newProduct = product,
            hint = hint
        )
    }

    private fun validateSteps(steps: List<String>): List<String> {
        val clean = steps.map { it.trim().replace(Regex("\\s+"), " ") }
        require(clean.all { it.isNotEmpty() }) { "recipe steps must not contain blank steps" }
        return clean
    }

    private fun validateServings(servings: Double?): Double? {
        if (servings == null) return null
        // One full serving is the floor: a fractional value silently rescaled every
        // logged portion through the macro math (0.5 servings doubled the macros).
        require(servings >= 1.0 && servings.isFinite()) { "servings must be at least 1" }
        return servings
    }

    private fun validateTime(timeMinutes: Int?): Int? {
        if (timeMinutes == null) return null
        require(timeMinutes > 0) { "time must be positive minutes" }
        return timeMinutes
    }

    private fun validateNutrition(value: Double?): Double? {
        if (value == null) return null
        require(value >= 0.0 && value.isFinite()) { "nutrition values must be non-negative" }
        return value
    }
}
