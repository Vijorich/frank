package app.frank.nutrition

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import java.time.ZoneId
import kotlin.time.Duration.Companion.seconds

/** Builds the agent-facing weekly snapshot: a compact English digest plus the
 *  most consequential [InsightEngine] facts. Do not render it as ordinary user
 *  copy; the exact-prompt preview is the only allowed UI surface. */
@OptIn(FlowPreview::class)
class LocalWeeklySummary(
    private val repo: NutritionRepository,
    scope: CoroutineScope,
    /** Opt-in menstrual-cycle context; [CycleContext.Empty] (disabled or no
     *  Health Connect cycle data) simply produces no cycle insight. */
    private val cycle: CycleContext = CycleContext.Empty,
) {
    private val _snapshot = MutableStateFlow<String?>(null)
    val snapshot: StateFlow<String?> = _snapshot

    init {
        scope.launch {
            // Settings drive the digest's zone, enabled metrics and units; measurements
            // feed the body block — a change to either must refresh the snapshot too,
            // not wait for an unrelated meal/water/weight write.
            merge(
                repo.meals,
                repo.water,
                repo.weight,
                repo.goals,
                repo.settings,
                repo.measurements,
            )
                .debounce(2.seconds)
                .collect { refresh() }
        }
        scope.launch { refresh() }
    }

    fun refresh() {
        val inputs = weeklyDigestInputs(repo)
        _snapshot.value = compactWeeklySnapshot(
            buckets = inputs.buckets,
            goals = inputs.goals,
            weights = repo.weight.value,
            zone = inputs.zone,
            units = inputs.units,
            insights = insightLines(inputs.zone, inputs.end, inputs.buckets),
        )
    }

    /** Builds the deterministic insight block from the FULL history the repo
     *  holds (the digest window itself is only 7 days — trends need 28). */
    private fun insightLines(
        zone: ZoneId,
        end: String,
        buckets: List<DailyBucket>,
    ): List<String> = InsightEngine.compute(
        weeklyInsightInputs(repo, zone, end, buckets, cycle::periodStarts, cycle::flowLog)
    )
}

/** The weekly insight inputs, assembled ONCE for both callers: the
 *  get_nutrition_report tool and the WEEKLY_SNAPSHOT prompt block above.
 *  [buckets] is the shared seven-day digest window anchored at [end]; the
 *  trend series always read the FULL history the repo holds, so a trend can
 *  look back a month while the sodium/water explainers stay window-scoped. */
internal fun weeklyInsightInputs(
    repo: NutritionRepository,
    zone: ZoneId,
    end: String,
    buckets: List<DailyBucket>,
    cycleStarts: () -> List<String>,
    cycleFlow: () -> List<String> = { emptyList() },
): InsightEngine.InsightInputs {
    val enabled = repo.settings.value.enabledMetricKinds()
    fun seriesOf(kind: MetricKind): List<DailyPoint> =
        if (kind !in enabled && kind != MetricKind.WEIGHT) emptyList()
        else EnergyExpenditure.dailyPoints(
            repo.measurements.value.filter { it.metric == kind },
            zone,
            { it.loggedAtIso },
            { it.value },
        )

    // Coverage by fact of data presence: each average counts only days the
    // nutrient was actually logged, so meal-only weeks do not read as
    // "water is low" and water-only days do not dilute sodium.
    val logged = buckets.filter { it.nonEmpty }
    val sodiumAvg = logged.filter { it.sodiumMg > 0.0 }
        .takeIf { it.isNotEmpty() }?.let { mean(it.map { b -> b.sodiumMg }) }
    val waterAvg = logged.filter { it.waterMl > 0 }
        .takeIf { it.isNotEmpty() }
        ?.let { mean(it.map { b -> b.waterMl.toDouble() }) }
    return InsightEngine.InsightInputs(
        weightGramsByDay = EnergyExpenditure.dailyPoints(
            repo.weight.value,
            zone,
            { it.loggedAtIso },
            { it.weightG },
        ),
        intakeKcalByDay = EnergyExpenditure.dailyCaloriePoints(
            repo.meals.value,
            zone,
            shiftLocalDate(end, -27),
            end,
        ),
        bodyFatPermilleByDay = seriesOf(MetricKind.BODY_FAT),
        waistMmByDay = seriesOf(MetricKind.WAIST),
        visceralLevelByDay = seriesOf(MetricKind.VISCERAL_LEVEL),
        restingHrByDay = seriesOf(MetricKind.RESTING_HR),
        sleepMinutesByDay = seriesOf(MetricKind.SLEEP_MINUTES),
        goals = repo.goals.value.takeUnless { it.isEmpty },
        sodiumAvgMg = sodiumAvg,
        waterAvgMl = waterAvg,
        cycle = cycleStarts().takeIf { it.isNotEmpty() }
            ?.let { CyclePhase.info(it, end, cycleFlow()) },
        units = DisplayUnits(
            repo.settings.value.lengthUnit ?: "cm",
            repo.settings.value.weightUnit ?: "kg",
        ),
        todayIso = end,
    )
}

