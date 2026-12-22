package app.frank.household

import java.util.UUID

/**
 * Plan mutations and queries. Entries have stable ids and may be multiple per
 * meal slot. The slot-level `setPlanSlot`/`clearPlanSlot` calls remain for tools
 * that address one row in a slot; UI editing uses the id-based calls so moving or
 * editing an entry never touches a sibling entry in the same slot.
 */
internal class MenuPlanOps(
    private val store: HouseholdStore,
    private val journalOps: JournalOps,
    private val shoppingOps: ShoppingOps,
) {
    private val productOps = ProductOps(store, journalOps)

    private data class AggregatedNeed(
        val ingredient: RecipeIngredient,
        val recipeTitles: Set<String>,
    )

    private data class MutableNeed(
        val productId: String,
        var quantity: Double,
        val unit: String?,
        val recipeTitles: MutableSet<String> = linkedSetOf(),
    )

    private data class ResolvedContent(
        val recipeId: String?,
        val productId: String?,
        val title: String,
        val cleanProductName: String?,
        val cleanUnit: String?,
        val newProduct: Product?,
        val mergeHint: Product?,
    )

    private fun validateSlotInput(
        dateIso: String,
        quantity: Double,
        recipeId: String?,
        productName: String?,
    ): Triple<String, String?, String?> {
        val date = dateIso.trim()
        require(isDayKey(date)) { "date must be YYYY-MM-DD: $dateIso" }
        require(quantity > 0.0 && quantity.isFinite()) { "quantity must be positive" }
        val cleanRecipeId = recipeId?.trim()?.ifEmpty { null }
        val cleanProductName = productName?.trim()?.ifEmpty { null }
        require((cleanRecipeId == null) != (cleanProductName == null)) {
            "a plan slot holds either a recipe or a product: pass exactly one of recipe_id, product_name"
        }
        return Triple(date, cleanRecipeId, cleanProductName)
    }

    private fun resolveContent(
        recipeId: String?,
        productName: String?,
        unit: String?,
        createProduct: Boolean,
        atIso: String,
    ): ResolvedContent {
        if (recipeId != null) {
            val recipe = store.recipes.value.firstOrNull { it.id == recipeId }
                ?: throw IllegalArgumentException("No recipe found: $recipeId.")
            return ResolvedContent(
                recipeId = recipe.id,
                productId = null,
                title = recipe.title,
                cleanProductName = null,
                cleanUnit = null,
                newProduct = null,
                mergeHint = null,
            )
        }
        val rawName = productName!!
        val normalized = HouseholdRepository.normalizeProductName(rawName)
        val existing = productOps.byNormalizedName(normalized)
        val cleanUnit = unit?.trim()?.ifEmpty { null }
        if (existing != null) {
            return ResolvedContent(
                recipeId = null,
                productId = existing.id,
                title = existing.name,
                cleanProductName = rawName.trim().replace(Regex("\\s+"), " "),
                cleanUnit = cleanUnit,
                newProduct = null,
                mergeHint = null,
            )
        }
        val displayName = rawName.trim().replace(Regex("\\s+"), " ")
        if (!createProduct) {
            return ResolvedContent(
                recipeId = null,
                productId = null,
                title = displayName,
                cleanProductName = displayName,
                cleanUnit = cleanUnit,
                newProduct = null,
                mergeHint = productOps.lookAlike(normalized),
            )
        }
        val hint = productOps.lookAlike(normalized)
        val product = productOps.create(displayName, defaultUnit = cleanUnit, atIso = atIso)
        return ResolvedContent(
            recipeId = null,
            productId = product.id,
            title = product.name,
            cleanProductName = displayName,
            cleanUnit = cleanUnit,
            newProduct = product,
            mergeHint = hint,
        )
    }

    private fun nextPosition(date: String, slot: MealSlot, excludingId: String? = null): Int =
        (store.menuPlan.value
            .filter { it.date == date && it.slot == slot && it.id != excludingId }
            .maxOfOrNull { it.position } ?: -1) + 1

    /** Legacy single-slot upsert: the target slot ends up holding exactly one entry. */
    fun setPlanSlot(
        dateIso: String,
        slot: MealSlot,
        recipeId: String?,
        productName: String?,
        quantity: Double,
        unit: String?,
        actor: HouseholdActor,
        reason: String?,
        atIso: String,
    ): HouseholdRepository.SetPlanSlotResult {
        val (date, cleanRecipeId, cleanProductName) =
            validateSlotInput(dateIso, quantity, recipeId, productName)
        val effectiveReason = changeReason(actor, reason, keepUserReason = true)
        val existing = store.menuPlan.value
            .filter { it.date == date && it.slot == slot }
            .sortedWith(compareBy({ it.position }, { it.id }))
        val current = existing.firstOrNull()

        // Check for a no-op before creating any product.
        val recipeContent = cleanRecipeId?.let { id ->
            val recipe = store.recipes.value.firstOrNull { it.id == id }
                ?: throw IllegalArgumentException("No recipe found: $id.")
            ResolvedContent(
                recipeId = recipe.id,
                productId = null,
                title = recipe.title,
                cleanProductName = null,
                cleanUnit = null,
                newProduct = null,
                mergeHint = null,
            )
        }
        val previewContent = recipeContent ?: resolveContent(
            recipeId = null,
            productName = cleanProductName,
            unit = unit,
            createProduct = false,
            atIso = atIso,
        )
        val preview = MenuPlanSlot(
            date = date,
            slot = slot,
            recipeId = previewContent.recipeId,
            productId = previewContent.productId,
            quantity = quantity,
            unit = previewContent.cleanUnit,
            status = MenuPlanSlotStatus.PLANNED,
            updatedAtIso = atIso,
            id = current?.id ?: newId(),
            position = current?.position ?: 0,
            note = current?.note,
            logSequence = current?.logSequence ?: 0,
        )
        if (existing.size == 1 && current != null && sameContent(current, preview) &&
            current.status == MenuPlanSlotStatus.PLANNED && current.note == preview.note
        ) {
            return HouseholdRepository.SetPlanSlotResult(
                slot = current,
                newProduct = null,
                mergeHint = null,
                unchanged = true,
            )
        }

        val content = recipeContent ?: resolveContent(
            recipeId = null,
            productName = cleanProductName,
            unit = unit,
            createProduct = true,
            atIso = atIso,
        )
        val reopened = current?.status == MenuPlanSlotStatus.COMPLETED ||
            current?.status == MenuPlanSlotStatus.SKIPPED
        val logSequence = when {
            current == null -> 0
            reopened || !sameContent(current, preview) -> current.logSequence + 1
            else -> current.logSequence
        }
        val after = preview.copy(
            recipeId = content.recipeId,
            productId = content.productId,
            unit = content.cleanUnit,
            loggedMealId = if (reopened) null else current?.loggedMealId,
            completedAtIso = null,
            logSequence = logSequence,
        )
        val removed = existing.drop(1)
        store.updateMenuPlan { list ->
            val touched = existing.mapTo(HashSet()) { it.id }
            list.filterNot { it.id in touched } + after
        }
        journalOps.append(
            actor,
            effectiveReason,
            ChangeOp.SetPlanSlot(current, after, content.title, content.newProduct, removed),
            atIso
        )
        return HouseholdRepository.SetPlanSlotResult(
            after,
            content.newProduct,
            content.mergeHint,
            unchanged = false
        )
    }

    /** Adds a new entry without replacing sibling entries in the same meal slot. */
    fun addPlanSlot(
        dateIso: String,
        slot: MealSlot,
        recipeId: String?,
        productName: String?,
        quantity: Double,
        unit: String?,
        note: String?,
        actor: HouseholdActor,
        reason: String?,
        atIso: String,
    ): HouseholdRepository.SetPlanSlotResult {
        val (date, cleanRecipeId, cleanProductName) =
            validateSlotInput(dateIso, quantity, recipeId, productName)
        val effectiveReason = changeReason(actor, reason, keepUserReason = true)
        val content = resolveContent(
            recipeId = cleanRecipeId,
            productName = cleanProductName,
            unit = unit,
            createProduct = true,
            atIso = atIso,
        )
        val after = MenuPlanSlot(
            date = date,
            slot = slot,
            recipeId = content.recipeId,
            productId = content.productId,
            quantity = quantity,
            unit = content.cleanUnit,
            status = MenuPlanSlotStatus.PLANNED,
            updatedAtIso = atIso,
            id = newId(),
            position = nextPosition(date, slot),
            note = note?.trim()?.ifEmpty { null },
        )
        store.updateMenuPlan { list -> list + after }
        journalOps.append(
            actor,
            effectiveReason,
            ChangeOp.SetPlanSlot(null, after, content.title, content.newProduct),
            atIso
        )
        return HouseholdRepository.SetPlanSlotResult(
            after,
            content.newProduct,
            content.mergeHint,
            unchanged = false,
        )
    }

    /** Edits/moves one entry by id; a completed/skipped entry reopens as planned
     *  with a fresh log sequence so a later logging action is a new diary write. */
    fun updatePlanSlot(
        id: String,
        dateIso: String,
        slot: MealSlot,
        recipeId: String?,
        productName: String?,
        quantity: Double,
        unit: String?,
        note: String?,
        actor: HouseholdActor,
        reason: String?,
        atIso: String,
    ): HouseholdRepository.SetPlanSlotResult {
        val current = store.menuPlan.value.firstOrNull { it.id == id }
            ?: throw IllegalArgumentException("No planned meal found: $id.")
        val (date, cleanRecipeId, cleanProductName) =
            validateSlotInput(dateIso, quantity, recipeId, productName)
        val effectiveReason = changeReason(actor, reason, keepUserReason = true)
        val cleanNote = note?.trim()?.ifEmpty { null }
        val moved = date != current.date || slot != current.slot
        val previewContent = if (cleanRecipeId != null) {
            val recipe = store.recipes.value.firstOrNull { it.id == cleanRecipeId }
                ?: throw IllegalArgumentException("No recipe found: $cleanRecipeId.")
            ResolvedContent(
                recipeId = recipe.id,
                productId = null,
                title = recipe.title,
                cleanProductName = null,
                cleanUnit = null,
                newProduct = null,
                mergeHint = null,
            )
        } else {
            resolveContent(
                recipeId = null,
                productName = cleanProductName,
                unit = unit,
                createProduct = false,
                atIso = atIso,
            )
        }
        val preview = current.copy(
            date = date,
            slot = slot,
            recipeId = previewContent.recipeId,
            productId = previewContent.productId,
            quantity = quantity,
            unit = previewContent.cleanUnit,
            note = cleanNote,
        )
        val contentChanged = !sameContent(current, preview)
        if (!contentChanged && !moved && current.note == cleanNote) {
            return HouseholdRepository.SetPlanSlotResult(
                slot = current,
                newProduct = null,
                mergeHint = null,
                unchanged = true,
            )
        }
        val content = if (cleanRecipeId != null) previewContent else resolveContent(
            recipeId = null,
            productName = cleanProductName,
            unit = unit,
            createProduct = true,
            atIso = atIso,
        )
        // Editing only the note of a completed entry keeps it completed; changing the
        // food, moving it, or editing a skipped entry returns it to planned with a
        // fresh log attempt.
        val reopen = contentChanged || moved || current.isSkipped
        val after = preview.copy(
            recipeId = content.recipeId,
            productId = content.productId,
            unit = content.cleanUnit,
            position = if (moved) nextPosition(date, slot, excludingId = current.id) else current.position,
            status = if (reopen) MenuPlanSlotStatus.PLANNED else current.status,
            loggedMealId = if (reopen) null else current.loggedMealId,
            completedAtIso = if (reopen) null else current.completedAtIso,
            logSequence = if (reopen) current.logSequence + 1 else current.logSequence,
            updatedAtIso = atIso,
        )
        store.updateMenuPlan { list -> list.map { if (it.id == id) after else it } }
        journalOps.append(
            actor,
            effectiveReason,
            ChangeOp.SetPlanSlot(current, after, content.title, content.newProduct),
            atIso
        )
        return HouseholdRepository.SetPlanSlotResult(
            after,
            content.newProduct,
            content.mergeHint,
            unchanged = false,
        )
    }

    fun clearPlanSlotById(
        id: String,
        actor: HouseholdActor,
        reason: String?,
        atIso: String,
    ): MenuPlanSlot? {
        val effectiveReason = changeReason(actor, reason, keepUserReason = true)
        val current = store.menuPlan.value.firstOrNull { it.id == id } ?: return null
        store.updateMenuPlan { list -> list.filterNot { it.id == id } }
        journalOps.append(
            actor,
            effectiveReason,
            ChangeOp.ClearPlanSlot(current, slotTitle(current)),
            atIso
        )
        return current
    }

    /** Legacy slot delete: removes every entry in the slot, returning the first. */
    fun clearPlanSlot(
        dateIso: String,
        slot: MealSlot,
        actor: HouseholdActor,
        reason: String?,
        atIso: String,
    ): MenuPlanSlot? {
        val date = dateIso.trim()
        require(isDayKey(date)) { "date must be YYYY-MM-DD: $dateIso" }
        val effectiveReason = changeReason(actor, reason, keepUserReason = true)
        val currentEntries = store.menuPlan.value
            .filter { it.date == date && it.slot == slot }
            .sortedWith(compareBy({ it.position }, { it.id }))
        if (currentEntries.isEmpty()) return null
        val ids = currentEntries.mapTo(HashSet()) { it.id }
        store.updateMenuPlan { list -> list.filterNot { it.id in ids } }
        currentEntries.forEach { current ->
            journalOps.append(
                actor,
                effectiveReason,
                ChangeOp.ClearPlanSlot(current, slotTitle(current)),
                atIso
            )
        }
        return currentEntries.first()
    }

    fun completePlanSlotById(
        id: String,
        loggedMealId: String? = null,
        actor: HouseholdActor,
        reason: String?,
        atIso: String,
    ): MenuPlanSlot? {
        val effectiveReason = changeReason(actor, reason, keepUserReason = true)
        val current = store.menuPlan.value.firstOrNull { it.id == id } ?: return null
        if (current.isCompleted) return current
        val completed = current.copy(
            status = MenuPlanSlotStatus.COMPLETED,
            updatedAtIso = atIso,
            loggedMealId = loggedMealId ?: current.loggedMealId,
            completedAtIso = atIso,
        )
        store.updateMenuPlan { list -> list.map { if (it.id == id) completed else it } }
        journalOps.append(
            actor,
            effectiveReason,
            ChangeOp.SetPlanSlot(current, completed, slotTitle(current)),
            atIso
        )
        return completed
    }

    fun skipPlanSlotById(
        id: String,
        actor: HouseholdActor,
        reason: String?,
        atIso: String,
    ): MenuPlanSlot? {
        val effectiveReason = changeReason(actor, reason, keepUserReason = true)
        val current = store.menuPlan.value.firstOrNull { it.id == id } ?: return null
        if (current.isSkipped) return current
        val skipped = current.copy(
            status = MenuPlanSlotStatus.SKIPPED,
            updatedAtIso = atIso,
            loggedMealId = null,
            completedAtIso = null,
        )
        store.updateMenuPlan { list -> list.map { if (it.id == id) skipped else it } }
        journalOps.append(
            actor,
            effectiveReason,
            ChangeOp.SetPlanSlot(current, skipped, slotTitle(current)),
            atIso
        )
        return skipped
    }

    fun reopenPlanSlotById(
        id: String,
        actor: HouseholdActor,
        reason: String?,
        atIso: String,
    ): MenuPlanSlot? {
        val effectiveReason = changeReason(actor, reason, keepUserReason = true)
        val current = store.menuPlan.value.firstOrNull { it.id == id } ?: return null
        if (current.isPlanned) return current
        val reopened = current.copy(
            status = MenuPlanSlotStatus.PLANNED,
            updatedAtIso = atIso,
            loggedMealId = null,
            completedAtIso = null,
            logSequence = current.logSequence + 1,
        )
        store.updateMenuPlan { list -> list.map { if (it.id == id) reopened else it } }
        journalOps.append(
            actor,
            effectiveReason,
            ChangeOp.SetPlanSlot(current, reopened, slotTitle(current)),
            atIso
        )
        return reopened
    }

    fun planFor(dateIso: String): List<MenuPlanSlot> {
        val date = dateIso.trim()
        require(isDayKey(date)) { "date must be YYYY-MM-DD: $dateIso" }
        return store.menuPlan.value.filter { it.date == date }
            .sortedWith(compareBy({ MenuSlotOrder.indexOf(it.slot) }, { it.position }, { it.id }))
    }

    fun getPlan(startDateIso: String?, endDateIso: String?, limit: Int): List<MenuPlanSlot> {
        require(limit in 1..MAX_PLAN_ROWS) { "limit out of range (1..$MAX_PLAN_ROWS): $limit" }
        val (start, end) = validatedRange(startDateIso, endDateIso)
        // The tool promises the NEWEST `limit` slots: select from the newest end, then
        // restore chronological order for display.
        return store.menuPlan.value
            .filter { (start == null || it.date >= start) && (end == null || it.date <= end) }
            .sortedWith(
                compareByDescending<MenuPlanSlot> { it.date }
                    .thenByDescending { MenuSlotOrder.indexOf(it.slot) }
                    .thenByDescending { it.position }
                    .thenByDescending { it.id }
            )
            .take(limit)
            .sortedWith(
                compareBy<MenuPlanSlot> { it.date }
                    .thenBy { MenuSlotOrder.indexOf(it.slot) }
                    .thenBy { it.position }
                    .thenBy { it.id }
            )
    }

    fun computePlanNeeds(startDateIso: String?, endDateIso: String?): List<NeededIngredient> =
        aggregatedNeeds(startDateIso, endDateIso).second

    /** Range-filtered plan entries aggregated per product+compatible unit, paired
     *  with the computed shopping state of those needs.
     *
     *  Only PLANNED entries are shopped for: completed meals were made/consumed,
     *  and skipped meals are deliberately not being made. A recipe entry's `quantity`
     *  is planned servings, scaled from the recipe's ingredient amounts by
     *  `quantity / recipe.servings` (missing/non-positive yield means one whole dish).
     */
    private fun aggregatedNeeds(
        startDateIso: String?,
        endDateIso: String?
    ): Pair<List<AggregatedNeed>, List<NeededIngredient>> {
        val (start, end) = validatedRange(startDateIso, endDateIso)
        val slots = store.menuPlan.value
            .filter { (start == null || it.date >= start) && (end == null || it.date <= end) }
            .filter { it.isPlanned }
        val needs = aggregateNeeds(slots)
        val needed = computeNeededIngredients(
            needs.map { it.ingredient },
            store.products.value,
            store.shoppingItems.value,
        )
        return needs to needed
    }

    fun addPlanNeeds(
        startDateIso: String?,
        endDateIso: String?,
        actor: HouseholdActor,
        reason: String?,
        atIso: String,
        idempotencyKey: String,
    ): HouseholdRepository.AddedPlanNeedsResult {
        val (needs, computed) = aggregatedNeeds(startDateIso, endDateIso)
        val effectiveReason = changeReason(actor, reason, keepUserReason = true)
        val needed = computed.filter { it.shortfallQuantity > 1e-9 }
        if (needed.isEmpty()) {
            return HouseholdRepository.AddedPlanNeedsResult(
                added = emptyList(),
                allOnList = true,
            )
        }
        val sourcesByNeed = needs.groupBy(
            keySelector = { needKey(it.ingredient.productId, it.ingredient.unit) },
            valueTransform = { it.recipeTitles },
        ).mapValues { (_, titleSets) -> titleSets.flatten().toSet() }
        val added = needed.map { line ->
            shoppingOps.addItem(
                name = line.productName,
                quantity = line.shortfallQuantity,
                unit = line.unit,
                actor = actor,
                reason = itemReason(
                    effectiveReason,
                    sourcesByNeed[needKey(line.productId, line.unit)]
                ),
                atIso = atIso,
                idempotencyKey = if (idempotencyKey.isEmpty()) {
                    ""
                } else {
                    "$idempotencyKey:${line.productId}:${Units.key(line.unit)}"
                },
            )
        }
        return HouseholdRepository.AddedPlanNeedsResult(
            added = added,
            allOnList = false,
        )
    }

    fun slotTitle(slot: MenuPlanSlot): String {
        if (slot.recipeId != null) {
            store.recipes.value.firstOrNull { it.id == slot.recipeId }?.let { return it.title }
            return DANGLING_TITLE
        }
        return store.products.value.firstOrNull { it.id == slot.productId }?.name ?: DANGLING_TITLE
    }

    private fun aggregateNeeds(slots: List<MenuPlanSlot>): List<AggregatedNeed> {
        val products = store.products.value.associateBy { it.id }
        val recipes = store.recipes.value.associateBy { it.id }
        val ordered = slots.sortedWith(
            compareBy({ it.date }, { MenuSlotOrder.indexOf(it.slot) }, { it.position }, { it.id })
        )
        val grouped = linkedMapOf<String, MutableNeed>()
        fun accumulate(ingredient: RecipeIngredient, recipeTitle: String?) {
            val product = products[ingredient.productId] ?: return
            val effective = ingredient.copy(
                unit = ingredient.unit?.trim()?.ifEmpty { null } ?: product.defaultUnit,
            )
            val existing = grouped.values.firstOrNull {
                it.productId == effective.productId && Units.compatible(it.unit, effective.unit)
            }
            if (existing == null) {
                grouped[needKey(effective.productId, effective.unit) + "\u0000" + grouped.size] =
                    MutableNeed(
                        productId = effective.productId,
                        quantity = effective.quantity,
                        unit = effective.unit,
                        recipeTitles = if (recipeTitle == null) linkedSetOf() else linkedSetOf(recipeTitle),
                    )
            } else {
                val converted = Units.convert(effective.quantity, effective.unit, existing.unit)
                    ?: effective.quantity
                existing.quantity += converted
                if (recipeTitle != null) existing.recipeTitles += recipeTitle
            }
        }
        for (slot in ordered) {
            if (slot.recipeId != null) {
                val recipe = recipes[slot.recipeId] ?: continue
                val yield = recipe.servings?.takeIf { it > 0.0 } ?: 1.0
                val factor = slot.quantity / yield
                recipe.ingredients.forEach { ingredient ->
                    accumulate(ingredient.copy(quantity = ingredient.quantity * factor), recipe.title)
                }
            } else if (slot.productId != null) {
                accumulate(
                    RecipeIngredient(slot.productId, slot.quantity, slot.unit),
                    recipeTitle = null,
                )
            }
        }
        return grouped.values.map {
            AggregatedNeed(
                ingredient = RecipeIngredient(it.productId, it.quantity, it.unit),
                recipeTitles = it.recipeTitles.toSet(),
            )
        }
    }

    private fun needKey(productId: String, unit: String?): String =
        productId + "\u0000" + Units.key(unit)

    private fun itemReason(provided: String?, recipeTitles: Set<String>?): String {
        val base = provided ?: PLAN_REASON
        val single = recipeTitles?.singleOrNull()
        if (single != null && !base.contains(single, ignoreCase = true)) return "$base · $single"
        return if (base.contains(PLAN_REASON, ignoreCase = true)) base else "$base · $PLAN_REASON"
    }

    private fun validatedRange(startDateIso: String?, endDateIso: String?): Pair<String?, String?> {
        val start = startDateIso?.trim()?.ifEmpty { null }
        val end = endDateIso?.trim()?.ifEmpty { null }
        require(start == null || isDayKey(start)) { "start date must be YYYY-MM-DD: $startDateIso" }
        require(end == null || isDayKey(end)) { "end date must be YYYY-MM-DD: $endDateIso" }
        require(start == null || end == null || start <= end) {
            "start date must not be after end date: $start > $end"
        }
        return start to end
    }

    private fun sameContent(a: MenuPlanSlot, b: MenuPlanSlot): Boolean =
        a.date == b.date && a.slot == b.slot &&
            a.recipeId == b.recipeId && a.productId == b.productId &&
            Units.sameQuantity(a.quantity, b.quantity) && a.unit == b.unit

    private fun newId(): String = UUID.randomUUID().toString()

    companion object {
        const val PLAN_REASON = "Menu plan"

        /** The repository's default plan-read bound; get_menu_plan passes its own
         *  explicit limit (default MAX_PLAN_ROWS) to the same getPlan facade. */
        const val DEFAULT_PLAN_LIMIT = 14

        /** The one row bound for Menu-plan reads; equals the shared explicit-range cap. */
        const val MAX_PLAN_ROWS = app.frank.tools.ToolSchemas.MAX_RANGE_DAYS

        const val DANGLING_TITLE = "?"
    }
}
