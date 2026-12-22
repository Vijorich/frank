package app.frank.nutrition

import app.frank.chatwidgets.BundledWidgetUris
import app.frank.tools.NullPolicy
import app.frank.tools.ToolSchemas
import app.frank.tools.arg
import app.frank.tools.resolve
import app.frank.tools.str
import app.frank.tools.strictDoubleOrNull
import app.frank.tools.strictStringOrNull
import app.frank.widgetpayload.GoalProgressPayload
import app.frank.widgetpayload.SummaryDay
import app.frank.widgetpayload.SummaryPayload
import app.frank.widgetpayload.TrendsPayload
import app.frank.widgetpayload.WidgetWeight
import app.frank.widgetpayload.toStructuredContent
import app.frank.widgetpayload.widgetRange
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import java.time.ZoneId
import java.util.Locale

class AnalyticsTools(repo: NutritionRepository, widgets: WidgetsDisplayPort) :
    NutritionToolGroup(repo, widgets) {

    /** Water is a coach-visible surface: while tracking is off, every water
     *  line, list and payload field is omitted from the report tools. */
    private fun waterTrackingOn(): Boolean = repo.settings.value.waterTrackingEnabled

    val tools: List<NutritionTool> = listOf(
        GetNutritionReport(), GetDay(), GetGoalProgress(), SetNutritionGoals(),
    )

    private companion object {
        /** The single source of get_goal_progress's view enum: the schema below and
         *  the runtime check in GetGoalProgress must never drift apart. */
        val GOAL_PROGRESS_VIEWS = listOf("summary", "hero")

        /** get_nutrition_report's three shapes; same single-source rule. */
        val REPORT_DETAILS = listOf("summary", "trends", "patterns")

        /** Window per detail when no dates are passed: a one-week recap for the
         *  summary, while trends and patterns need 30 days for their 7/14/30
         *  averages and weekday comparisons to mean anything. */
        fun defaultWindowDays(detail: String): Long = if (detail == "summary") 7L else 30L

        val GOAL_FIELDS = listOf(
            "daily_calories", "daily_protein_g", "daily_carbs_g", "daily_fat_g",
            "daily_fiber_g", "daily_sugar_g", "daily_caffeine_mg", "daily_sodium_mg",
            "daily_water_ml", "target_weight", "target_weight_unit", "target_date",
            "weekly_weight_change", "hard_limits",
        )

        /** A week of a weekly rate is a sane unit; anything beyond this is a typo. */
        const val MAX_WEEKLY_WEIGHT_CHANGE_KG = 2.0
    }

    private inner class GetNutritionReport : NutritionTool {
        override val name = "get_nutrition_report"
        override val def = def(
            "get_nutrition_report",
            "One nutrition report over a date range, in the shape the question needs. detail='summary' " +
                "(default) returns the daily totals against goals, day by day plus the range averages, and renders " +
                "the dashboard widget where widgets are shown. detail='trends' returns the 7/14/30-day moving " +
                "averages, standard deviation, streaks, day-of-week averages and the best/worst day " +
                "(trends chart widget). detail='patterns' returns the behavioural patterns: meal-type presence, the " +
                "breakfast effect, high-calorie lunches (>=900 kcal), late dinners (20:00+ local), weekend vs " +
                "weekday averages and outlier days. Without dates the window is the last 7 days for the summary " +
                "and the last 30 days for trends and patterns; an explicit range may span at most 366 days. One " +
                "averaging rule applies to every detail: each nutrient averages over the days that recorded it and " +
                "a day with no entry is skipped, never counted as a zero. Figures are estimates, not medical or " +
                "dietary advice.",
            ToolSchemas.obj(
                "start_date" to ToolSchemas.str(
                    "First day (YYYY-MM-DD). Omit for the detail's default window; the range may span at most 366 days.",
                ),
                "end_date" to ToolSchemas.str(ToolSchemas.END_DATE_DESC),
                "detail" to ToolSchemas.str(
                    "Which shape to return: 'summary' (default) for daily totals vs goals, 'trends' for averages, " +
                        "streaks and weekday patterns, 'patterns' for meal-timing behaviour.",
                    enum = REPORT_DETAILS,
                ),
            ),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            // Lowercased first, like every other enum-style argument in this registry.
            val detail = args.str("detail")?.lowercase()?.also {
                if (it !in REPORT_DETAILS) {
                    throw IllegalArgumentException(
                        "Invalid detail: $it (expected ${REPORT_DETAILS.joinToString(", ")})",
                    )
                }
            } ?: "summary"
            val end = args.str("end_date")?.let { validateDate(it) } ?: todayInTz(zone())
            val start = args.str("start_date")?.let { validateDate(it) }
                ?: shiftLocalDate(end, -(defaultWindowDays(detail) - 1L))
            if (start > end) {
                throw IllegalArgumentException("start_date must not be after end_date: $start > $end")
            }
            // A schema bound cannot cap a date span: check it here, like boundedInt.
            val daysInRange = dateDiffDays(start, end) + 1
            if (daysInRange > ToolSchemas.MAX_RANGE_DAYS) {
                throw IllegalArgumentException(
                    "date range too large (max ${ToolSchemas.MAX_RANGE_DAYS} days)",
                )
            }
            val z = zone()
            // Water-free buckets while tracking is off: a water-only day must not
            // count as logged, in the averages or the streaks.
            val buckets = buildDailyBuckets(
                repo.meals.value,
                if (waterTrackingOn()) repo.water.value else emptyList(),
                start,
                end,
                z,
            )
            when (detail) {
                "trends" -> return NutritionToolResult(
                    // Model-facing text stays English even on a Russian device: the
                    // tool output is read by the model, not rendered as UI.
                    text = computeTrends(
                        buckets,
                        repo.goals.value.takeUnless { it.isEmpty },
                        locale = Locale.ENGLISH,
                        includeWater = waterTrackingOn(),
                    ),
                    widgetUri = widget(BundledWidgetUris.TRENDS_WIDGET_URI),
                    structuredContent = trendsPayload(buckets, daysInRange.toInt(), end)
                        .toStructuredContent(),
                )

                "patterns" -> return NutritionToolResult(
                    computeMealPatterns(buckets, z, includeWater = waterTrackingOn())
                )
            }
            val water = if (waterTrackingOn()) {
                repo.water.value.filter { dayKeyWithinRange(it.loggedAtIso, z, start, end) }
            } else {
                emptyList()
            }
            val summary = buildSummaryText(
                buckets.flatMap { it.meals },
                water,
                start,
                end,
                daysInRange,
            )
            return NutritionToolResult(
                text = summary.text,
                widgetUri = widget(BundledWidgetUris.SUMMARY_WIDGET_URI),
                structuredContent = summary.payload.toStructuredContent(),
            )
        }
    }

    /** One day, end to end: what was eaten (with ids), what was drunk, the totals
     *  against goals, and the latest weight. */
    private inner class GetDay : NutritionTool {
        override val name = "get_day"
        override val def = def(
            "get_day",
            "Recap one day (default today) in a single call: every meal with its local time and id (for " +
                "update_meal / delete_meal), the water entries with their total, the day's totals against the " +
                "saved goals, and the latest body weight. The result also renders the day's progress card, so a " +
                "brief reply is enough. Use it when the user asks what they ate or how the day went; " +
                "get_nutrition_report covers ranges and trends.",
            ToolSchemas.obj(
                "date" to ToolSchemas.str(ToolSchemas.DAY_DESC),
            ),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            val date = args.str("date")?.let { validateDate(it) } ?: todayInTz(zone())
            val z = zone()
            val waterOn = waterTrackingOn()
            val meals = repo.mealsOn(date).sortedByLoggedAt { it.loggedAtIso }
            val water = if (waterOn) repo.waterOn(date).sortedByLoggedAt { it.loggedAtIso } else emptyList()
            val goals = repo.goals.value.takeUnless { it.isEmpty }
            val totals = sumMeals(meals).copy(waterMl = water.sumOf { it.amountMl })
            val sb = StringBuilder("Day recap for $date:")

            if (meals.isEmpty()) {
                sb.append("\n\nMeals: none logged.")
            } else {
                sb.append("\n\nMeals (").append(meals.size).append("):")
                meals.forEach { meal -> sb.append("\n").append(mealLine(meal, z)) }
            }

            if (waterOn) {
                if (water.isEmpty()) {
                    sb.append("\n\nWater: none logged.")
                } else {
                    sb.append("\n\nWater total: ").append(totals.waterMl).append(" ml")
                    goals?.dailyWaterMl?.takeIf { it > 0 }?.let { goal ->
                        sb.append(" / ").append(goal).append(" ml goal")
                    }
                    water.forEach { entry ->
                        sb.append("\n  - ").append(entry.amountMl).append(" ml at ")
                            .append(clockOf(entry.loggedAtIso, z))
                            .append(" [id: ").append(entry.id).append("]")
                    }
                }
            }

            sb.append("\n\nDay totals vs goals:\n")
                .append(formatProgress(totals, goals, nutrientPresence(meals), includeWater = waterOn))
            if (goals == null) sb.append(NO_GOALS_NOTE)

            val latest = repo.latestWeight()
            val unit = repo.settings.value.weightUnit ?: "kg"
            if (latest != null) {
                sb.append("\n\nLatest weight: ").append(formatWeight(latest.weightG, unit))
                    .append(" (logged ")
                    .append(dayKeyOrNull(latest.loggedAtIso, z) ?: latest.loggedAtIso)
                    .append(")")
            } else {
                sb.append("\n\nNo weight logged yet; log one with log_measurement (metric=weight).")
            }
            return NutritionToolResult(
                text = sb.toString(),
                widgetUri = widget(BundledWidgetUris.GOAL_PROGRESS_WIDGET_URI),
                structuredContent = goalProgressPayload(date, meals, water).toStructuredContent(),
            )
        }

        /** "  - 08:30 breakfast: Oatmeal · 350 kcal · P 20g C 50g F 15g [id: …]". */
        private fun mealLine(meal: Meal, z: ZoneId): String {
            // The meal's own zone, so the time matches the diary day it counts under.
            val sb = StringBuilder("  - ").append(clockOf(meal.loggedAtIso, meal.logZone(z)))
            if (meal.mealType.isNotBlank()) sb.append(" ").append(meal.mealType)
            sb.append(": ").append(meal.description)
            meal.calories?.let { sb.append(" · ").append(nf(roundTo(it, 0))).append(" kcal") }
            val macros = listOfNotNull(
                meal.proteinG?.let { "P " + nf(roundTo(it, 1)) + "g" },
                meal.carbsG?.let { "C " + nf(roundTo(it, 1)) + "g" },
                meal.fatG?.let { "F " + nf(roundTo(it, 1)) + "g" },
            )
            if (macros.isNotEmpty()) sb.append(" · ").append(macros.joinToString(" "))
            return sb.append(" [id: ").append(meal.id).append("]").toString()
        }

        private fun clockOf(iso: String, z: ZoneId): String =
            parseInstantOrNull(iso)?.let { NutritionFormats.formatTime(it, z) } ?: iso
    }

    private inner class GetGoalProgress : NutritionTool {
        override val name = "get_goal_progress"
        override val def = def(
            "get_goal_progress",
            "Get intake vs. targets and limits for a given day (default: today), plus latest weight vs. target. " +
                "view='summary' (default) returns the full progress text and renders an intake-vs-goal widget; " +
                "view='hero' returns the compact energy-and-macro hero card (fiber, sugar, caffeine, sodium and water " +
                "shown directly when recorded) and renders the hero widget. For a full day recap that also lists the meals and water " +
                "entries use get_day.",
            ToolSchemas.obj(
                "date" to ToolSchemas.str(ToolSchemas.DAY_DESC),
                "view" to ToolSchemas.str(
                    "Which rendering to return: 'summary' (default) for the full progress with weight, 'hero' for the compact energy-and-macro card.",
                    enum = GOAL_PROGRESS_VIEWS,
                ),
            ),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            val date = args.str("date")?.let { validateDate(it) } ?: todayInTz(zone())
            // Lowercased first, like every other enum-style argument in this
            // registry: a model sending "Hero" gets the rendering it asked for
            // instead of burning a turn on the error.
            val view = args.str("view")?.lowercase()?.also {
                if (it !in GOAL_PROGRESS_VIEWS) {
                    throw IllegalArgumentException(
                        "Invalid view: $it (expected ${
                            GOAL_PROGRESS_VIEWS.joinToString(
                                " or "
                            )
                        })"
                    )
                }
            } ?: "summary"
            val meals = repo.mealsOn(date)
            val waterOn = waterTrackingOn()
            val waterEntries = if (waterOn) repo.waterOn(date) else emptyList()
            val totals = sumMeals(meals).copy(waterMl = waterEntries.sumOf { it.amountMl })
            val goals = repo.goals.value
            if (view == "hero") return heroResult(date, meals, waterEntries, totals, goals, waterOn)
            val sb = StringBuilder("Goal progress for $date:")
            sb.append("\n")
                .append(formatProgress(totals, goals, nutrientPresence(meals), includeWater = waterOn))
            val latest = repo.latestWeight()
            val unit = repo.settings.value.weightUnit ?: "kg"
            val target = goals.targetWeightG
            if (latest != null) {
                val weightLine = if (target != null && target > 0) {
                    val delta = latest.weightG - target
                    val state = if (kotlin.math.abs(delta) < 50) "at target"
                    else nf(
                        fromGrams(
                            kotlin.math.abs(delta),
                            unit
                        )
                    ) + " " + unit + " " + (if (delta > 0) "to lose" else "to gain")
                    formatWeight(latest.weightG, unit) + " (target " + formatWeight(
                        target,
                        unit
                    ) + ", " + state + ")"
                } else formatWeight(latest.weightG, unit)
                sb.append("\n\nLatest weight: ").append(weightLine).append(" (logged ")
                    .append(latest.loggedAtIso).append(")")
            } else {
                sb.append("\n\nNo weight logged yet; log one with log_measurement (metric=weight).")
            }
            if (goals.isEmpty) {
                sb.append(NO_GOALS_NOTE)
            }
            return NutritionToolResult(
                text = sb.toString(),
                widgetUri = widget(BundledWidgetUris.GOAL_PROGRESS_WIDGET_URI),
                structuredContent = goalProgressPayload(date, meals, waterEntries).toStructuredContent(),
            )
        }
    }

    private inner class SetNutritionGoals : NutritionTool {
        override val name = "set_nutrition_goals"
        override val def = def(
            "set_nutrition_goals",
            "Set the user's daily calorie and macro targets, the weight goal and its pace — or read them back: a " +
                "call with no field at all returns the stored goals unchanged. Pass only the fields you want to " +
                "update; omitted fields keep their previous value and an explicit null clears a target. Calories, " +
                "protein, carbs, fat, fiber and water are targets to REACH. Sugar, caffeine and sodium are ALWAYS " +
                "limits, not targets: more of them is never progress, so never offer to raise one as progress. " +
                "hard_limits only decides whether exceeding a limit is highlighted (calories: whether the goal is a " +
                "highlighted ceiling or an ordinary target). Gram targets " +
                "are in grams, the caffeine and sodium goals in MILLIGRAMS; target_weight is in the unit you pass " +
                "in target_weight_unit or the saved display unit, weekly_weight_change is kg per week with the sign " +
                "giving the direction, and target_date is when the target should be reached. Targets are the " +
                "user's own choice; this app does not provide medical or dietary advice.",
            ToolSchemas.obj(
                "daily_calories" to ToolSchemas.nullableNum(
                    "Daily calorie target (kcal). Null to clear.",
                    10_000.0
                ),
                "daily_protein_g" to ToolSchemas.nullableNum(
                    "Daily protein target (grams). Null to clear.",
                    9_999.99
                ),
                "daily_carbs_g" to ToolSchemas.nullableNum(
                    "Daily carbs target (grams). Null to clear.",
                    9_999.99
                ),
                "daily_fat_g" to ToolSchemas.nullableNum(
                    "Daily fat target (grams). Null to clear.",
                    9_999.99
                ),
                "daily_fiber_g" to ToolSchemas.nullableNum(
                    "Daily fiber target (grams). Null to clear.",
                    9_999.99
                ),
                "daily_sugar_g" to ToolSchemas.nullableNum(
                    "TOTAL sugars per day in grams. Null to clear.",
                    9_999.99
                ),
                "daily_caffeine_mg" to ToolSchemas.nullableNum(
                    "Caffeine per day in MILLIGRAMS. Null to clear.",
                    99_999.99
                ),
                "daily_sodium_mg" to ToolSchemas.nullableNum(
                    "Sodium per day in MILLIGRAMS (a common target is 2300). Null to clear.",
                    99_999.99
                ),
                "daily_water_ml" to ToolSchemas.nullableNum(
                    "Daily water target (millilitres). Null to clear.",
                    100_000.0
                ),
                "target_weight" to ToolSchemas.nullableNum(
                    "Target body weight in target_weight_unit (or the saved display unit). Null to clear.",
                    1_102.31
                ),
                "target_weight_unit" to ToolSchemas.nullableStr(
                    "Unit of target_weight: 'kg' or 'lb' (default: the saved display unit, else kg).",
                    enum = listOf("kg", "lb"),
                ),
                "target_date" to ToolSchemas.nullableStr(
                    "The day (YYYY-MM-DD) the target weight should be reached, which sets the required weekly pace. Null to clear.",
                ),
                "weekly_weight_change" to ToolSchemas.nullableNum(
                    "Planned weight change in kg per week: negative loses, positive gains, 0 maintains. Null to clear.",
                    2.0,
                    -2.0,
                ),
                "hard_limits" to ToolSchemas.nullableArr(
                    "Limits whose excess is highlighted. Sugar, caffeine and sodium are always limits; calories " +
                        "becomes a highlighted ceiling only when named here. Allowed: CALORIES, SUGAR, CAFFEINE, " +
                        "SODIUM (any casing). A limit only applies when its goal has a value. Null or empty clears " +
                        "every highlight.",
                    ToolSchemas.str(
                        "Limit goal name.",
                        enum = GoalLimit.entries.map { it.name },
                    ),
                    maxItems = GoalLimit.entries.size,
                ),
            ),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            // No field at all is the read arm: get_nutrition_goals is gone, so an
            // empty call echoes the stored goals instead of failing.
            if (GOAL_FIELDS.none { args.containsKey(it) }) {
                return NutritionToolResult(
                    formatGoals(
                        repo.goals.value,
                        repo.settings.value.weightUnit ?: "kg",
                        includeWater = waterTrackingOn(),
                    ),
                )
            }
            repo.setGoals { g ->
                var next = g
                next = next.copy(
                    dailyCalories = args.arg("daily_calories") {
                        it.strictDoubleOrNull()
                            ?.let { v -> NutrientBounds.requireValue("daily_calories", v) }
                    }.resolve(NullPolicy.CLEAR, next.dailyCalories, null),
                    dailyProteinG = args.arg("daily_protein_g") {
                        it.strictDoubleOrNull()
                            ?.let { v -> NutrientBounds.requireValue("daily_protein_g", v) }
                    }.resolve(NullPolicy.CLEAR, next.dailyProteinG, null),
                    dailyCarbsG = args.arg("daily_carbs_g") {
                        it.strictDoubleOrNull()
                            ?.let { v -> NutrientBounds.requireValue("daily_carbs_g", v) }
                    }.resolve(NullPolicy.CLEAR, next.dailyCarbsG, null),
                    dailyFatG = args.arg("daily_fat_g") {
                        it.strictDoubleOrNull()
                            ?.let { v -> NutrientBounds.requireValue("daily_fat_g", v) }
                    }.resolve(NullPolicy.CLEAR, next.dailyFatG, null),
                    dailyFiberG = args.arg("daily_fiber_g") {
                        it.strictDoubleOrNull()
                            ?.let { v -> NutrientBounds.requireValue("daily_fiber_g", v) }
                    }.resolve(NullPolicy.CLEAR, next.dailyFiberG, null),
                    dailySugarG = args.arg("daily_sugar_g") {
                        it.strictDoubleOrNull()
                            ?.let { v -> NutrientBounds.requireValue("daily_sugar_g", v) }
                    }.resolve(NullPolicy.CLEAR, next.dailySugarG, null),
                    dailyCaffeineMg = args.arg("daily_caffeine_mg") {
                        it.strictDoubleOrNull()
                            ?.let { v -> NutrientBounds.requireValue("daily_caffeine_mg", v) }
                    }.resolve(NullPolicy.CLEAR, next.dailyCaffeineMg, null),
                    dailySodiumMg = args.arg("daily_sodium_mg") {
                        it.strictDoubleOrNull()
                            ?.let { v -> NutrientBounds.requireValue("daily_sodium_mg", v) }
                    }.resolve(NullPolicy.CLEAR, next.dailySodiumMg, null),
                    dailyWaterMl = args.arg("daily_water_ml") {
                        it.strictDoubleOrNull()
                            ?.let { v -> NutrientBounds.requireValue("daily_water_ml", v).toInt() }
                    }.resolve(NullPolicy.CLEAR, next.dailyWaterMl, null),
                )
                if (args.containsKey("target_weight")) {
                    val unit = targetWeightUnit(args)
                    next = next.copy(
                        targetWeightG = args.arg("target_weight") { element ->
                            element.strictDoubleOrNull()?.let { value ->
                                // Out-of-range is a rejected call, not a silent clear: a
                                // dropped value also cleared targetSetDateIso downstream.
                                val grams = toGrams(value, unit)
                                if (!isPlausibleWeightGrams(grams)) {
                                    throw IllegalArgumentException(
                                        "target_weight must be between 20 and 500 kg: " + nf(value) + " " + unit,
                                    )
                                }
                                grams
                            }
                        }.resolve(NullPolicy.CLEAR, next.targetWeightG, null),
                    )
                }
                next = next.copy(
                    targetDateIso = args.arg("target_date") {
                        it.strictStringOrNull()?.let { raw -> validateDate(raw) }
                    }.resolve(NullPolicy.CLEAR, next.targetDateIso, null),
                    weeklyWeightChangeKg = args.arg("weekly_weight_change") { element ->
                        element.strictDoubleOrNull()?.also { value ->
                            if (value !in -MAX_WEEKLY_WEIGHT_CHANGE_KG..MAX_WEEKLY_WEIGHT_CHANGE_KG) {
                                throw IllegalArgumentException(
                                    "weekly_weight_change out of range (±${nf(MAX_WEEKLY_WEIGHT_CHANGE_KG)} kg/week): ${nf(value)}",
                                )
                            }
                        }
                    }.resolve(NullPolicy.CLEAR, next.weeklyWeightChangeKg, null),
                    hardCeilings = args.arg("hard_limits") { element ->
                        val names = (element as? JsonArray)?.mapNotNull { it.strictStringOrNull() }
                            ?: throw IllegalArgumentException("hard_limits must be an array of goal names")
                        names.map { name ->
                            // Case-insensitive: the schema enum is upper-case, but a
                            // model occasionally emits "sugar".
                            GoalLimit.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
                                ?: throw IllegalArgumentException(
                                    "Invalid hard_limits value: $name (expected " +
                                        GoalLimit.entries.joinToString(", ") { it.name } + ")",
                                )
                        }
                    }.resolve(NullPolicy.RESET, next.hardCeilings, emptyList<GoalLimit>()),
                )
                next
            }
            return NutritionToolResult(
                "Nutrition goals updated:\n" + formatGoals(
                    repo.goals.value,
                    repo.settings.value.weightUnit ?: "kg",
                    includeWater = waterTrackingOn(),
                ),
            )
        }

        /** target_weight_unit wins, else the saved display unit, else kg. */
        private fun targetWeightUnit(args: JsonObject): String {
            val named = args.str("target_weight_unit")?.lowercase() ?: return repo.settings.value.weightUnit ?: "kg"
            if (!isWeightUnit(named)) {
                throw IllegalArgumentException("target_weight_unit must be 'kg' or 'lb'")
            }
            return named
        }
    }

    private class SummaryResult(val text: String, val payload: SummaryPayload)

    private fun buildSummaryText(
        meals: List<Meal>,
        water: List<WaterEntry>,
        start: String,
        end: String,
        daysInRange: Long
    ): SummaryResult {
        val waterOn = waterTrackingOn()
        val goals = repo.goals.value.takeUnless { it.isEmpty }
        if (meals.isEmpty() && water.isEmpty()) {
            val payload = SummaryPayload(
                startDate = start,
                endDate = end,
                loggedDays = 0,
                daysInRange = daysInRange.toInt(),
                goals = goalsPayload(goals, waterOn),
                averages = totalsPayload(DayTotals(), NO_NUTRIENTS_RECORDED, waterOn),
            )
            return SummaryResult("No meals or water logged between $start and $end.", payload)
        }

        val byDate = groupByDayKey(meals, zone(), zoneOf = { it.logZone(zone()) }) { it.loggedAtIso }
        val waterByDate = if (waterOn) {
            groupByDayKey(water, zone()) { it.loggedAtIso }
                .mapValues { (_, es) -> es.sumOf { it.amountMl } }
        } else {
            emptyMap()
        }

        val sections = mutableListOf<String>()
        val days = mutableListOf<SummaryDay>()
        val perDay = mutableListOf<Pair<List<Meal>, DayTotals>>()
        // Water is a recorded event on its own. A day with water and no meals must
        // still appear in the range, or the summary falsely reports an empty window.
        val allDates = (byDate.keys + waterByDate.keys).sorted()
        for (date in allDates) {
            val dateMeals = byDate[date].orEmpty()
            val totals = sumMeals(dateMeals).copy(waterMl = waterByDate[date] ?: 0)
            val present = nutrientPresence(dateMeals)
            sections += if (dateMeals.isEmpty()) {
                "## $date (water only)\n" +
                    formatProgress(totals, goals, present, includeWater = waterOn)
            } else {
                "## " + date + " (" + dateMeals.size + " meal" + (if (dateMeals.size == 1) "" else "s") + ")\n" +
                    formatProgress(totals, goals, present, includeWater = waterOn)
            }
            days += SummaryDay(
                date = date,
                // A day that never recorded calories keeps a null: an absent value
                // is not a zero, and the empty-vs-zero rule depends on it.
                calories = if (dayCarries(dateMeals, CALORIES)) {
                    kotlin.math.round(totals.calories)
                } else {
                    null
                },
            )
            perDay += dateMeals to totals
        }

        val recordedDays = mutableMapOf(
            "fiber_g" to perDay.count { dayCarries(it.first, FIBER) },
            "sugar_g" to perDay.count { dayCarries(it.first, SUGAR) },
            "caffeine_mg" to perDay.count { dayCarries(it.first, CAFFEINE) },
            "sodium_mg" to perDay.count { dayCarries(it.first, SODIUM) },
        )
        val averages = rangeAverages(perDay.map { it.second }, perDay.map { it.first })
        val presence = averages.presence

        val partial = mutableListOf<String>()
        if (recordedDays["fiber_g"]!! > 0 && recordedDays["fiber_g"]!! < days.size) partial += "fiber " + recordedDays["fiber_g"]
        if (recordedDays["sugar_g"]!! > 0 && recordedDays["sugar_g"]!! < days.size) partial += "sugar " + recordedDays["sugar_g"]
        if (recordedDays["caffeine_mg"]!! > 0 && recordedDays["caffeine_mg"]!! < days.size) partial += "caffeine " + recordedDays["caffeine_mg"]
        if (recordedDays["sodium_mg"]!! > 0 && recordedDays["sodium_mg"]!! < days.size) partial += "sodium " + recordedDays["sodium_mg"]
        val coverageNote = if (partial.isNotEmpty()) {
            "\n\n(Averaged over the days that record each figure, not all " + days.size + ": " + partial.joinToString(
                ", "
            ) + ".)"
        } else ""
        val footer = coverageNote + loggedDayAverageNote(days.size, daysInRange.toInt()) +
            if (goals == null) "\n\n(Tip: set daily targets with set_nutrition_goals to see progress percentages.)" else ""

        val payload = SummaryPayload(
            startDate = start,
            endDate = end,
            loggedDays = days.size,
            daysInRange = daysInRange.toInt(),
            goals = goalsPayload(goals, waterOn),
            averages = totalsPayload(averages.totals, presence, waterOn),
            days = days,
        )
        return SummaryResult(sections.joinToString("\n\n") + footer, payload)
    }

    private data class RangeAverages(
        val totals: DayTotals,
        val presence: NutrientPresence,
    )

    private fun rangeAverages(
        totals: List<DayTotals>,
        mealsByDay: List<List<Meal>>,
    ): RangeAverages {
        val n = if (totals.isEmpty()) 1 else totals.size
        val calories = coveredDailyAverage(mealsByDay, CALORIES)
        val protein = coveredDailyAverage(mealsByDay, PROTEIN)
        val carbs = coveredDailyAverage(mealsByDay, CARBS)
        val fat = coveredDailyAverage(mealsByDay, FAT)
        val fiber = coveredDailyAverage(mealsByDay, FIBER)
        val sugar = coveredDailyAverage(mealsByDay, SUGAR)
        val caffeine = coveredDailyAverage(mealsByDay, CAFFEINE)
        val sodium = coveredDailyAverage(mealsByDay, SODIUM)
        return RangeAverages(
            totals = DayTotals(
                calories = calories.first ?: 0.0,
                proteinG = protein.first ?: 0.0,
                carbsG = carbs.first ?: 0.0,
                fatG = fat.first ?: 0.0,
                fiberG = fiber.first ?: 0.0,
                sugarG = sugar.first ?: 0.0,
                caffeineMg = caffeine.first ?: 0.0,
                sodiumMg = sodium.first ?: 0.0,
                waterMl = kotlin.math.round(totals.sumOf { it.waterMl }.toDouble() / n).toInt(),
            ),
            presence = NutrientPresence(
                calories = calories.second > 0,
                proteinG = protein.second > 0,
                carbsG = carbs.second > 0,
                fatG = fat.second > 0,
                fiberG = fiber.second > 0,
                sugarG = sugar.second > 0,
                caffeineMg = caffeine.second > 0,
                sodiumMg = sodium.second > 0,
            ),
        )
    }

    /** The single averaging rule, stated once: every detail averages per logged day
     *  and never counts an empty day as a zero. */
    private fun loggedDayAverageNote(loggedDays: Int, daysInRange: Int): String {
        if (loggedDays >= daysInRange) return ""
        return "\n\n(Daily averages are per logged day: " + loggedDays + " of the " + daysInRange +
            " days in range recorded an entry, and a day with no entry is skipped rather than counted as zero. " +
            "The trends detail uses the same rule, so its daily figures agree with these.)"
    }

    private fun goalProgressPayload(
        date: String,
        meals: List<Meal>,
        waterEntries: List<WaterEntry>
    ): GoalProgressPayload {
        val waterOn = waterTrackingOn()
        val totals = sumMeals(meals)
            .copy(waterMl = if (waterOn) waterEntries.sumOf { it.amountMl } else 0)
        val goals = repo.goals.value.takeUnless { it.isEmpty }
        val latest = repo.latestWeight()
        val unit = repo.settings.value.weightUnit ?: "kg"
        return GoalProgressPayload(
            date = date,
            mealCount = meals.size,
            waterEntries = if (waterOn) waterEntries.size else 0,
            goals = goalsPayload(goals, waterOn),
            totals = totalsPayload(totals, nutrientPresence(meals), waterOn),
            weight = WidgetWeight(
                // The display unit's full value, not a 0.1-rounded one: the card
                // renders at the precision carried beside it, so this snapshot and
                // the live card print the same reading.
                current = latest?.let { gramsToDisplay(it.weightG, unit) },
                target = goals?.targetWeightG?.let { gramsToDisplay(it, unit) },
                unit = unit,
                loggedOn = latest?.let { dayKeyOrNull(it.loggedAtIso, zone()) ?: "" },
                precision = repo.settings.value.weightPrecision,
            ),
        )
    }

    /** Result builder for get_goal_progress's 'hero' view, mirroring the payload
     *  helpers below: text + hero widget + hero structured payload in one place. */
    private fun heroResult(
        date: String,
        meals: List<Meal>,
        waterEntries: List<WaterEntry>,
        totals: DayTotals,
        goals: NutritionGoals,
        waterOn: Boolean,
    ): NutritionToolResult {
        val heroGoals = goals.takeUnless { it.isEmpty }
        val sb = StringBuilder("Daily nutrition for $date:")
        sb.append("\n")
            .append(formatProgress(totals, heroGoals, nutrientPresence(meals), includeWater = waterOn))
        if (heroGoals == null) {
            sb.append(NO_GOALS_NOTE)
        }
        return NutritionToolResult(
            text = sb.toString(),
            widgetUri = widget(BundledWidgetUris.NUTRITION_HERO_WIDGET_URI),
            structuredContent = HeroCard
                .payload(date, meals, waterEntries, totals, heroGoals, waterOn)
                .toStructuredContent(),
        )
    }

    private fun trendsPayload(
        buckets: List<DailyBucket>,
        defaultRange: Int,
        endDate: String
    ): TrendsPayload {
        val waterOn = waterTrackingOn()
        return TrendsPayload(
            // The card only offers the 7/14/30 presets: store the range it will
            // actually show, not the requested window (the days array keeps the
            // full window for the card to slice).
            defaultRange = widgetRange(defaultRange),
            // The live trends card anchors its day series at the window end rather
            // than re-anchoring to today; without this it drifts after it goes live.
            endDate = endDate,
            goals = goalsPayload(repo.goals.value.takeUnless { it.isEmpty }, waterOn),
            days = buckets.map { trendsDayPayload(it, waterOn) },
        )
    }
}