/** How many [InsightEngine] lines the snapshot carries. The engine emits its
 *  lines in severity order (weight pace first, then composition, divergence,
 *  wellness signals), so the head of the list is the most consequential; the
 *  full list stays available from get_nutrition_report. */
private const val MAX_SNAPSHOT_INSIGHTS = 2

/** The model-facing weekly block (target: a handful of lines): 7-day intake
 *  averages, the calorie goal delta, the weight direction and the top insights.
 *  Per-day figures and the remaining insights live behind get_nutrition_report,
 *  so this block can ride in every prompt without crowding it. */
internal fun compactWeeklySnapshot(
    buckets: List<DailyBucket>,
    goals: NutritionGoals?,
    weights: List<WeightEntry>,
    zone: ZoneId,
    units: DisplayUnits,
    insights: List<String>,
): String {
    if (buckets.isEmpty()) return "Weekly stats: no data yet."
    val logged = buckets.filter { it.nonEmpty }
    val lines = mutableListOf<String>()

    if (logged.isEmpty()) {
        lines += "Weekly stats: nothing logged in the last ${buckets.size} days."
    } else {
        val avgCals = roundTo(mean(logged.map { it.calories }), 0)
        val avgProtein = roundTo(mean(logged.map { it.proteinG }), 0)
        val coverage = if (logged.size < buckets.size) {
            "${logged.size} of ${buckets.size} days logged"
        } else {
            "all ${buckets.size} days logged"
        }
        lines += "7-day intake ($coverage): ${nf(avgCals)} kcal/day, " +
            "${nf(avgProtein)} g protein/day."
        val target = goals?.dailyCalories
        if (target != null && target > 0) {
            val delta = roundTo(avgCals - target, 0)
            val pace = when {
                delta > 0 -> "${nf(delta)} kcal/day over"
                delta < 0 -> "${nf(-delta)} kcal/day under"
                else -> "on"
            }
            val suffix = if (delta == 0.0) {
                "."
            } else {
                " (${nf(roundTo(avgCals / target * 100, 0))}% of target)."
            }
            lines += "Calorie goal ${nf(target)} kcal/day: $pace target$suffix"
        }
    }

    weightSnapshotLine(weights, buckets.first().date, buckets.last().date, zone, units)
        ?.let { lines += it }

    val top = insights.take(MAX_SNAPSHOT_INSIGHTS)
    if (top.isNotEmpty()) {
        lines += "Trends:"
        lines += top.map { "  - $it" }
    }
    return lines.joinToString("\n")
}

/** "80.2 kg on 2026-01-01 → 79.6 kg on 2026-01-07 (down 0.6 kg)." Built from
 *  per-day averages inside the digest window; a single weigh-in reports the
 *  value without inventing a direction, and no weigh-ins yield no line (the
 *  weight-trend insight still covers longer horizons). */
private fun weightSnapshotLine(
    weights: List<WeightEntry>,
    start: String,
    end: String,
    zone: ZoneId,
    units: DisplayUnits,
): String? {
    val days = dailyAveragesOf(
        weights,
        { it.loggedAtIso },
        { it.weightG },
        zone,
        range = start..end,
    )
    if (days.isEmpty()) return null
    fun fmt(grams: Double) = nf(fromGrams(grams, units.weight)) + " " + units.weight
    val first = days.first()
    val last = days.last()
    if (days.size == 1) {
        return "Weight: ${fmt(last.second)} on ${last.first} (one weigh-in this week)."
    }
    val delta = last.second - first.second
    val change = when {
        delta < 0 -> "down ${fmt(-delta)}"
        delta > 0 -> "up ${fmt(delta)}"
        else -> "flat"
    }
    return "Weight: ${fmt(first.second)} on ${first.first} → ${fmt(last.second)} on " +
        "${last.first} ($change)."
}

/** Enabled-kind measurements whose local date falls within `start..end` — the
 *  weekly-digest window input shared by the snapshot, the notification and Analytics. */
internal fun measurementsInWindow(
    entries: List<MeasurementEntry>,
    enabledKinds: Set<MetricKind>,
    zone: ZoneId,
    start: String,
    end: String,
): List<MeasurementEntry> =
    entries.filter {
        it.metric in enabledKinds && dayKeyWithinRange(
            it.loggedAtIso,
            zone,
            start,
            end
        )
    }
