package app.frank.nutrition

import app.frank.health.GoalDirection
import app.frank.health.HealthProfile
import app.frank.health.withGoal
import app.frank.tools.ToolSchemas
import app.frank.tools.str
import kotlinx.serialization.json.JsonObject
import java.time.LocalDate

/**
 * Read-only coach surface over the app's derived food, insight and goal math.
 * Nothing here writes: the suggestions are the same advisory the dashboard
 * shows, and `set_nutrition_goals` stays the only goal write.
 */
class InsightTools(
    repo: NutritionRepository,
    widgets: WidgetsDisplayPort,
    private val profileProvider: () -> HealthProfile?,
) : NutritionToolGroup(repo, widgets) {

    val tools: List<NutritionTool> = listOf(
        GetInsights(), GetGoalSuggestions(),
    )

    private companion object {
        val INSIGHT_DAYS = 7..365

        fun signedKg(kg: Double): String = (if (kg > 0) "+" else "") + nf(roundTo(kg, 1)) + " kg"

        fun signedPace(kg: Double): String = (if (kg > 0) "+" else "") + nf(roundTo(kg, 2)) + " kg"
    }

    private inner class GetInsights : NutritionTool {
        override val name = "get_insights"
        override val def = def(
            "get_insights",
            "Surface the app's deterministic trend and wellness signals as short English facts: smoothed " +
                "weight-trend pace against the saved target pace, body-composition and waist divergence, " +
                "resting-HR deviation from the personal baseline, sleep debt, intake on short-sleep days, " +
                "visceral-level changes, water-retention swings and — when the user opted into cycle tracking — the " +
                "menstrual-cycle phase. Each line is a statement about the logged data, not advice; interpret it and " +
                "coach from it. The trend and wellness lines use the engine's own windows (the weight trend reads the " +
                "last 28 logged-intake days, resting HR compares recent days with a 30-day baseline, sleep uses the " +
                "last 7 nights). The days/end_date window (default the last 30 days ending today) bounds the " +
                "intake-vs-wellness correlations, which need at least 14 days recording both calories and the " +
                "metric. Sparse or contradictory data produces no line, which is normal.",
            ToolSchemas.obj(
                "days" to ToolSchemas.int(ToolSchemas.daysDesc(30, 7, 365), INSIGHT_DAYS.first, INSIGHT_DAYS.last),
                "end_date" to ToolSchemas.str(
                    "The last day of the correlation window: " + ToolSchemas.END_DATE_DESC,
                ),
            ),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            val days = args.boundedInt("days", 30, INSIGHT_DAYS)
            val end = args.str("end_date")?.let { validateDate(it) } ?: todayInTz(zone())
            val insights = insightLines(end)
            val correlations = correlationLines(days, end)
            val sb = StringBuilder("Insight signals from the logged data:")
            if (insights.isEmpty()) {
                sb.append(
                    "\nNo trend or wellness signal stands out right now. The engine stays silent on sparse " +
                        "or contradictory data by design, so this is not an error.",
                )
            } else {
                insights.forEach { sb.append("\n- ").append(it) }
            }
            sb.append("\n\n")
            if (correlations.isEmpty()) {
                sb.append(
                    "No intake-vs-wellness correlation over the last " + days +
                        " days: each needs at least 14 days that record both calories and that metric.",
                )
            } else {
                sb.append(
                    "Intake vs. wellness correlations over the last " + days +
                        " days (association, not causation):",
                )
                correlations.forEach { sb.append("\n").append(it) }
            }
            return NutritionToolResult(sb.toString())
        }
    }

    private inner class GetGoalSuggestions : NutritionTool {
        override val name = "get_goal_suggestions"
        override val def = def(
            "get_goal_suggestions",
            "Explain what the app's own goal advisor would change about the user's targets, without changing " +
                "anything: whether the saved goals are due for recalibration or show a plateau, the daily " +
                "targets recalculated from the health profile, current weight trend and measured energy " +
                "expenditure, the weekly pace the target weight and target date require, and any health-profile " +
                "input still missing. The app does not provide medical or dietary advice; these are its own " +
                "arithmetic suggestions, and the user decides. Read-only: apply a change only with " +
                "set_nutrition_goals.",
            ToolSchemas.obj(),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            val zone = zone()
            val today = LocalDate.parse(todayInTz(zone))
            val goals = repo.goals.value
            val settings = repo.settings.value
            val unit = settings.weightUnit ?: "kg"
            if (goals.isEmpty) {
                return NutritionToolResult(
                    "No nutrition goals are set, so there is nothing to recalibrate. Set daily targets with " +
                        "set_nutrition_goals; afterwards this tool reports whether they are due for " +
                        "recalibration or show a plateau.",
                )
            }
            val profile = profileProvider()
            if (profile == null) {
                return NutritionToolResult(
                    "No health profile is stored, so the app cannot compute personalized target suggestions. " +
                        "Current goals:\n" + formatGoals(goals, unit, includeWater = settings.waterTrackingEnabled) +
                        "\n\nThe goal math needs height, age, sex and activity level from the health profile, " +
                        "plus a logged weight.",
                )
            }
            val currentWeightKg = repo.currentWeightKg()?.toFloat()
            val missing = GoalSuggestions.missingInputs(profile, currentWeightKg, today)
            if (missing.isNotEmpty()) {
                return NutritionToolResult(
                    "The app cannot compute suggestions yet; the health profile or history is missing: " +
                        missing.joinToString(", ") { it.label() } + ". Current goals:\n" +
                        formatGoals(goals, unit, includeWater = settings.waterTrackingEnabled) +
                        "\n\nFill those in (weight with log_measurement, the rest in the health profile) and rerun.",
                )
            }

            val advice = runCatching {
                GoalsAdvisor.evaluate(goals, repo.weight.value, repo.meals.value, settings, zone, today)
            }.getOrNull()
            val pace = goals.weeklyWeightChangeKg
            // The profile usually carries the direction; fall back to the sign of
            // the saved pace so the protein multipliers match the real goal.
            val direction = profile.goalDirection ?: when {
                pace == null -> null
                pace < 0.0 -> GoalDirection.LOSE
                pace > 0.0 -> GoalDirection.GAIN
                else -> GoalDirection.MAINTAIN
            }
            val suggestion = GoalSuggestions.calculateDetailed(
                profile = profile.withGoal(direction),
                currentWeightKg = currentWeightKg,
                today = today,
                targetWeightKg = goals.targetWeightG?.let { (it / GRAMS_PER_KG).toFloat() },
                weeklyWeightChangeKg = pace,
                bodyFatPermille = repo.latestMeasurement(MetricKind.BODY_FAT)?.value,
                expenditure = EnergyExpenditure.inputFrom(
                    repo.meals.value,
                    repo.weight.value,
                    repo.measurements.value,
                    zone,
                    todayInTz(zone),
                ),
            )

            val sb = StringBuilder("Goal advisory (read-only; apply a change with set_nutrition_goals):\n")
            sb.append(adviceText(advice))
            sb.append("\n\n").append(formatGoals(goals, unit, includeWater = settings.waterTrackingEnabled))

            val trendToday = TrendSmoothing.pointAt(
                TrendSmoothing.weightDailyAverages(repo.weight.value, zone),
                TrendSmoothStrength.fromSetting(settings.trendSmoothing),
                today.toEpochDay().toDouble(),
            )
            if (trendToday != null) {
                sb.append("\n\nSmoothed weight trend today: ").append(formatWeight(trendToday.value, unit))
            }
            val targetG = goals.targetWeightG
            if (targetG != null && targetG > 0) {
                val delta = targetG - (trendToday?.value ?: targetG)
                sb.append("\nTarget weight: ").append(formatWeight(targetG, unit))
                if (trendToday != null) {
                    sb.append(" (").append(nf(fromGrams(kotlin.math.abs(delta), unit))).append(" ").append(unit)
                        .append(if (delta > 0) " to gain)" else " to lose)")
                }
                val savedPaceText = pace?.let { signedPace(it) + " kg/week" } ?: "not set"
                sb.append("; saved pace: ").append(savedPaceText)
                val targetDate = goals.targetDateIso?.let {
                    runCatching { LocalDate.parse(it) }.getOrNull()
                }
                val requiredPace = TargetPace.deriveWeeklyPaceKg(
                    targetG,
                    trendToday?.value,
                    today,
                    targetDate,
                )
                if (requiredPace != null) {
                    sb.append(". Reaching it by ").append(targetDate)
                        .append(" needs ").append(signedPace(requiredPace)).append(" kg/week")
                }
                val estimate = GoalPace.estimateTargetDate(trendToday?.value, targetG, pace, today)
                if (estimate != null) {
                    sb.append(". At the saved pace the target date is around ").append(estimate)
                }
                val maxPace = WeightPace.maxWeeklyKg(profile.ageAt(today))
                if (pace != null && GoalPace.isRisky(pace, maxPace)) {
                    sb.append("\nThe saved pace of ").append(signedPace(pace))
                        .append(" kg/week is above the app's healthy cap of ")
                        .append(nf1(maxPace.toDouble())).append(" kg/week; flag it.")
                }
                sb.append(".")
            }

            if (suggestion.goals.isEmpty) {
                sb.append(
                    "\n\nNo recalculated targets could be produced from the current profile and history.",
                )
                return NutritionToolResult(sb.toString())
            }
            // formatGoals' first line is the "Current daily goals:" header; these
            // lines are the recalculated set, so drop it.
            val suggestedLines = formatGoals(suggestion.goals, unit, includeWater = settings.waterTrackingEnabled)
                .lineSequence().drop(1).joinToString("\n")
            sb.append("\n\nRecalculated daily targets for the current weight, pace and expenditure:")
            sb.append("\n").append(suggestedLines)

            val tdee = suggestion.tdeeKcal
            if (tdee != null) {
                sb.append("\n\nEnergy basis: TDEE ~").append(nfInt(tdee)).append(" kcal/day (")
                    .append(tdeeMethodText(suggestion.tdeeMethod)).append(").")
            }
            if (suggestion.calorieFloorKcal != null) {
                sb.append(
                    "\nThe requested pace would need fewer calories than the app's physiological floor, " +
                        "so the calorie target is held at ~" + nfInt(suggestion.calorieFloorKcal) +
                        " kcal/day and the achievable pace is milder than requested.",
                )
            }
            suggestion.effectiveWeeklyChangeKg?.let { effective ->
                sb.append("\nThe recalculated calorie target supports about ")
                    .append(signedPace(effective)).append(" kg/week.")
            }
            return NutritionToolResult(sb.toString())
        }
    }

    /** The deterministic insight block, assembled from the shared weekly inputs
     *  ([weeklyInsightInputs]): full history for trends, the shared seven-day
     *  window for the intake explainers, anchored at the requested [end] day.
     *  The opt-in cycle tracker reaches the repository through the DI wiring,
     *  so a luteal/menstrual phase adds its water-retention/appetite context. */
    private fun insightLines(end: String): List<String> {
        val zone = zone()
        val start = shiftLocalDate(end, -6)
        // Water-free buckets while tracking is off: the insight engine's
        // hydration line keys off water averages and the water goal.
        val buckets = buildDailyBuckets(
            repo.meals.value,
            if (repo.settings.value.waterTrackingEnabled) repo.water.value else emptyList(),
            start,
            end,
            zone,
        )
        return InsightEngine.compute(
            weeklyInsightInputs(repo, zone, end, buckets, { repo.cycleStarts() }, { repo.cycleFlow() })
        )
    }

    /** Pearson correlation between daily calories and sleep, steps and active
     *  minutes over the requested window, in the same shape Analytics shows. */
    private fun correlationLines(days: Int, end: String): List<String> {
        val zone = zone()
        val start = shiftLocalDate(end, -(days - 1L))
        val buckets = buildDailyBuckets(
            repo.meals.value,
            if (repo.settings.value.waterTrackingEnabled) repo.water.value else emptyList(),
            start,
            end,
            zone,
        )
        val dailyKcal = buckets
            .filter { dayCarries(it.meals, CALORIES) }
            .associate { b -> LocalDate.parse(b.date).toEpochDay() to b.calories }
        val kinds = listOf(MetricKind.SLEEP_MINUTES, MetricKind.STEPS, MetricKind.ACTIVE_MINUTES)
        val series = kinds.associateWith { kind ->
            repo.measurements.value.filter { it.metric == kind }.mapNotNull { m ->
                dayKeyOrNull(m.loggedAtIso, zone)?.let { d ->
                    LocalDate.parse(d).toEpochDay() to m.value
                }
            }.toMap()
        }
        return nutritionCorrelations(dailyKcal, series).map { c ->
            // The figure goes into a prompt, so it goes through nf: an interpolated
            // Double would carry a binary tail or an exponent.
            "- " + MeasurementCatalog.spec(c.metric).englishName + " vs. calories: r = " +
                nf(roundTo(c.r, 2)) + " over " + c.days + " shared days (" +
                correlationStrength(c.r).name.lowercase() + " " +
                (if (c.r > 0) "positive" else "negative") + " association)"
        }
    }

    private fun adviceText(advice: GoalsAdvice?): String = when (advice) {
        null -> "No advisory change is due right now: the goal is under a week old, has no target pace or " +
            "weight trend to compare, or the smoothed trend still matches the plan."

        is GoalsAdvice.Recalibrate -> "Recalibrate: the smoothed weight trend has moved " +
            signedKg(advice.weightChangeKg) + " since the targets were set " + advice.weeksSinceSet +
            " weeks ago, so the calorie target no longer matches current expenditure. The app would rerun " +
            "the recalculated targets below."

        is GoalsAdvice.Plateau -> "Plateau: the smoothed weight trend has been flat for " +
            advice.weeksFlat + " weeks while logged intake stayed near the calorie target, which points to " +
            "adaptation rather than a logging gap. The app would nudge calories by " +
            (if (advice.suggestedKcalDelta > 0) "+" else "") + advice.suggestedKcalDelta +
            " kcal/day, or the equivalent added activity."
    }

    private fun GoalSuggestionInput.label(): String = when (this) {
        GoalSuggestionInput.WEIGHT -> "a logged weight"
        GoalSuggestionInput.HEIGHT -> "height"
        GoalSuggestionInput.AGE -> "birth date"
        GoalSuggestionInput.SEX -> "sex"
        GoalSuggestionInput.ACTIVITY -> "activity level"
    }

    private fun tdeeMethodText(method: TdeeMethod?): String = when (method) {
        TdeeMethod.ADAPTIVE -> "measured from the weight trend and logged intake"
        TdeeMethod.WEARABLE -> "from wearable total-calorie data"
        TdeeMethod.BLEND -> "blended formula and measured data"
        TdeeMethod.FORMULA, null -> "formula estimate from the profile"
    }
}
