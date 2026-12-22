package app.frank.household

import app.frank.nutrition.nf
import app.frank.tools.ToolSchemas
import app.frank.tools.d
import app.frank.tools.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.time.LocalDate

class MenuPlanTools(
    private val repo: HouseholdRepository,
    private val planMeals: PlanMealLogger = PlanMealLogger.Unwired,
) {

    val tools: List<HouseholdTool> = listOf(
        GetMenuPlan(), SetMenuSlot(), SetMenuSlots(), LogMenuSlot(), ClearMenuSlot(),
    )

    private fun slotOf(args: JsonObject, label: String = "slot"): MealSlot =
        slotOf(args.str("slot"), label)

    private fun slotOf(raw: String?, label: String): MealSlot {
        val wire = raw?.trim()?.lowercase()?.replace('-', '_')
            ?: throw IllegalArgumentException("$label: missing required field: slot")
        return SLOT_WIRES[wire] ?: throw IllegalArgumentException(
            "$label: unknown menu-plan slot: $raw. Expected one of: " + SLOT_WIRES.keys.joinToString(", ") + ".",
        )
    }

    private fun dateOrDefault(raw: String?, label: String = "date"): String {
        val day = raw?.trim()?.ifEmpty { null } ?: return LocalDate.now(repo.zone()).toString()
        require(isDayKey(day)) { "$label must be YYYY-MM-DD: $raw" }
        return day
    }

    private fun dateOrToday(args: JsonObject): String = dateOrDefault(args.str("date"))

    private fun limitOf(args: JsonObject): Int {
        val limit = args["limit"]?.jsonPrimitive?.intOrNull ?: MenuPlanOps.MAX_PLAN_ROWS
        if (limit !in 1..MenuPlanOps.MAX_PLAN_ROWS) {
            throw IllegalArgumentException(
                "limit out of range (1..${MenuPlanOps.MAX_PLAN_ROWS}): $limit",
            )
        }
        return limit
    }

    private fun portionsOf(args: JsonObject): Int {
        if (!args.containsKey("servings") || args["servings"] is JsonNull) return 1
        val v = args["servings"]?.jsonPrimitive?.intOrNull
            ?: throw IllegalArgumentException("servings must be a whole number: ${args["servings"]}")
        if (v !in 1..MAX_PORTIONS) {
            throw IllegalArgumentException("servings must be between 1 and $MAX_PORTIONS: $v")
        }
        return v
    }

    private fun plannedServingsOf(args: JsonObject, label: String = "servings"): Double {
        if (!args.containsKey(label) || args[label] is JsonNull) return 1.0
        val v = args.d(label)
            ?: throw IllegalArgumentException("$label must be a number: ${args[label]}")
        if (v <= 0.0 || v > MAX_PLANNED_SERVINGS) {
            throw IllegalArgumentException("$label must be positive and at most ${MAX_PLANNED_SERVINGS.toLong()}: ${nf(v)}")
        }
        return v
    }

    private fun boolOf(args: JsonObject, key: String): Boolean? =
        (args[key] as? JsonPrimitive)?.let { it.booleanOrNull ?: it.contentOrNull?.toBooleanStrictOrNull() }

    private fun planLine(date: String, slot: MenuPlanSlot): String {
        val title = repo.planSlotTitle(slot)
        val detail = if (slot.recipeId != null) {
            val amount = if (slot.quantity != 1.0) " · ${HouseholdRepository.formatQuantity(slot.quantity)} servings" else ""
            "recipe «$title»$amount [entry: ${slot.id}]"
        } else {
            "product $title · ${qtyText(slot.quantity, slot.unit)} [entry: ${slot.id}]"
        }
        val done = when (slot.status) {
            MenuPlanSlotStatus.PLANNED -> ""
            MenuPlanSlotStatus.COMPLETED -> " (completed)"
            MenuPlanSlotStatus.SKIPPED -> " (skipped)"
        }
        return "- $date ${slot.slot.mealType} · $detail$done"
    }

    private fun plannedText(slot: MenuPlanSlot): String =
        if (slot.recipeId != null) {
            val amount = if (slot.quantity != 1.0) " x${HouseholdRepository.formatQuantity(slot.quantity)}" else ""
            "recipe «${repo.planSlotTitle(slot)}»$amount"
        } else {
            "product ${repo.planSlotTitle(slot)} (${qtyText(slot.quantity, slot.unit)})"
        }

    private fun slotFor(args: JsonObject, date: String, slot: MealSlot): MenuPlanSlot? {
        val entryId = args.str("entry_id")?.trim()?.ifEmpty { null }
        val candidates = repo.menuPlan.value
            .filter { it.date == date && it.slot == slot }
            .sortedWith(compareBy({ it.position }, { it.id }))
        if (entryId != null) {
            return candidates.firstOrNull { it.id == entryId }
        }
        return candidates.firstOrNull { it.isPlanned } ?: candidates.firstOrNull()
    }

    private inner class GetMenuPlan : HouseholdTool {
        override val name = "get_menu_plan"
        override val def = def(
            "get_menu_plan",
            "Read the Menu plan: entries with their date, breakfast/lunch/dinner/snack slot, stable entry id, " +
                "servings/quantity, planned|completed|skipped status and content. With no dates it reads today " +
                "through today+6 (seven days). Only the current day's PLANNED entries render as ghosts in the diary; " +
                "log_menu_slot logs one entry to the diary and closes it in one call.",
            ToolSchemas.obj(
                "start_date" to ToolSchemas.str(
                    "Only entries on or after this day (YYYY-MM-DD); omit for today when end_date is also omitted",
                ),
                "end_date" to ToolSchemas.str(
                    "Only entries on or before this day (YYYY-MM-DD); omit for today+6 when start_date is also omitted",
                ),
                "limit" to ToolSchemas.int(
                    "How many entries to return at most (default ${MenuPlanOps.MAX_PLAN_ROWS}; when the window has " +
                        "more entries, the newest are returned)",
                    1,
                    MenuPlanOps.MAX_PLAN_ROWS,
                ),
                required = emptyList(),
            ),
        )

        override suspend fun execute(args: JsonObject): HouseholdToolResult {
            val rawStart = args.str("start_date")?.trim()?.ifEmpty { null }
            val rawEnd = args.str("end_date")?.trim()?.ifEmpty { null }
            if (rawStart != null) require(isDayKey(rawStart)) { "start_date must be YYYY-MM-DD: $rawStart" }
            if (rawEnd != null) require(isDayKey(rawEnd)) { "end_date must be YYYY-MM-DD: $rawEnd" }
            require(rawStart == null || rawEnd == null || rawStart <= rawEnd) {
                "start_date must not be after end_date: $rawStart > $rawEnd"
            }
            val today = LocalDate.now(repo.zone())
            val start = rawStart ?: if (rawEnd == null) today.toString() else null
            val end = rawEnd ?: if (rawStart == null) {
                today.plusDays((DEFAULT_PLAN_DAYS - 1).toLong()).toString()
            } else {
                null
            }
            val slots = repo.getPlan(startDateIso = start, endDateIso = end, limit = limitOf(args))
            if (slots.isEmpty()) return HouseholdToolResult("No planned meals in the requested range.")
            return HouseholdToolResult("Menu plan (${slots.size}):\n" + slots.joinToString("\n") {
                planLine(it.date, it)
            })
        }
    }

    private inner class SetMenuSlot : HouseholdTool {
        override val name = "set_menu_slot"
        override val def = def(
            "set_menu_slot",
            "Set one Menu-plan meal slot to a single entry: a saved Recipe (recipe_id plus optional servings, " +
                "default 1) or a plain product (product_name with optional quantity and unit, default one plain " +
                "count). Autonomous (no confirmation needed), but the call MUST carry the reason. Setting a slot " +
                "replaces all entries currently in that slot (re-planning a completed slot reopens it as planned); " +
                "moving an entry is clear_menu_slot plus this call. Use set_menu_slots to plan several slots in " +
                "one call.",
            ToolSchemas.obj(
                "date" to ToolSchemas.str(ToolSchemas.DAY_DESC),
                "slot" to ToolSchemas.str(
                    ToolSchemas.SLOT_DESC,
                    enum = SLOT_WIRES.keys.toList(),
                ),
                "recipe_id" to ToolSchemas.str("The recipe id from get_recipes (exactly one of recipe_id, product_name)"),
                "servings" to ToolSchemas.num(
                    "How many portions of the recipe this meal plans (default 1; recipe_id only)",
                    exclusiveMinimum = 0.0,
                    maximum = MAX_PLANNED_SERVINGS,
                ),
                "product_name" to ToolSchemas.str("Product name as the user would say it (exactly one of recipe_id, product_name)"),
                "quantity" to ToolSchemas.num(
                    "How much of the product the meal plans (default 1; product_name only)",
                    exclusiveMinimum = 0.0,
                    maximum = MAX_QUANTITY
                ),
                "unit" to ToolSchemas.str(ToolSchemas.UNIT_DESC + " (product_name only)"),
                "append" to ToolSchemas.nullableBool(
                    "true adds a new entry and keeps existing entries in the slot; false/omitted replaces the slot",
                ),
                "reason" to ToolSchemas.str(ToolSchemas.REASON_DESC),
                required = listOf("slot", "reason"),
            ),
        )

        override suspend fun execute(args: JsonObject): HouseholdToolResult {
            val reason = requireReasonForChange(args)
            val slot = slotOf(args)
            val date = dateOrToday(args)
            val recipeId = args.str("recipe_id")?.trim()?.ifEmpty { null }
            val productName = args.str("product_name")?.trim()?.ifEmpty { null }
            val isRecipe = recipeId != null
            val quantity = if (isRecipe) {
                plannedServingsOf(args)
            } else {
                args.d("quantity")?.let { bounded(it) } ?: 1.0
            }
            val unit = if (isRecipe) null else args.str("unit")?.trim()?.ifEmpty { null }
            val append = boolOf(args, "append") == true
            val result = if (append) {
                repo.addPlanSlot(
                    dateIso = date,
                    slot = slot,
                    recipeId = recipeId,
                    productName = productName,
                    quantity = quantity,
                    unit = unit,
                    actor = HouseholdActor.COACH,
                    reason = reason,
                )
            } else {
                repo.setPlanSlot(
                    dateIso = date,
                    slot = slot,
                    recipeId = recipeId,
                    productName = productName,
                    quantity = quantity,
                    unit = unit,
                    actor = HouseholdActor.COACH,
                    reason = reason,
                )
            }
            val what = plannedText(result.slot)
            if (result.unchanged) {
                return HouseholdToolResult("No change: $date ${slot.mealType} already holds $what.")
            }
            return HouseholdToolResult("Planned $date ${slot.mealType}: $what (reason: $reason)." + hintOf(result.mergeHint))
        }

        private fun hintOf(hint: Product?): String = hint?.let {
            "\nNote: the product looks similar to the existing product «${it.name}» [product: ${it.id}]. " +
                "If they are the same thing, tell the user; merge only with their explicit confirmation " +
                "(merge_shopping_products)."
        }.orEmpty()
    }

    private inner class SetMenuSlots : HouseholdTool {
        override val name = "set_menu_slots"
        override val def = def(
            "set_menu_slots",
            "Plan several Menu-plan slots in one call: every entry is validated before anything is written. Each " +
                "entry sets one day's breakfast/lunch/dinner/snack to a saved Recipe (recipe_id plus optional " +
                "servings, default 1) or a plain product (product_name with optional quantity/unit). With append " +
                "true each entry is added alongside existing entries in its slot; otherwise entries upsert their " +
                "slot (replacing that slot's entries). Autonomous (no confirmation needed), but the call MUST " +
                "carry the single reason for the whole batch. Use set_menu_slot for a single slot.",
            ToolSchemas.obj(
                "slots" to ToolSchemas.arr(
                    "Slots to plan (1..$MAX_PLAN_BATCH); entries are applied in order",
                    slotEntrySchema(),
                ),
                "append" to ToolSchemas.nullableBool(
                    "true adds entries after existing ones in each slot; false/omitted replaces each slot",
                ),
                "reason" to ToolSchemas.str(ToolSchemas.REASON_DESC),
                required = listOf("slots", "reason"),
            ),
        )

        override suspend fun execute(args: JsonObject): HouseholdToolResult {
            val reason = requireReasonForChange(args)
            val raw = args["slots"] as? JsonArray
                ?: throw IllegalArgumentException("Missing required field: slots")
            if (raw.size !in 1..MAX_PLAN_BATCH) {
                throw IllegalArgumentException(
                    "slots must hold between 1 and $MAX_PLAN_BATCH entries: ${raw.size} given",
                )
            }
            // Validate every entry before writing anything.
            val entries = raw.mapIndexed { index, element ->
                val label = "slots[$index]"
                try {
                    planEntry(element, label)
                } catch (e: IllegalArgumentException) {
                    throw IllegalArgumentException(e.message ?: "$label is invalid", e)
                }
            }
            val append = boolOf(args, "append") == true
            val results = entries.mapIndexed { index, entry ->
                val label = "slots[$index]"
                try {
                    entry to if (append) {
                        repo.addPlanSlot(
                            dateIso = entry.date,
                            slot = entry.slot,
                            recipeId = entry.recipeId,
                            productName = entry.productName,
                            quantity = entry.quantity,
                            unit = entry.unit,
                            actor = HouseholdActor.COACH,
                            reason = reason,
                        )
                    } else {
                        repo.setPlanSlot(
                            dateIso = entry.date,
                            slot = entry.slot,
                            recipeId = entry.recipeId,
                            productName = entry.productName,
                            quantity = entry.quantity,
                            unit = entry.unit,
                            actor = HouseholdActor.COACH,
                            reason = reason,
                        )
                    }
                } catch (e: IllegalArgumentException) {
                    throw IllegalArgumentException("$label: ${e.message}", e)
                }
            }
            val changed = results.count { !it.second.unchanged }
            val lines = results.joinToString("\n") { (entry, result) ->
                if (result.unchanged) {
                    "- No change: ${entry.date} ${entry.slot.mealType} already holds " +
                        plannedText(result.slot) + "."
                } else {
                    "- Planned ${entry.date} ${entry.slot.mealType}: " +
                        plannedText(result.slot) + "."
                }
            }
            val hints = results.mapNotNull { it.second.mergeHint }.distinctBy { it.id }
            val hint = if (hints.isEmpty()) "" else {
                "\n\nNote: " + hints.joinToString("; ") {
                    "a product looks similar to the existing product «${it.name}» [product: ${it.id}]"
                } + ". If they are the same thing, tell the user; merge only with their explicit confirmation " +
                    "(merge_shopping_products)."
            }
            return HouseholdToolResult(
                "Planned $changed of ${entries.size} slot" + (if (entries.size == 1) "" else "s") +
                    " (reason: $reason).\n$lines$hint",
            )
        }

        private fun planEntry(element: JsonElement, label: String): PlanEntry {
            val obj = element as? JsonObject
                ?: throw IllegalArgumentException("$label must be an object")
            val slot = slotOf(obj, label)
            val date = dateOrDefault(obj.str("date"), "$label.date")
            val recipeId = obj.str("recipe_id")?.trim()?.ifEmpty { null }
            val productName = obj.str("product_name")?.trim()?.ifEmpty { null }
            if ((recipeId == null) == (productName == null)) {
                throw IllegalArgumentException(
                    "$label: pass exactly one of recipe_id, product_name",
                )
            }
            val recipe = recipeId?.let {
                repo.recipeById(it) ?: throw IllegalArgumentException("$label: no recipe found: $it")
            }
            val quantity = if (recipe != null) {
                plannedServingsOf(obj, "$label.servings")
            } else {
                obj.d("quantity")?.let {
                    if (it <= 0.0 || it > MAX_QUANTITY) {
                        throw IllegalArgumentException(
                            "$label.quantity: must be positive and at most ${MAX_QUANTITY.toLong()}: ${nf(it)}",
                        )
                    }
                    it
                } ?: 1.0
            }
            return PlanEntry(
                date = date,
                slot = slot,
                recipeId = recipe?.id,
                productName = productName,
                quantity = quantity,
                unit = if (recipe != null) null else obj.str("unit")?.trim()?.ifEmpty { null },
            )
        }
    }

    private inner class LogMenuSlot : HouseholdTool {
        override val name = "log_menu_slot"
        override val def = def(
            "log_menu_slot",
            "Log a planned Menu-plan entry to the nutrition diary and close it as completed in one call. Use " +
                "entry_id to pick a specific entry when the slot has several; without it the first planned entry " +
                "in the slot is used. log_to_diary defaults to true. For a Recipe entry the recipe's stored " +
                "nutrition is scaled to the servings eaten (pass servings; default 1), so never re-estimate it. " +
                "For a product entry pass description plus its nutrition if known (calories_kcal, protein_g, " +
                "carbs_g, fat_g). Caffeine is not part of this seam: log caffeine drinks with log_meals instead. " +
                "Pass log_to_diary: false when the meal was already logged by hand and only the entry needs " +
                "closing. Autonomous: no confirmation needed, but the call MUST carry the reason.",
            ToolSchemas.obj(
                "date" to ToolSchemas.str(ToolSchemas.DAY_DESC),
                "slot" to ToolSchemas.str(
                    ToolSchemas.SLOT_DESC,
                    enum = SLOT_WIRES.keys.toList(),
                ),
                "entry_id" to ToolSchemas.str("Optional plan entry id from get_menu_plan when the slot has several"),
                "log_to_diary" to ToolSchemas.nullableBool(
                    "true (default) logs the meal and closes the entry; false closes it only (already logged by hand)",
                ),
                "servings" to ToolSchemas.int(
                    "How many servings of the recipe were eaten (default 1; recipe entries only)",
                    minimum = 1,
                    maximum = MAX_PORTIONS,
                ),
                "description" to ToolSchemas.str(
                    "What was eaten (required for a product entry logged to the diary; ignored for recipe entries)",
                ),
                "calories_kcal" to ToolSchemas.num(
                    "Calories of the product meal (product entries only)",
                    minimum = 0.0,
                    maximum = MAX_NUTRITION,
                ),
                "protein_g" to ToolSchemas.num(
                    "Protein in grams of the product meal (product entries only)",
                    minimum = 0.0,
                    maximum = MAX_NUTRITION,
                ),
                "carbs_g" to ToolSchemas.num(
                    "Carbohydrates in grams of the product meal (product entries only)",
                    minimum = 0.0,
                    maximum = MAX_NUTRITION,
                ),
                "fat_g" to ToolSchemas.num(
                    "Fat in grams of the product meal (product entries only)",
                    minimum = 0.0,
                    maximum = MAX_NUTRITION,
                ),
                "reason" to ToolSchemas.str(ToolSchemas.REASON_DESC),
                required = listOf("slot", "reason"),
            ),
        )

        override suspend fun execute(args: JsonObject): HouseholdToolResult {
            val reason = requireReasonForChange(args)
            val slot = slotOf(args)
            val date = dateOrToday(args)
            val logToDiary = boolOf(args, "log_to_diary") ?: true
            val current = slotFor(args, date, slot)
                ?: throw IllegalArgumentException(
                    "No planned meal on $date ${slot.mealType}: plan it first with set_menu_slot.",
                )
            if (!current.isPlanned) {
                val state = if (current.isCompleted) "completed" else "skipped"
                return HouseholdToolResult(
                    "$date ${slot.mealType} («${repo.planSlotTitle(current)}») was already $state; nothing logged.",
                )
            }
            if (!logToDiary) {
                val closed = repo.completePlanSlotById(
                    id = current.id,
                    loggedMealId = null,
                    actor = HouseholdActor.COACH,
                    reason = reason,
                ) ?: throw IllegalArgumentException("No planned meal on $date ${slot.mealType}.")
                return HouseholdToolResult(
                    "Closed $date ${slot.mealType} («${repo.planSlotTitle(closed)}») as completed; " +
                        "nothing logged to the diary.",
                )
            }

            val portions = portionsOf(args)
            val productNutrition: PlanMeal?
            val description = if (current.recipeId != null) {
                repo.recipeById(current.recipeId)
                    ?: throw IllegalArgumentException(
                        "The $date ${slot.mealType} entry points at a recipe that no longer exists: re-plan the " +
                            "entry with set_menu_slot.",
                    )
                productNutrition = null
                null
            } else {
                val text = args.str("description")?.trim()?.ifEmpty { null }
                    ?: throw IllegalArgumentException(
                        "The $date ${slot.mealType} entry holds a product, so logging it needs a description.",
                    )
                productNutrition = PlanMeal(
                    description = text,
                    mealType = slot.mealType,
                    calories = nutritionOf(args, "calories_kcal"),
                    proteinG = nutritionOf(args, "protein_g"),
                    carbsG = nutritionOf(args, "carbs_g"),
                    fatG = nutritionOf(args, "fat_g"),
                )
                text
            }
            val result = planMeals.log(
                PlanMealLogRequest(
                    slotId = current.id,
                    description = description,
                    portions = portions,
                    note = null,
                    productNutrition = productNutrition,
                    actor = HouseholdActor.COACH,
                    reason = reason,
                    atIso = Instant.now().toString(),
                )
            )
            val mealTitle = productNutrition?.description ?: repo.planSlotTitle(current)
            val loggedText = if (result.deduplicated) {
                "Already logged «$mealTitle» (same entry and attempt); no duplicate was written."
            } else {
                "Logged «$mealTitle» to the diary."
            }
            return HouseholdToolResult(
                "$loggedText Closed $date ${slot.mealType} («${repo.planSlotTitle(result.completed)}») as completed.",
            )
        }

        private fun nutritionOf(args: JsonObject, key: String): Double? {
            val v = args.d(key) ?: return null
            if (v !in 0.0..MAX_NUTRITION) {
                throw IllegalArgumentException("$key must be between 0 and ${MAX_NUTRITION.toLong()}: ${nf(v)}")
            }
            return v
        }
    }

    private inner class ClearMenuSlot : HouseholdTool {
        override val name = "clear_menu_slot"
        override val def = def(
            "clear_menu_slot",
            "Clear a Menu-plan entry or a whole meal slot. With entry_id, removes just that entry; without it, " +
                "removes every entry in the day's slot. The clear is reversible from the plan's snackbar; the " +
                "undo journal is session-only, so no confirmation is needed. The call MUST carry the reason.",
            ToolSchemas.obj(
                "date" to ToolSchemas.str(ToolSchemas.DAY_DESC),
                "slot" to ToolSchemas.str(
                    ToolSchemas.SLOT_DESC,
                    enum = SLOT_WIRES.keys.toList(),
                ),
                "entry_id" to ToolSchemas.str("Optional plan entry id; omit to clear all entries in the slot"),
                "reason" to ToolSchemas.str("Why the entry/slot is cleared"),
                required = listOf("slot", "reason"),
            ),
        )

        override suspend fun execute(args: JsonObject): HouseholdToolResult {
            val slot = slotOf(args)
            val date = dateOrToday(args)
            val reason = requireReasonForChange(args)
            val entryId = args.str("entry_id")?.trim()?.ifEmpty { null }
            val cleared = if (entryId != null) {
                val entry = repo.planEntryById(entryId)
                    ?: throw IllegalArgumentException("No planned meal found: $entryId.")
                require(entry.date == date && entry.slot == slot) {
                    "entry_id $entryId is not on $date ${slot.mealType}"
                }
                repo.clearPlanSlotById(entryId, HouseholdActor.COACH, reason)
            } else {
                repo.clearPlanSlot(date, slot, HouseholdActor.COACH, reason)
            } ?: throw IllegalArgumentException("No planned meal on $date ${slot.mealType}: nothing to clear.")
            return HouseholdToolResult(
                "Cleared $date ${slot.mealType} («${repo.planSlotTitle(cleared)}»).",
            )
        }
    }

    private data class PlanEntry(
        val date: String,
        val slot: MealSlot,
        val recipeId: String?,
        val productName: String?,
        val quantity: Double,
        val unit: String?,
    )

    /** The per-slot object of [SetMenuSlots]. */
    private fun slotEntrySchema(): JsonObject = ToolSchemas.obj(
        "date" to ToolSchemas.str(ToolSchemas.DAY_DESC),
        "slot" to ToolSchemas.str(
            ToolSchemas.SLOT_DESC,
            enum = SLOT_WIRES.keys.toList(),
        ),
        "recipe_id" to ToolSchemas.str("The recipe id from get_recipes (exactly one of recipe_id, product_name)"),
        "servings" to ToolSchemas.num(
            "How many portions of the recipe this meal plans (default 1; recipe_id only)",
            exclusiveMinimum = 0.0,
            maximum = MAX_PLANNED_SERVINGS,
        ),
        "product_name" to ToolSchemas.str(
            "Product name as the user would say it (exactly one of recipe_id, product_name)",
        ),
        "quantity" to ToolSchemas.num(
            "How much of the product the meal plans (default 1; product_name only)",
            exclusiveMinimum = 0.0,
            maximum = MAX_QUANTITY,
        ),
        "unit" to ToolSchemas.str(ToolSchemas.UNIT_DESC + " (product_name only)"),
        required = listOf("slot"),
    )

    companion object {
        /** How many days the no-argument plan read covers: today through today+6. */
        private const val DEFAULT_PLAN_DAYS = 7

        /** One logged meal never carries more portions than this. */
        private const val MAX_PORTIONS = 100

        /** A recipe plan entry never plans more than this many servings. */
        private const val MAX_PLANNED_SERVINGS = 100.0

        /** One planning batch never holds more slots than this. */
        private const val MAX_PLAN_BATCH = 50

        /** Matches the recipe tools' nutrition bound. */
        private const val MAX_NUTRITION = 100_000.0

        private val SLOT_WIRES = linkedMapOf(
            "breakfast" to MealSlot.BREAKFAST,
            "lunch" to MealSlot.LUNCH,
            "dinner" to MealSlot.DINNER,
            "snack" to MealSlot.SNACK,
        )
    }
}
