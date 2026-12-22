package app.frank.nutrition

import app.frank.chatwidgets.BundledWidgetUris
import app.frank.tools.NullPolicy
import app.frank.tools.ToolSchemas
import app.frank.tools.arg
import app.frank.tools.d
import app.frank.tools.requireStr
import app.frank.tools.resolve
import app.frank.tools.str
import app.frank.tools.strictDoubleOrNull
import app.frank.tools.strictStringOrNull
import app.frank.widgetpayload.LoggedMealInfo
import app.frank.widgetpayload.MealLoggedPayload
import app.frank.widgetpayload.toStructuredContent
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

class MealsTools(repo: NutritionRepository, widgets: WidgetsDisplayPort) :
    NutritionToolGroup(repo, widgets) {

    val tools: List<NutritionTool> = listOf(
        LogMeals(), UpdateMeal(), DeleteMeal(),
        GetMealsByDateRange(), SearchMeals(),
    )


    private inner class LogMeals : NutritionTool {
        override val name = "log_meals"
        override val def = def(
            "log_meals",
            "Log one or more confirmed meals in a single call: one row per meal the user has confirmed. Several meals confirmed together — a whole day at once (breakfast, lunch, dinner, snacks) or several dishes — go in ONE call; never call this tool in a loop. If the user doesn't specify the quantity or portion size, ask how much they ate before estimating. When the user gives a barcode (typed, or read from a photo of the package), transcribe the digits and call lookup_barcode first to get the product's label data, then scale it to the amount eaten; fall back to estimation only when no product is found. When logging from a photo of a plated/prepared meal: identify each dish, establish whether it is restaurant/takeout or homemade (ask which restaurant and where; chains publish per-item nutrition and independent places publish ingredient lists that reveal butter, cream, oil and sugar; ask the user for the menu's nutrition figures when they have them; for restaurant servings ask how much of it they actually ate). Estimate portions in household measures the user can eyeball (cups, spoons, pieces, slices); never guess gram weights from a photo. Call search_meals to see how similar meals were logged before, then interview the user across turns: ONE question per message, covering which variation each dish is, how much they ate, and photo-invisible ingredients (oil, sugar, sauce, what a drink was made with), until nothing is left open. Do NOT log after a single confirmation round: confirm the full meal summary with the user before logging it, one question at a time when information is missing, and log only when every open question is resolved and the user approved that summary (or told you to stop asking and just log it). Write the confirmed household-measure portions into the description itself. " +
                NUTRIENT_COVERAGE +
                " Do not call get_goal_progress afterwards: this result already includes each affected day's progress against goals. Maximum 50 meals per call. Atomic: if any row fails validation nothing is written and the error names the failing index; fix that row and re-send the whole array (identical retries are idempotent).",
            ToolSchemas.obj(
                "meals" to mealsSchema(),
                required = listOf("meals"),
            ),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            val rows = args["meals"] as? JsonArray
                ?: throw IllegalArgumentException("Missing required field: meals")
            if (rows.isEmpty() || rows.size > 50) throw IllegalArgumentException("meals must carry 1 to 50 entries")

            data class Parsed(
                val fields: NutritionRepository.MealFields,
                val iso: String,
                val idempotencyKey: String
            )

            val tzNotes = LinkedHashSet<String>()
            val parsed = rows.mapIndexed { idx, el ->
                val row = el as? JsonObject
                    ?: throw IllegalArgumentException("meals[$idx] must be an object")
                try {
                    val fields = NutritionRepository.MealFields(
                        description = requireStr(row, "description").take(2000),
                        mealType = validateMealType(requireStr(row, "meal_type")),
                        calories = NutrientBounds.require("calories", row.d("calories")),
                        proteinG = NutrientBounds.require("protein_g", row.d("protein_g")),
                        carbsG = NutrientBounds.require("carbs_g", row.d("carbs_g")),
                        fatG = NutrientBounds.require("fat_g", row.d("fat_g")),
                        fiberG = NutrientBounds.require("fiber_g", row.d("fiber_g")),
                        sugarG = NutrientBounds.require("sugar_g", row.d("sugar_g")),
                        caffeineMg = NutrientBounds.require("caffeine_mg", row.d("caffeine_mg")),
                        sodiumMg = NutrientBounds.require("sodium_mg", row.d("sodium_mg")),
                        notes = row.str("notes")?.take(4000),
                        items = parseMealItems(row),
                    )
                    val (iso, tzNote) = resolveLoggedAt(row.str("logged_at"))
                    if (tzNote.isNotBlank()) tzNotes += tzNote
                    Parsed(fields, iso, row.str("idempotency_key") ?: "")
                } catch (e: IllegalArgumentException) {
                    throw IllegalArgumentException("meals[$idx]: " + (e.message ?: "invalid meal"))
                }
            }

            // Rows after the first get a position-scoped content key: two genuinely
            // identical rows in one batch are separate meals, while a replayed batch
            // (same rows, same positions) still dedupes and a lone first row keeps
            // the plain content key.
            val logged = parsed.mapIndexed { idx, p ->
                repo.logMeal(
                    p.fields,
                    p.iso,
                    p.idempotencyKey,
                    autoKeyScope = if (idx == 0) "" else "$idx"
                )
            }
            val fresh = logged.count { !it.deduplicated }
            val dupes = logged.size - fresh
            val header = buildString {
                append("Logged ").append(fresh).append(if (fresh == 1) " meal" else " meals")
                if (dupes > 0) append(", ").append(dupes)
                    .append(" already logged (idempotent retry)")
                append(":")
            }
            val body = logged.joinToString("\n\n---\n\n") { formatMealWithItems(it.meal) }
            val dates = logged.map { it.meal.diaryDayKey(zone()) }
                .filterNotNullTo(LinkedHashSet())
            val text = header + "\n" + body + batchProgress(dates) +
                batchMissingNutrientNote(logged.map { it.meal }) + tzNotes.joinToString("")
            // The widget and payload describe one day at a time: a multi-date batch
            // reports the last affected date (the one the summary line names last).
            val lastDate = dates.lastOrNull()
            return NutritionToolResult(
                text = text,
                widgetUri = lastDate?.let { widget(BundledWidgetUris.MEAL_LOGGED_WIDGET_URI) },
                structuredContent = lastDate?.let { date ->
                    batchProgressPayload(
                        date,
                        logged.map { m -> m.meal }
                            .filter { it.diaryDayKey(zone()) == date },
                    ).toStructuredContent()
                },
            )
        }
    }

    private inner class UpdateMeal : NutritionTool {
        override val name = "update_meal"
        override val def = def(
            "update_meal",
            "Update any fields of an existing meal. Pass only the fields to change; omitted fields keep their value. Applies the same completeness rules as log_meals (send fiber_g and sugar_g; deliberate caffeine_mg; send sodium_mg when it is knowable).",
            ToolSchemas.obj(
                "id" to ToolSchemas.str("The meal id to update"),
                "description" to ToolSchemas.str("What was eaten"),
                "meal_type" to ToolSchemas.str(
                    "Type of meal",
                    enum = listOf("breakfast", "lunch", "dinner", "snack")
                ),
                "calories" to ToolSchemas.num("Total calories", 0.0, 10_000.0),
                "protein_g" to ToolSchemas.num("Protein in grams", 0.0, 10_000.0),
                "carbs_g" to ToolSchemas.num("Carbohydrates in grams", 0.0, 10_000.0),
                "fat_g" to ToolSchemas.num("Fat in grams", 0.0, 10_000.0),
                "fiber_g" to ToolSchemas.num(FIBER_DESC, 0.0, 10_000.0),
                "sugar_g" to ToolSchemas.num(SUGAR_DESC, 0.0, 10_000.0),
                "caffeine_mg" to ToolSchemas.num(CAFFEINE_DESC, 0.0, 100_000.0),
                "sodium_mg" to ToolSchemas.num(SODIUM_DESC, 0.0, 100_000.0),
                "logged_at" to ToolSchemas.str(ToolSchemas.LOGGED_AT_DESC),
                "notes" to ToolSchemas.str("Additional notes"),
                "items" to itemsSchema("Replace the meal's individual foods with this array. When present, the meal totals and description are recomputed from them."),
                required = listOf("id"),
            ),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            val id = requireStr(args, "id")
            val existing = repo.meals.value.firstOrNull { it.id == id }
                ?: throw IllegalArgumentException("Meal not found: $id")
            // Three-way semantics like update_weight/update_measurement: an absent or
            // explicitly null logged_at keeps the stored timestamp — only a real
            // value re-stamps it, never a silent "now".
            val (iso, tzNote) = args.arg("logged_at") { resolveLoggedAt(it.strictStringOrNull()) }
                .resolve(NullPolicy.KEEP, existing.loggedAtIso to "")
            var updatedMeal = existing
            repo.updateMeal(id) { m ->
                val next = m.copy(
                    description = args.str("description")?.take(2000) ?: m.description,
                    mealType = args.str("meal_type")?.let { validateMealType(it) } ?: m.mealType,
                    calories = updatableNutrient(args, "calories", m.calories),
                    proteinG = updatableNutrient(args, "protein_g", m.proteinG),
                    carbsG = updatableNutrient(args, "carbs_g", m.carbsG),
                    fatG = updatableNutrient(args, "fat_g", m.fatG),
                    fiberG = updatableNutrient(args, "fiber_g", m.fiberG),
                    sugarG = updatableNutrient(args, "sugar_g", m.sugarG),
                    caffeineMg = updatableNutrient(args, "caffeine_mg", m.caffeineMg),
                    sodiumMg = updatableNutrient(args, "sodium_mg", m.sodiumMg),
                    loggedAtIso = iso,
                    // An absent field keeps the stored notes, an explicit JSON null
                    // clears them, and a present non-string is a loud error: str()
                    // would stringify a number, so a typo could overwrite stored text.
                    notes = args.arg("notes") { element ->
                        val primitive = element as? JsonPrimitive
                        if (primitive == null || !primitive.isString) {
                            throw IllegalArgumentException("notes must be a string")
                        }
                        primitive.content.take(4000)
                    }.resolve(NullPolicy.CLEAR, m.notes, null),
                )
                updatedMeal = next
                next
            }
            if (args.containsKey("items")) {
                updatedMeal = repo.replaceMealItems(id, parseMealItems(args)) ?: updatedMeal
            }
            val progress = progressSection(updatedMeal)
            val text = "Meal updated:\n" + formatMealWithItems(updatedMeal) + progress +
                missingNutrientNote(updatedMeal) + tzNote
            return NutritionToolResult(
                text = text,
                widgetUri = widget(BundledWidgetUris.MEAL_LOGGED_WIDGET_URI),
                structuredContent = mealProgressPayload(updatedMeal, "updated").toStructuredContent(),
            )
        }
    }

    private inner class DeleteMeal : NutritionTool {
        override val name = "delete_meal"
        override val def = def(
            "delete_meal",
            "Delete a meal by ID: permanent, with no undo. DESTRUCTIVE: ask the user first; the call is refused " +
                "without their confirmation.",
            ToolSchemas.obj(
                "id" to ToolSchemas.str("The meal id to delete"),
                "confirm" to ToolSchemas.CONFIRM_DESC,
                required = listOf("id"),
            ),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            val id = requireStr(args, "id")
            requireConfirmed(args, "Deleting meal $id")
            val ok = repo.deleteMeal(id)
            if (!ok) throw IllegalArgumentException("Meal not found: $id")
            return NutritionToolResult("Meal deleted (id: $id).")
        }
    }

    private inner class GetMealsByDateRange : NutritionTool {
        override val name = "get_meals_by_date_range"
        override val def = def(
            "get_meals_by_date_range",
            "Get all meals between two dates (inclusive), grouped by day. Omit both dates for today; pass one date alone for an open-ended range. A single call covers at most 366 days.",
            ToolSchemas.obj(
                "start_date" to ToolSchemas.str(
                    "Start date (YYYY-MM-DD). Omit to start from the earliest logged meal; omit both dates for today. The range may span at most 366 days.",
                ),
                "end_date" to ToolSchemas.str(
                    "End date (YYYY-MM-DD). Omit to end today; omit both dates for today. The range may span at most 366 days.",
                ),
            ),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            val today = todayInTz(zone())
            val startArg = args.str("start_date")?.let { validateDate(it) }
            val endArg = args.str("end_date")?.let { validateDate(it) }
            val start = startArg
                ?: if (endArg == null) today else earliestMealDay() ?: endArg
            val end = endArg ?: today
            // A schema bound cannot cap a date span: check it here, like boundedInt.
            if (dateDiffDays(start, end) + 1 > MAX_RANGE_DAYS) {
                throw IllegalArgumentException("date range too large (max $MAX_RANGE_DAYS days)")
            }
            val meals = repo.meals.value.filter { m ->
                m.isInDiaryDayRange(zone(), start, end)
            }
            val text = if (meals.isEmpty()) {
                "No meals found between $start and $end."
            } else {
                val byDate = groupByDayKey(meals, zone(), zoneOf = { it.logZone(zone()) }) { it.loggedAtIso }
                byDate.entries.joinToString("\n\n===\n\n") { (date, dateMeals) ->
                    "## " + date + " (" + dateMeals.size + " meal" + (if (dateMeals.size == 1) "" else "s") + ")\n\n" +
                        dateMeals.joinToString("\n\n---\n\n") { formatMealWithItems(it) }
                }
            }
            return NutritionToolResult(text)
        }

        private fun earliestMealDay(): String? =
            repo.meals.value.mapNotNull { it.diaryDayKey(zone()) }.minOrNull()
    }

    private inner class SearchMeals : NutritionTool {
        override val name = "search_meals"
        override val def = def(
            "search_meals",
            SEARCH_MEALS_DESC,
            ToolSchemas.obj(
                "queries" to ToolSchemas.arr(
                    "Keyword alternatives, each a short food name like 'oatmeal' or 'chicken salad' (all words of one alternative must match; alternatives are OR'd). Include the food name in every language the user may have logged in: typically the conversation language plus English. Omit (or pass an empty list) to list the most frequently logged foods instead.",
                    ToolSchemas.str("Food keyword")
                ),
                "days" to ToolSchemas.int(
                    "How far back to search, in days (default 365); keyword searches only.",
                    1,
                    3650
                ),
                "limit" to ToolSchemas.int("Max matching entries to analyze (default 50); keyword searches only.", 1, 100),
            ),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            val queriesRaw: JsonElement? = args["queries"]
            val queries: List<String> = when (queriesRaw) {
                is JsonArray -> queriesRaw.mapNotNull { it.jsonPrimitive.contentOrNull }
                    .filter { it.isNotBlank() }

                is JsonPrimitive -> queriesRaw.contentOrNull?.takeIf { it.isNotBlank() }
                    ?.let { listOf(it) } ?: emptyList()

                else -> emptyList()
            }.take(5)
            if (queries.isEmpty()) return NutritionToolResult(frequentFoodsText())
            val days = args.boundedInt("days", 365, 1..3650)
            val limit = args.boundedInt("limit", 50, 1..100)
            return NutritionToolResult(searchMealsText(queries, days, limit))
        }
    }

    private fun progressSection(meal: Meal): String =
        meal.diaryDayKey(zone())?.let { progressSectionForDate(it) } ?: ""

    private fun progressSectionForDate(date: String): String {
        val goals = repo.goals.value
        if (goals.isEmpty) return NO_GOALS_NOTE
        val waterOn = repo.settings.value.waterTrackingEnabled
        val meals = repo.mealsOn(date)
        val totals = sumMeals(meals)
            .copy(waterMl = if (waterOn) repo.waterOn(date).sumOf { it.amountMl } else 0)
        return "\n\nDaily progress (" + date + "):\n" + formatProgress(
            totals,
            goals,
            nutrientPresence(meals),
            includeWater = waterOn
        )
    }

    /** One per-date progress block (the last affected date) plus a single summary
     *  line naming the other days: a multi-date batch must not paste a progress
     *  block per day into the model's context. */
    private fun batchProgress(dates: Set<String>): String {
        if (dates.isEmpty()) return ""
        if (repo.goals.value.isEmpty) return NO_GOALS_NOTE
        val dateList = dates.toList()
        val last = dateList.last()
        val others = dateList.dropLast(1)
        val summary = if (others.isEmpty()) "" else
            "\n\n" + others.size + " other day" + (if (others.size == 1) "" else "s") +
                " updated: " + others.joinToString(", ")
        return progressSectionForDate(last) + summary
    }

    private fun batchMissingNutrientNote(meals: List<Meal>): String {
        val gaps = listOf(
            "fiber_g" to meals.filter { it.fiberG == null }.map { it.id },
            "sugar_g" to meals.filter { it.sugarG == null }.map { it.id },
        ).filter { it.second.isNotEmpty() }
        if (gaps.isEmpty()) return ""
        return "\n\n(Not recorded: " + gaps.joinToString("; ") { (nutrient, ids) ->
            nutrient + " on " + ids.joinToString(", ")
        } + ". A missing value is not a zero: it leaves the whole day out of that nutrient's totals, averages and goal line. " +
            "Estimate the value from the ingredients (0 where the food genuinely has none) and fill it in with update_meal.)"
    }

    private fun searchMealsText(queries: List<String>, days: Int, limit: Int): String {
        val zone = zone()
        // Calendar-day window, like every other day-scoped reader (dayKeyWithinRange):
        // a rolling 24h cutoff would drop the oldest day asymmetrically.
        val endDate = todayInTz(zone)
        val startDate = shiftLocalDate(endDate, -(days - 1L))
        fun matches(m: Meal): Boolean {
            val itemNames = repo.mealItemsFor(m.id).joinToString(" ") { it.name }
            val hay = (m.description + " " + (m.notes ?: "") + " " + itemNames).lowercase()
            return queries.any { q ->
                q.lowercase().split(Regex("\\s+")).all { w -> hay.contains(w) }
            }
        }

        val all = repo.meals.value
            .filter { m -> m.isInDiaryDayRange(zone, startDate, endDate) && matches(m) }
            .sortedByLoggedAtDescending { it.loggedAtIso }
        if (all.isEmpty()) {
            val label = queries.joinToString(" / ") { "\"" + it + "\"" }
            return "No past meals matching $label in the last $days days. If logging from a photo, proceed with your own portion assumptions, but with no past variations to draw on, you have MORE to ask about, not less. Interview the user one question per message about the amount eaten and about ingredients the photo cannot show (oil, butter, sugar, sauce, what a drink was made with) before calling log_meals."
        }

        // Report the true match count, then say how many entries the variations
        // below were derived from: the cap bounds the analysis, not the report.
        val matched = all.take(limit)
        val groups = groupMealVariations(matched, zone)

        val label = queries.joinToString(" / ") { "\"" + it + "\"" }
        val sb = StringBuilder()
        sb.append("Found ").append(all.size).append(" past meals matching ").append(label)
            .append(" in the last ").append(days).append(" days")
        if (all.size > matched.size) {
            sb.append(" (analyzing the most recent ").append(matched.size).append(")")
        }
        sb.append(".\n\nRecurring variations:\n")
        groups.forEachIndexed { i, v ->
            sb.append(i + 1).append(". ").append(v.description)
                .append(" (").append(v.count).append(" time").append(if (v.count == 1) "" else "s")
            if (v.lastDate.isNotBlank()) sb.append(", last ").append(v.lastDate)
            sb.append(")")
            val typical = listOfNotNull(
                v.calories?.let { "~$it kcal" },
                v.proteinG?.let { "P " + nf1(it) + "g" },
                v.carbsG?.let { "C " + nf1(it) + "g" },
                v.fatG?.let { "F " + nf1(it) + "g" },
            )
            if (typical.isNotEmpty()) sb.append(" · typically ").append(typical.joinToString(", "))
            sb.append("\n")
        }
        sb.append("\nMost recent matching entries:\n")
        matched.take(5).forEach { m ->
            val date = m.diaryDayKey(zone) ?: return@forEach
            sb.append("- ").append(date).append(" ").append(m.mealType).append(": ")
                .append(m.description)
            m.calories?.let { sb.append(" · ").append(nfInt(it)).append(" kcal") }
            sb.append(" [id: ").append(m.id).append("]\n")
        }
        sb.append("\nWhen re-logging, ask which variation and how much before calling log_meals.")
        return sb.toString()
    }

    /** The no-queries answer: the user's usual foods, most logged first. Rendering
     *  is the same "count · last date · typically ~kcal/P/C/F" block the retired
     *  frequent-foods reader printed, capped at [MAX_FREQUENT_FOODS]. */
    private fun frequentFoodsText(): String {
        val groups = groupMealVariations(repo.meals.value, zone())
        if (groups.isEmpty()) {
            return "No meals have been logged yet, so there are no recurring foods to report. " +
                "Use log_meals and this list fills in as entries repeat."
        }
        val shown = groups.take(MAX_FREQUENT_FOODS)
        val sb = StringBuilder("Frequently logged foods")
        sb.append(" (").append(shown.size).append(" of ").append(groups.size)
            .append(", most logged first):")
        shown.forEachIndexed { index, v ->
            sb.append("\n").append(index + 1).append(". ").append(v.display)
                .append(" — ").append(v.count).append(" time").append(if (v.count == 1) "" else "s")
            if (v.lastDate.isNotBlank()) sb.append(", last ").append(v.lastDate)
            val typical = listOfNotNull(
                v.calories?.let { "~$it kcal" },
                v.proteinG?.let { "P " + nf1(it) + "g" },
                v.carbsG?.let { "C " + nf1(it) + "g" },
                v.fatG?.let { "F " + nf1(it) + "g" },
            )
            if (typical.isNotEmpty()) sb.append(" · typically ").append(typical.joinToString(", "))
            if (v.mealType.isNotBlank()) sb.append(" (").append(v.mealType).append(")")
        }
        sb.append(
            "\n\nTypical macros are the median of that food's logged entries: use them as a starting " +
                "estimate when the user re-logs it, and ask about the portion when it may differ.",
        )
        return sb.toString()
    }

    private fun formatMealWithItems(meal: Meal): String {
        val items = repo.mealItemsFor(meal.id)
        if (items.isEmpty()) return formatMeal(meal)
        val lines = items.mapIndexed { index, item ->
            val portion = listOfNotNull(
                item.quantity?.let { nf(it) + (item.unit?.let { u -> " " + u } ?: "") },
                item.grams?.let { nf(it) + " g" },
            ).joinToString(" · ").ifBlank { "portion not recorded" }
            val kcal = item.calories?.let { " · " + nfInt(it) + " kcal" } ?: ""
            "${index + 1}. ${item.name} ($portion)$kcal"
        }
        return formatMeal(meal) + "\nItems:\n" + lines.joinToString("\n")
    }

    private fun mealsSchema(): JsonObject = JsonObject(
        ToolSchemas.arr(
            "The confirmed meals, in the order the user listed them. 1 to 50 per call.",
            ToolSchemas.obj(
                "description" to ToolSchemas.str("What was eaten"),
                "meal_type" to ToolSchemas.str(
                    "Type of meal (breakfast, lunch, dinner, or snack). Always ask the user if not provided.",
                    enum = listOf("breakfast", "lunch", "dinner", "snack")
                ),
                "calories" to ToolSchemas.num("Total calories", 0.0, 10_000.0),
                "protein_g" to ToolSchemas.num("Protein in grams", 0.0, 10_000.0),
                "carbs_g" to ToolSchemas.num("Carbohydrates in grams", 0.0, 10_000.0),
                "fat_g" to ToolSchemas.num("Fat in grams", 0.0, 10_000.0),
                "fiber_g" to ToolSchemas.num(FIBER_DESC, 0.0, 10_000.0),
                "sugar_g" to ToolSchemas.num(SUGAR_DESC, 0.0, 10_000.0),
                "caffeine_mg" to ToolSchemas.num(CAFFEINE_DESC, 0.0, 100_000.0),
                "sodium_mg" to ToolSchemas.num(SODIUM_DESC, 0.0, 100_000.0),
                "logged_at" to ToolSchemas.str(ToolSchemas.LOGGED_AT_DESC),
                "notes" to ToolSchemas.str("Additional notes"),
                "idempotency_key" to ToolSchemas.str(ToolSchemas.IDEMPOTENCY_DESC),
                "items" to itemsSchema("Optional individual foods/products. When present, the meal totals and description are recomputed from them."),
                required = listOf("description", "meal_type"),
            ),
        ) + ("minItems" to JsonPrimitive(1)) + ("maxItems" to JsonPrimitive(50))
    )

    private fun itemsSchema(description: String): JsonObject = JsonObject(
        ToolSchemas.arr(
            description,
            ToolSchemas.obj(
                "name" to ToolSchemas.str("Food or product name"),
                "quantity" to ToolSchemas.num("Amount in the named unit", 0.0, 100_000.0),
                "unit" to ToolSchemas.str("Unit for quantity: g, ml, piece, slice, cup…"),
                "grams" to ToolSchemas.num("Total weight in grams, when known", 0.0, 100_000.0),
                "calories" to ToolSchemas.num("Calories for this item's portion", 0.0, 10_000.0),
                "protein_g" to ToolSchemas.num("Protein in grams for this portion", 0.0, 10_000.0),
                "carbs_g" to ToolSchemas.num("Carbohydrates in grams for this portion", 0.0, 10_000.0),
                "fat_g" to ToolSchemas.num("Fat in grams for this portion", 0.0, 10_000.0),
                "fiber_g" to ToolSchemas.num(FIBER_DESC, 0.0, 10_000.0),
                "sugar_g" to ToolSchemas.num(SUGAR_DESC, 0.0, 10_000.0),
                "caffeine_mg" to ToolSchemas.num(CAFFEINE_DESC, 0.0, 100_000.0),
                "sodium_mg" to ToolSchemas.num(SODIUM_DESC, 0.0, 100_000.0),
                "source" to ToolSchemas.str("Where the numbers came from: label, barcode, restaurant, estimate, manual"),
                "source_id" to ToolSchemas.str("Barcode or product id, when the item came from a lookup"),
                required = listOf("name"),
            ),
        ) + ("maxItems" to JsonPrimitive(50))
    )

    /** A nutrient update argument: an absent field keeps the stored value, an explicit
     *  JSON null clears it, a wrongly-typed value is a loud error, and the ceiling comes
     *  from [NutrientBounds] instead of being restated at the call site. */
    private fun updatableNutrient(args: JsonObject, key: String, current: Double?): Double? =
        args.arg(key) {
            val value = it.strictDoubleOrNull()
                ?: throw IllegalArgumentException("$key must be a number")
            NutrientBounds.require(key, value)
        }.resolve(NullPolicy.CLEAR, current, null)

    /** Parses the optional `items` array. Missing or null means "no items", not
     *  an error, so old callers and description-only logging keep working. */
    private fun parseMealItems(args: JsonObject): List<MealItemInput> {
        val raw = args["items"]
        if (raw == null || raw is JsonNull) return emptyList()
        val rows = raw as? JsonArray
            ?: throw IllegalArgumentException("items must be an array")
        if (rows.size > 50) throw IllegalArgumentException("items must carry at most 50 entries")
        return rows.mapIndexed { index, element ->
            val row = element as? JsonObject
                ?: throw IllegalArgumentException("items[$index] must be an object")
            try {
                MealItemInput(
                    name = requireStr(row, "name").take(200),
                    quantity = NutrientBounds.require("quantity", row.d("quantity")),
                    unit = row.str("unit")?.take(40),
                    grams = NutrientBounds.require("grams", row.d("grams")),
                    calories = NutrientBounds.require("calories", row.d("calories")),
                    proteinG = NutrientBounds.require("protein_g", row.d("protein_g")),
                    carbsG = NutrientBounds.require("carbs_g", row.d("carbs_g")),
                    fatG = NutrientBounds.require("fat_g", row.d("fat_g")),
                    fiberG = NutrientBounds.require("fiber_g", row.d("fiber_g")),
                    sugarG = NutrientBounds.require("sugar_g", row.d("sugar_g")),
                    caffeineMg = NutrientBounds.require("caffeine_mg", row.d("caffeine_mg")),
                    sodiumMg = NutrientBounds.require("sodium_mg", row.d("sodium_mg")),
                    source = row.str("source")?.take(80),
                    sourceId = row.str("source_id")?.take(120),
                )
            } catch (e: IllegalArgumentException) {
                throw IllegalArgumentException("items[$index]: " + (e.message ?: "invalid item"))
            }
        }
    }

    private fun mealProgressPayload(meal: Meal, action: String): MealLoggedPayload {
        val zone = zone()
        val date = meal.diaryDayKey(zone) ?: todayInTz(zone)
        return MealLoggedPayload(
            action = action,
            date = date,
            loggedMeal = LoggedMealInfo(
                description = meal.description,
                mealType = meal.mealType.takeIf { it.isNotBlank() },
                calories = meal.calories,
            ),
        )
    }

    /** The singular confirmation carries the meal, the batch one the count and the
     *  added energy: the renderer picks its shape from `logged_count`. */
    private fun batchProgressPayload(date: String, batchMeals: List<Meal>): MealLoggedPayload {
        val single = batchMeals.singleOrNull()
        return MealLoggedPayload(
            action = "logged",
            date = date,
            loggedCount = if (single != null) 1 else batchMeals.size,
            loggedMeal = single?.let { meal ->
                LoggedMealInfo(
                    description = meal.description,
                    mealType = meal.mealType.takeIf { it.isNotBlank() },
                    calories = meal.calories,
                )
            },
            addedKcal = if (single != null) {
                null
            } else {
                batchMeals.sumOf { it.calories ?: 0.0 }.takeIf { it > 0.0 }
            },
        )
    }

    internal companion object {
        /** Inclusive day cap on one range read. Both date-range readers (meals and
         *  the nutrition summary) enforce it: an unbounded span would return an
         *  arbitrarily long list into the model's context. */
        internal const val MAX_RANGE_DAYS = 366

        /** Enough to coach a rotation; short enough to stay a summary. */
        private const val MAX_FREQUENT_FOODS = 12

        internal const val FIBER_DESC =
            "Dietary fiber in grams. Mandatory alongside the macros: a missing value excludes the whole day from the fiber average and goal. Anchors per 100 g when you have nothing better: cooked lentils/beans 5-8 g, dry rolled oats 10 g, wholemeal bread 7 g, white bread 2.7 g, cooked wholewheat pasta 4 g (white 2 g), cooked brown rice 1.8 g (white 0.4 g), most vegetables 2-3 g, apple with skin 2.4 g, banana 2.6 g, berries 5-7 g, almonds 12 g. Meat, fish, eggs, dairy, oil and sugar contain none: send 0 there."

        internal const val SUGAR_DESC =
            "TOTAL sugars in grams, including sugar naturally present in fruit and milk, not just added sugar. Mandatory alongside the macros. Anchors per 100 g: milk 5 g, plain yogurt 4.7 g, apple 10 g, banana 12 g, orange 9 g, cola 10.6 g, milk chocolate 52 g, bread 3-5 g. Meat, fish, eggs, cheese, oil, rice, pasta and most vegetables are ~0: send 0 there."

        internal const val CAFFEINE_DESC =
            "Caffeine in MILLIGRAMS. Only for actual caffeine sources: brewed coffee ~95 mg per 240 ml, single espresso ~63 mg, instant coffee ~62 mg, black tea ~47 mg, green tea ~28 mg, 355 ml cola ~34 mg, 250 ml energy drink ~80 mg, decaf ~2 mg. Scale to what was drunk; omit the field for non-caffeine items rather than sending 0."

        internal const val SODIUM_DESC =
            "Sodium in MILLIGRAMS. Send it whenever the food is processed, packaged, prepared or restaurant-made: labels state sodium in mg directly, or salt in g (sodium mg = salt g x 393). Anchors per 100 g: bread 400-500 mg, hard cheese 600-800 mg, ham/salami 1000-1500 mg, potato chips 500-600 mg, instant noodles ~800 mg (with the seasoning packet up to 1800), salted butter ~600 mg; most sauces and stock cubes are very high. Plain unseasoned produce is ~0 (send 0 there); fresh meat and fish carry 50-100 mg; rice, oats and pasta cooked without salt are ~0-5 mg. Omit the field only when the sodium truly cannot be known."

        internal const val NUTRIENT_COVERAGE =
            "Fiber, sugar, caffeine and sodium are tracked alongside the headline macros and only count when actually filled in: send fiber_g and sugar_g on EVERY meal, exactly like protein, carbs and fat. Estimate them in this order: a nutrition label, a barcode lookup, a chain's published per-item nutrition; then your own estimate from the ingredients and portion. A 0 is right wherever 0 is truly the case (steak, eggs, oil); omitting the field is the wrong answer, because a missing value is not a zero and drops the whole day out of that nutrient's averages and goal lines. Figures written into notes or the description instead of the fields are left out of every total, goal and chart. Caffeine and sodium have their own rules on the fields below."

        internal const val SEARCH_MEALS_DESC =
            "Search the user's past logged meals by keyword (case-insensitive match on description, notes and ingredient names), newest first, grouped into recurring variations with counts, last-logged date, and typical macros. Omit queries (or pass an empty list) to get the 12 most frequently logged foods instead, each with how many times it was logged, its last date and its typical macros: use that when the user asks what they usually eat, when a new meal sounds like a repeat, or before proposing a change to their routine. Use the keyword search BEFORE logging a meal from a photo: past variations reveal ingredients that aren't visible in the picture (raisins vs banana, milk vs water, added honey or oil): turn each difference into a question for the user rather than picking one silently, one question per message. Also use it for requests like 'log my usual breakfast'. For a restaurant meal, search the restaurant name as well as the dish. Pass short food keywords, not full sentences, and include the food name in every language the user may have logged in: always add an English alternative alongside the conversation language."
    }
}
