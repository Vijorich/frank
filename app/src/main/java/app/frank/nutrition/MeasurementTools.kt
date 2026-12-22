package app.frank.nutrition

import app.frank.chatwidgets.BundledWidgetUris
import app.frank.health.ActivityLevel
import app.frank.health.GoalDirection
import app.frank.health.HealthProfile
import app.frank.health.MAX_PROFILE_LIST
import app.frank.health.Sex
import app.frank.health.formatDecimalMachine
import app.frank.tools.NullPolicy
import app.frank.tools.ToolSchemas
import app.frank.tools.arg
import app.frank.tools.b
import app.frank.tools.d
import app.frank.tools.requireStr
import app.frank.tools.resolve
import app.frank.tools.str
import app.frank.tools.strictStringOrNull
import app.frank.widgetpayload.toStructuredContent
import kotlinx.serialization.json.JsonObject
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.round

class MeasurementTools(
    repo: NutritionRepository,
    widgets: WidgetsDisplayPort,
    private val profileProvider: () -> HealthProfile?,
    private val profileUpdater: ((HealthProfile) -> HealthProfile) -> Unit = LocalNutritionTools.unwiredProfileUpdater,
) : NutritionToolGroup(repo, widgets) {

    /** Growth metrics that live in measurement rows: body weight shares the row
     *  table but is written through the weight store so the weight projection, its
     *  idempotency keys and the goal note stay the single weight path. Derived from
     *  the catalog's MANUAL origin, so a new body metric is loggable without a
     *  second list. */
    private val loggableKinds: List<MetricKind> = MeasurementCatalog.all
        .filter { it.origin == MetricOrigin.MANUAL }
        .map { it.kind }

    /** The journal filter's kinds: every manual body metric except body weight,
     *  whose series belongs to get_body_composition. Declared before [tools]: the
     *  inner tools read it while their schemas are built. */
    private val journalKinds: List<MetricKind> = loggableKinds - MetricKind.WEIGHT

    val tools: List<NutritionTool> = listOf(
        LogMeasurement(), UpdateMeasurement(), DeleteMeasurement(), GetMeasurements(),
        GetBodyComposition(), GetActivitySummary(), GetEnergyExpenditure(),
        UpdateHealthProfile(),
    )

    private companion object {
        /** The weight-trends card only offers the 7/14/30 presets: a logged weigh-in
         *  emits the widest window so switching ranges never lands on an empty series. */
        const val WEIGHT_CARD_WINDOW_DAYS = 30

        /** The canonical units whose display label a write may name: the label is
         *  their only accepted spelling. Kept in step with the branch list in
         *  [writeUnits] — a new canonical unit fails that exhaustive `when`. */
        private val fixedLabels: Map<CanonicalUnit, String> = mapOf(
            CanonicalUnit.PERMILLE to "%",
            CanonicalUnit.PERCENT to "%",
            CanonicalUnit.MMOL_PER_L to "mmol/L",
            CanonicalUnit.MMHG to "mmHg",
            CanonicalUnit.BRPM to "brpm",
            CanonicalUnit.KILOMETERS to "km",
            CanonicalUnit.CELSIUS to "C",
        )
    }

    /** The composition reports and card payloads, split out so the tool
     *  definitions stay readable; they read the same repo and zone. */
    private val reports = MeasurementReports(repo) { zone() }

    private fun metricKindOf(name: String): MetricKind? =
        MetricKind.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }

    private fun writeUnits(spec: MetricSpec, raw: String?): Pair<DisplayUnits, String> {
        val length = repo.settings.value.lengthUnit ?: "cm"
        val weight = repo.settings.value.weightUnit ?: "kg"
        val units = when (spec.unit) {
            CanonicalUnit.MILLIMETERS -> {
                val unit = raw?.lowercase() ?: length
                check(unit == "cm" || unit == "in") {
                    "unit must be 'cm' or 'in' for ${spec.kind.name.lowercase()}: $unit"
                }
                DisplayUnits(unit, weight)
            }

            CanonicalUnit.GRAMS -> {
                val unit = raw?.lowercase() ?: weight
                check(unit == "kg" || unit == "lb") {
                    "unit must be 'kg' or 'lb' for ${spec.kind.name.lowercase()}: $unit"
                }
                DisplayUnits(length, unit)
            }

            // One fixed label per unit: naming it (any casing) or omitting the
            // unit is fine, anything else is refused with the label spelled out.
            CanonicalUnit.PERMILLE,
            CanonicalUnit.PERCENT,
            CanonicalUnit.MMOL_PER_L,
            CanonicalUnit.MMHG,
            CanonicalUnit.BRPM,
            CanonicalUnit.KILOMETERS,
            CanonicalUnit.CELSIUS -> {
                val label = fixedLabels.getValue(spec.unit)
                check(raw == null || raw.equals(label, ignoreCase = true)) {
                    "unit must be '$label' for ${spec.kind.name.lowercase()}: $raw"
                }
                DisplayUnits(length, weight)
            }

            // No unit to name: counts, durations, energy/rate readings and the
            // Health-Connect-only sampling units (never written through the
            // manual tools; the branches exist only for exhaustiveness).
            CanonicalUnit.COUNT,
            CanonicalUnit.MINUTES,
            CanonicalUnit.KCAL,
            CanonicalUnit.BPM,
            CanonicalUnit.MILLISECONDS,
            CanonicalUnit.VO2 -> DisplayUnits(length, weight)
        }
        return units to MeasurementFormat.displayUnit(spec, units)
    }

    private fun rangeError(
        spec: MetricSpec,
        value: Double,
        units: DisplayUnits,
        unitLabel: String
    ): String {
        val min = nf(roundTo(MeasurementFormat.toDisplay(spec, spec.minValue, units), 2))
        val max = nf(roundTo(MeasurementFormat.toDisplay(spec, spec.maxValue, units), 2))
        return nf(value) + (if (unitLabel.isEmpty()) "" else " " + unitLabel) +
            " is outside the plausible " + spec.kind.name.lowercase() + " range (" + min +
            "–" + max + (if (unitLabel.isEmpty()) "" else " " + unitLabel) + "). Double-check the number and unit."
    }

    /** A display value off the ruler's step grid can never be reproduced by the edit
     *  dialog, so log_measurement and update_measurement both reject it here. */
    private fun requireOnDisplayGrid(
        spec: MetricSpec,
        value: Double,
        units: DisplayUnits,
        unitLabel: String
    ) {
        val step = MeasurementFormat.displayStep(spec, units)
        if (abs(value / step - round(value / step)) > 1e-6) {
            throw IllegalArgumentException(
                nf(value) + (if (unitLabel.isEmpty()) "" else " " + unitLabel) +
                    " is not on the " + nf(step) + (if (unitLabel.isEmpty()) "" else " " + unitLabel) +
                    " grid for " + spec.englishName + ". Double-check the number.",
            )
        }
    }

    /** Kinds log_measurement refuses never become editable through the id-based tools
     *  either: activity metrics are Health Connect imports. Body weight is editable
     *  here — measurement tools own the weight rows since the dedicated weight tools
     *  were folded in. */
    private fun requireManualKind(entry: MeasurementEntry, action: String) {
        if (entry.metric in MeasurementCatalog.activityKinds) {
            throw IllegalArgumentException(
                entry.metric.name.lowercase() + " entries are imported read-only from Health Connect; " +
                    "they cannot be " + action + " manually.",
            )
        }
    }

    /** Resolves a body-weight write: explicit unit or the saved preference,
     *  plausibility (with the kg/lb hint), and the weight ruler grid. Returns the
     *  canonical grams and the unit to display in. */
    private fun resolveWeightWrite(value: Double, rawUnit: String?): Pair<Double, String> {
        val named = rawUnit?.lowercase()
        if (named != null && !isWeightUnit(named)) {
            throw IllegalArgumentException("unit must be 'kg' or 'lb' for weight: $rawUnit")
        }
        // No unit named: pickWriteUnit carries the "set a default with set_units" hint.
        val unit = named ?: pickWriteUnit(null, repo.settings.value.weightUnit)
        val grams = toGrams(value, unit)
        assertWeightPlausible(grams, unit)
        requireWeightOnGrid(value, unit)
        return grams to unit
    }

    private fun assertWeightPlausible(grams: Double, unit: String) {
        if (isPlausibleWeightGrams(grams)) return
        val other = if (unit == "kg") "lb" else "kg"
        val asOther = toGrams(fromGrams(grams, unit), other)
        val hint = if (isPlausibleWeightGrams(asOther)) {
            " If you meant " + nf(fromGrams(grams, unit)) + " " + other + ", pass unit: '" + other + "'."
        } else ""
        throw IllegalArgumentException(
            formatWeight(grams, unit) +
                " is outside the plausible body-weight range (20–500 kg / 44–1102 lb). Double-check the number and unit." +
                hint,
        )
    }

    /** The weight ruler only offers [weightRulerStep] steps at the saved precision. */
    private fun requireWeightOnGrid(value: Double, unit: String) {
        val step = weightRulerStep(repo.settings.value.weightPrecision)
        if (abs(value / step - round(value / step)) > 1e-6) {
            throw IllegalArgumentException(
                nf(value) + " " + unit + " is not on the " + nf(step) + " " + unit +
                    " grid for body weight. Double-check the number.",
            )
        }
    }

    /** The goal echo every weigh-in carries: the distance to the saved target. */
    private fun weightGoalNote(grams: Double, unit: String): String {
        val target = repo.goals.value.targetWeightG ?: return ""
        if (target <= 0) return ""
        val delta = grams - target
        if (abs(delta) < 50) return " · at target (" + formatWeight(target, unit) + ")."
        val remaining = fromGrams(abs(delta), unit)
        return " · " + nf(remaining) + " " + unit + " " + (if (delta > 0) "to lose" else "to gain") +
            " to reach target of " + formatWeight(target, unit) + "."
    }

    private fun loggedAtOrKeep(args: JsonObject): Pair<String?, String> =
        args.arg("logged_at") { resolveLoggedAt(it.strictStringOrNull()) }
            .resolve(NullPolicy.KEEP, null to "")

    private inner class LogMeasurement : NutritionTool {
        override val name = "log_measurement"
        override val def = def(
            "log_measurement",
            "Log a body measurement: body weight (metric=weight, kg or lb, stored locally in grams) or a " +
                "circumference/percentage/mass metric (waist, hip, body fat, body water, muscle mass, bone mass, " +
                "visceral level, wrist, neck, chest, arm, thigh). Values are converted to the storage unit and " +
                "validated against the metric's plausible range and the display ruler's step. A logged body weight " +
                "renders the weight-trends card, so a brief reply is enough; the other metrics return text only.",
            ToolSchemas.obj(
                "metric" to ToolSchemas.str(
                    "The body metric to log. 'weight' takes kg/lb like the scale does.",
                    enum = loggableKinds.map { it.name.lowercase() },
                ),
                "value" to ToolSchemas.num(
                    "The measurement. Weight: kg or lb. Circumferences: cm or inches for waist/hip/wrist/neck/chest/arm/thigh. " +
                        "Percentages: body fat (plausible 2-70) and body water (plausible 20-80). " +
                        "Masses: kg or lb for muscle/bone. Visceral level: an integer count.",
                ),
                "unit" to ToolSchemas.str(
                    "Unit of the value: 'kg'/'lb' for weight and masses, 'cm'/'in' for circumferences, '%' for percentages. Optional: your saved unit is used (logging weight needs an explicit unit when none is saved).",
                    enum = listOf("kg", "lb", "cm", "in", "%"),
                ),
                "logged_at" to ToolSchemas.str(ToolSchemas.LOGGED_AT_DESC),
                "idempotency_key" to ToolSchemas.str(ToolSchemas.IDEMPOTENCY_DESC),
                required = listOf("metric", "value"),
            ),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            val metricRaw = requireStr(args, "metric").lowercase()
            val kind = metricKindOf(metricRaw) ?: throw IllegalArgumentException(
                "Unknown metric: $metricRaw (expected ${loggableKinds.joinToString(" | ") { it.name.lowercase() }})",
            )
            if (kind in MeasurementCatalog.activityKinds) {
                throw IllegalArgumentException(
                    kind.name.lowercase() + " is imported read-only from Health Connect: it cannot be logged manually.",
                )
            }
            val value =
                args.d("value") ?: throw IllegalArgumentException("Missing required field: value")
            if (kind == MetricKind.WEIGHT) {
                val (grams, unit) = resolveWeightWrite(value, args.str("unit"))
                val (iso, tzNote) = resolveLoggedAt(args.str("logged_at"))
                val logged = repo.logWeight(grams, iso, args.str("idempotency_key") ?: "")
                val header = if (logged.deduplicated) {
                    "Body weight already logged (idempotent retry):"
                } else {
                    "Body weight logged:"
                }
                // The card anchors on the day this weigh-in landed on and spans the
                // card's widest preset, so the 7/14/30 switch always has the series.
                val cardDate = dayKeyOrNull(logged.entry.loggedAtIso, zone()) ?: todayInTz(zone())
                return NutritionToolResult(
                    text = header + " " + formatWeight(
                        logged.entry.weightG,
                        unit,
                        repo.settings.value.weightPrecision,
                    ) + " [id: " + logged.entry.id + "]" + weightGoalNote(grams, unit) + tzNote,
                    widgetUri = widget(BundledWidgetUris.WEIGHT_TRENDS_WIDGET_URI),
                    structuredContent = reports.weightTrendsPayload(
                        cardDate,
                        WEIGHT_CARD_WINDOW_DAYS,
                        unit,
                    ).toStructuredContent(),
                )
            }
            val spec = MeasurementCatalog.spec(kind)
            val (units, unitLabel) = writeUnits(spec, args.str("unit"))
            val exact = value * MeasurementFormat.divisor(spec, units)
            if (!spec.isValidValue(exact)) throw IllegalArgumentException(
                rangeError(
                    spec,
                    value,
                    units,
                    unitLabel
                )
            )
            requireOnDisplayGrid(spec, value, units, unitLabel)
            val canonical = MeasurementFormat.fromDisplay(spec, value, units)
            if (kind !in repo.settings.value.enabledMetricKinds()) repo.setMetricEnabled(kind, true)
            val (iso, tzNote) = resolveLoggedAt(args.str("logged_at"))
            val logged =
                repo.logMeasurement(kind, canonical, iso, args.str("idempotency_key") ?: "")
            val header = if (logged.deduplicated) {
                spec.englishName + " already logged (idempotent retry):"
            } else {
                spec.englishName + " logged:"
            }
            return NutritionToolResult(
                header + " " + MeasurementFormat.format(spec, logged.entry.value, units) +
                    " [id: " + logged.entry.id + "]" + tzNote,
            )
        }
    }

    /** Corrects an existing measurement, including re-typing its metric; validation
     *  mirrors [LogMeasurement] against the target metric's range. */
    private inner class UpdateMeasurement : NutritionTool {
        override val name = "update_measurement"
        override val def = def(
            "update_measurement",
            "Correct an existing body measurement (including body weight): its value (converted to the storage " +
                "unit and validated against the metric's plausible range exactly like log_measurement), the " +
                "metric itself when it was logged under the wrong one (pass value too: the unit depends on the " +
                "metric), and optionally its timestamp. Omitted fields keep their stored value.",
            ToolSchemas.obj(
                "id" to ToolSchemas.str("The measurement entry id"),
                "metric" to ToolSchemas.str(
                    "Change the entry to this metric (e.g. a waist row that was really a hip). Omit to keep the stored metric.",
                    enum = loggableKinds.map { it.name.lowercase() },
                ),
                "value" to ToolSchemas.num(
                    "The corrected measurement. Weight: kg or lb. Circumferences: cm or inches for " +
                        "waist/hip/neck/chest/arm/thigh. Percentages: body fat (plausible 2-70) and body water " +
                        "(plausible 20-80). Masses: kg or lb for muscle/bone. Visceral level: an integer count.",
                ),
                "unit" to ToolSchemas.str(
                    "Unit of the value: 'kg'/'lb' for weight and masses, 'cm'/'in' for circumferences, '%' for percentages. Optional: your saved unit is used.",
                    enum = listOf("kg", "lb", "cm", "in", "%"),
                ),
                "logged_at" to ToolSchemas.str(ToolSchemas.LOGGED_AT_DESC),
                required = listOf("id"),
            ),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            val id = requireStr(args, "id")
            val existing = repo.measurements.value.firstOrNull { it.id == id }
                ?: throw IllegalArgumentException("Measurement entry not found: $id")
            requireManualKind(existing, action = "edited")
            val targetKind = args.str("metric")?.lowercase()?.let { raw ->
                val kind = metricKindOf(raw) ?: throw IllegalArgumentException(
                    "Unknown metric: $raw (expected ${loggableKinds.joinToString(" | ") { it.name.lowercase() }})",
                )
                if (kind in MeasurementCatalog.activityKinds) {
                    throw IllegalArgumentException(
                        "Health Connect activity metrics are imported read-only and cannot be edited.",
                    )
                }
                kind
            } ?: existing.metric
            // A metric change re-reads the value in the new metric's unit, so the
            // number cannot be carried over: require both together.
            if (targetKind != existing.metric && !args.containsKey("value")) {
                throw IllegalArgumentException(
                    "Pass value together with metric: the number means a different unit for " +
                        targetKind.name.lowercase() + ".",
                )
            }
            val units = DisplayUnits(
                repo.settings.value.lengthUnit ?: "cm",
                repo.settings.value.weightUnit ?: "kg",
            )
            val spec = MeasurementCatalog.spec(targetKind)
            var canonical: Double? = null
            var weightUnit = units.weight
            if (args.containsKey("value")) {
                val value =
                    args.d("value") ?: throw IllegalArgumentException("value must be a number")
                if (targetKind == MetricKind.WEIGHT) {
                    val (grams, unit) = resolveWeightWrite(value, args.str("unit"))
                    canonical = grams
                    weightUnit = unit
                } else {
                    val (valueUnits, unitLabel) = writeUnits(spec, args.str("unit"))
                    val exact = value * MeasurementFormat.divisor(spec, valueUnits)
                    if (!spec.isValidValue(exact)) throw IllegalArgumentException(
                        rangeError(
                            spec,
                            value,
                            valueUnits,
                            unitLabel
                        )
                    )
                    requireOnDisplayGrid(spec, value, valueUnits, unitLabel)
                    canonical = MeasurementFormat.fromDisplay(spec, value, valueUnits)
                }
            }
            // Three-way semantics like the other update tools: an absent or
            // explicitly null logged_at keeps the stored timestamp — only a real
            // value re-stamps it, never a silent "now".
            val (iso, tzNote) = loggedAtOrKeep(args)
            if (canonical == null && iso == null && targetKind == existing.metric) {
                // A call carrying only the id would rewrite identical data and
                // answer "updated" for a no-op; error instead, like
                // update_health_profile does for a body without fields.
                throw IllegalArgumentException("Nothing to update: pass metric, value and/or logged_at")
            }
            val updated = repo.updateMeasurement(
                id = id,
                value = canonical,
                loggedAtIso = iso,
                metric = targetKind.takeIf { it != existing.metric },
            ) ?: throw IllegalArgumentException("Measurement entry not found: $id")
            val shown = if (targetKind == MetricKind.WEIGHT) {
                formatWeight(updated.value, weightUnit, repo.settings.value.weightPrecision)
            } else {
                MeasurementFormat.format(spec, updated.value, units)
            }
            val retyped = if (targetKind != existing.metric) {
                " (" + existing.metric.name.lowercase() + " → " + targetKind.name.lowercase() + ")"
            } else ""
            return NutritionToolResult(
                "Measurement updated: " + spec.englishName + " " + shown + retyped +
                    " [id: " + updated.id + "]" + tzNote,
            )
        }
    }

    private inner class DeleteMeasurement : NutritionTool {
        override val name = "delete_measurement"
        override val def = def(
            "delete_measurement",
            "Delete a body-measurement entry (including a body-weight entry) by ID: permanent, with no undo. " +
                "DESTRUCTIVE: ask the user first; the call is refused without their confirmation.",
            ToolSchemas.obj(
                "id" to ToolSchemas.str("The measurement entry id"),
                "confirm" to ToolSchemas.CONFIRM_DESC,
                required = listOf("id"),
            ),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            val id = requireStr(args, "id")
            requireConfirmed(args, "Deleting measurement entry $id")
            val existing = repo.measurements.value.firstOrNull { it.id == id }
                ?: throw IllegalArgumentException("Measurement entry not found: $id")
            requireManualKind(existing, action = "deleted")
            if (!repo.deleteMeasurement(id)) {
                // The existence check above is a separate, non-atomic read: a
                // concurrent UI delete can land in between.
                throw IllegalArgumentException("Measurement entry not found: $id")
            }
            return NutritionToolResult("Measurement entry deleted (id: $id).")
        }
    }

    /** The journal view behind the id-addressed tools: every manual body metric
     *  in a range, grouped by metric with the newest entry first. Body weight has
     *  its own series in get_body_composition (with goal progress) and the Health
     *  Connect imports are a read-only daily series (get_activity_summary), so
     *  neither belongs here. */
    private inner class GetMeasurements : NutritionTool {
        override val name = "get_measurements"
        override val def = def(
            "get_measurements",
            "List the logged body measurements in a date range, grouped by metric with the newest entry " +
                "first inside each group. Every line carries the entry id for update_measurement / " +
                "delete_measurement. For the body-weight series with goal progress use get_body_composition; " +
                "for the Health Connect activity metrics use get_activity_summary.",
            ToolSchemas.obj(
                "days" to ToolSchemas.int(ToolSchemas.daysDesc(30, 1, 365), 1, 365),
                "end_date" to ToolSchemas.str(ToolSchemas.END_DATE_DESC),
                "metric" to ToolSchemas.str(
                    "List only this metric (omit to list every body metric).",
                    enum = journalKinds.map { it.name.lowercase() },
                ),
            ),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            val days = args.boundedInt("days", 30, 1..365)
            val endDate = args.str("end_date")?.let { validateDate(it) } ?: todayInTz(zone())
            val startDate = shiftLocalDate(endDate, -(days - 1L))
            val only = args.str("metric")?.lowercase()?.let { raw ->
                val kind = metricKindOf(raw) ?: throw IllegalArgumentException(
                    "Unknown metric: $raw (expected ${journalKinds.joinToString(" | ") { it.name.lowercase() }})",
                )
                // The schema enum no longer offers weight, but a lenient gateway can
                // still send it: point at the reader that owns the series.
                if (kind == MetricKind.WEIGHT) {
                    throw IllegalArgumentException("Weight entries are read with get_body_composition.")
                }
                if (kind in MeasurementCatalog.activityKinds) {
                    throw IllegalArgumentException(
                        "Health Connect activity metrics are read with get_activity_summary.",
                    )
                }
                kind
            }
            val z = zone()
            val units = DisplayUnits(
                repo.settings.value.lengthUnit ?: "cm",
                repo.settings.value.weightUnit ?: "kg",
            )
            val entries = repo.measurements.value.filter { entry ->
                (only == null || entry.metric == only) &&
                    entry.metric != MetricKind.WEIGHT &&
                    entry.metric !in MeasurementCatalog.activityKinds &&
                    dayKeyWithinRange(entry.loggedAtIso, z, startDate, endDate)
            }
            if (entries.isEmpty()) {
                return NutritionToolResult("No measurements logged between $startDate and $endDate.")
            }
            val sections = MeasurementCatalog.all.mapNotNull { spec ->
                if (spec.kind == MetricKind.WEIGHT || spec.kind in MeasurementCatalog.activityKinds) {
                    return@mapNotNull null
                }
                val group = entries.filter { it.metric == spec.kind }
                    .sortedByLoggedAtDescending { it.loggedAtIso }
                if (group.isEmpty()) return@mapNotNull null
                spec.englishName + ":\n" + group.joinToString("\n") { entry ->
                    "  - " + MeasurementFormat.format(spec, entry.value, units) +
                        " (logged " + (dayKeyOrNull(entry.loggedAtIso, z) ?: entry.loggedAtIso) + ")" +
                        " [id: " + entry.id + "]"
                }
            }
            return NutritionToolResult(
                "Measurements, $startDate – $endDate:\n\n" + sections.joinToString("\n\n"),
            )
        }
    }

    /** Profile fields the coach may set: the two lists plus the scalar inputs the
     *  energy, body-index and goal math reads. */
    private val profileFields = listOf(
        "allergies", "conditions", "height_cm", "birth_date", "sex", "activity_level", "goal_direction",
    )

    /** Allergies, medical conditions and the scalar profile inputs live in the health
     *  profile, not coach memory. */
    private inner class UpdateHealthProfile : NutritionTool {
        override val name = "update_health_profile"
        override val def = def(
            "update_health_profile",
            "Update the user's health profile: allergies and medical conditions belong here, never in coach " +
                "memory. Settable fields: allergies, conditions, height_cm, birth_date, sex, activity_level and " +
                "goal_direction. Each provided list REPLACES the stored one (an empty array clears it); the scalar " +
                "fields keep their stored value when omitted or null. Every omitted field keeps its value, and " +
                "the result echoes the previous value of whatever changed. The profile feeds safety filtering, " +
                "the derived body indexes and the energy/goal math.",
            ToolSchemas.obj(
                "allergies" to ToolSchemas.nullableArr(
                    "Full replacement list of allergies (an empty array clears it).",
                    ToolSchemas.str("One allergy, e.g. 'peanuts'"),
                    maxItems = MAX_PROFILE_LIST,
                ),
                "conditions" to ToolSchemas.nullableArr(
                    "Full replacement list of medical conditions (an empty array clears it).",
                    ToolSchemas.str("One condition, e.g. 'type 2 diabetes'"),
                    maxItems = MAX_PROFILE_LIST,
                ),
                "height_cm" to ToolSchemas.nullableNum(
                    "Height in centimetres (50–250). Null or omitted keeps the stored value.",
                    maximum = 250.0,
                    minimum = 50.0,
                ),
                "birth_date" to ToolSchemas.nullableStr(
                    "Birth date (YYYY-MM-DD), used for age-based energy, protein and VO2 math. Null or omitted keeps the stored value.",
                ),
                "sex" to ToolSchemas.nullableStr(
                    "Sex used by the body-index and energy formulas: 'male', 'female' or 'unspecified'. Null or omitted keeps the stored value.",
                    enum = listOf("male", "female", "unspecified"),
                ),
                "activity_level" to ToolSchemas.nullableStr(
                    "Usual activity level, which sets the energy multiplier. Null or omitted keeps the stored value.",
                    enum = ActivityLevel.entries.map { it.name.lowercase() },
                ),
                "goal_direction" to ToolSchemas.nullableStr(
                    "Whether the user wants to 'lose', 'maintain' or 'gain' weight; picks the direction of the calorie math. Null or omitted keeps the stored value.",
                    enum = listOf("lose", "maintain", "gain"),
                ),
            ),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            if (profileFields.none { args.containsKey(it) }) {
                throw IllegalArgumentException(
                    "Nothing to update: pass allergies, conditions, height_cm, birth_date, sex, " +
                        "activity_level and/or goal_direction",
                )
            }
            profileProvider()
                ?: throw IllegalStateException("The health profile is not available in this session.")
            // Resolve the fields INSIDE the profile store's synchronized
            // read-transform-write: an omitted key then keeps whatever a concurrent
            // Health-screen edit wrote, instead of stamping this pre-read snapshot
            // back over it.
            var previous = HealthProfile()
            var currentProfile = HealthProfile()
            var applied = false
            profileUpdater { current ->
                applied = true
                previous = current
                val next = current.copy(
                    allergies = args.replaceableList("allergies", current.allergies),
                    diseases = args.replaceableList("conditions", current.diseases),
                    heightCm = args.updatableHeightCm(current.heightCm),
                    birthDateIso = args.updatableBirthDate(current.birthDateIso, zone(), ::validateDate),
                    sex = args.updatableEnum("sex", current.sex, Sex.entries),
                    activityLevel = args.updatableEnum("activity_level", current.activityLevel, ActivityLevel.entries),
                    goalDirection = args.updatableEnum("goal_direction", current.goalDirection, GoalDirection.entries),
                )
                currentProfile = next
                next
            }
            if (!applied) {
                // Nothing proves the transform ran except the port itself: a wiring
                // that defers or skips would otherwise report "updated" plus empty
                // lists — a false success claiming the user's lists are gone.
                throw IllegalStateException("update_health_profile transform was never invoked by the profile port")
            }
            val lines = mutableListOf<String>()
            lines += listLine(
                "Allergies",
                args.containsKey("allergies"),
                previous.allergies,
                currentProfile.allergies
            )
            lines += listLine(
                "Conditions",
                args.containsKey("conditions"),
                previous.diseases,
                currentProfile.diseases
            )
            lines += scalarLine(
                "Height",
                args.containsKey("height_cm"),
                previous.heightCm?.let { formatDecimalMachine(it) + " cm" },
                currentProfile.heightCm?.let { formatDecimalMachine(it) + " cm" },
            )
            lines += scalarLine(
                "Birth date",
                args.containsKey("birth_date"),
                previous.birthDateIso,
                currentProfile.birthDateIso,
            )
            lines += scalarLine(
                "Sex",
                args.containsKey("sex"),
                previous.sex?.name?.lowercase(),
                currentProfile.sex?.name?.lowercase(),
            )
            lines += scalarLine(
                "Activity level",
                args.containsKey("activity_level"),
                previous.activityLevel?.name?.lowercase(),
                currentProfile.activityLevel?.name?.lowercase(),
            )
            lines += scalarLine(
                "Goal direction",
                args.containsKey("goal_direction"),
                previous.goalDirection?.name?.lowercase(),
                currentProfile.goalDirection?.name?.lowercase(),
            )
            return NutritionToolResult("Health profile updated.\n" + lines.joinToString("\n"))
        }
    }

    private inner class GetActivitySummary : NutritionTool {
        override val name = "get_activity_summary"
        override val def = def(
            "get_activity_summary",
            "Daily activity data imported from Health Connect: steps, sleep duration (attributed to the wake-up day), active (exercise) minutes, strength-training minutes, active calories, total calories burned, resting heart rate, HRV (RMSSD) and VO2 max per day in the range, plus averages over days that have data. Ends with context lines for accumulated sleep debt (below 7 h/night), the resting-HR personal-baseline deviation and the VO2 fitness category when the profile sex/age allow one. The data appears after the user connects Health Connect in the Health hub. For total daily energy expenditure use get_energy_expenditure.",
            ToolSchemas.obj(
                "days" to ToolSchemas.int(ToolSchemas.daysDesc(7, 2, 365), 2, 365),
                "end_date" to ToolSchemas.str(ToolSchemas.END_DATE_DESC),
            ),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            val days = args.boundedInt("days", 7, 2..365)
            val endDate = args.str("end_date")?.let { validateDate(it) } ?: todayInTz(zone())
            val startDate = shiftLocalDate(endDate, -(days - 1L))
            val z = zone()
            val relevant = repo.measurements.value.filter {
                it.metric in MeasurementCatalog.activityKinds &&
                    dayKeyWithinRange(it.loggedAtIso, z, startDate, endDate)
            }
            if (relevant.isEmpty()) {
                return NutritionToolResult(
                    "No steps, sleep or active minutes imported yet: the user can connect Health Connect from the Health hub to import them.",
                )
            }
            val sumByDayKind = relevant
                .groupBy { dayKeyOrNull(it.loggedAtIso, z) to it.metric }
                .mapValues { (_, dayEntries) -> dayEntries.sumOf { it.value } }
            val dateList = (0 until days).map { shiftLocalDate(startDate, it.toLong()) }

            fun stepsOf(day: String): Long? = sumByDayKind[day to MetricKind.STEPS]?.toLong()
            fun sleepOf(day: String): Long? =
                sumByDayKind[day to MetricKind.SLEEP_MINUTES]?.toLong()

            fun activeOf(day: String): Long? =
                sumByDayKind[day to MetricKind.ACTIVE_MINUTES]?.toLong()

            fun strengthOf(day: String): Long? =
                sumByDayKind[day to MetricKind.STRENGTH_MINUTES]?.toLong()

            fun kcalOf(day: String): Double? = sumByDayKind[day to MetricKind.ACTIVE_CALORIES]
            fun rhrOf(day: String): Double? = sumByDayKind[day to MetricKind.RESTING_HR]
            fun totalKcalOf(day: String): Double? = sumByDayKind[day to MetricKind.TOTAL_CALORIES]
            fun vo2Of(day: String): Double? = sumByDayKind[day to MetricKind.VO2_MAX]
            fun hrvOf(day: String): Double? = sumByDayKind[day to MetricKind.HRV_RMSSD]

            val lines = dateList.mapNotNull { day ->
                // A rest day (or an unworn watch) can carry sleep/active minutes with
                // no steps: the day still belongs in the listing with whatever it has.
                val steps = stepsOf(day)
                val sleep = sleepOf(day)
                val active = activeOf(day)
                val strength = strengthOf(day)
                val kcal = kcalOf(day)
                val rhr = rhrOf(day)
                val totalKcal = totalKcalOf(day)
                val vo2 = vo2Of(day)
                val hrv = hrvOf(day)
                if (steps == null && sleep == null && active == null && kcal == null &&
                    rhr == null && strength == null && totalKcal == null && vo2 == null && hrv == null
                ) {
                    return@mapNotNull null
                }
                val parts = mutableListOf<String>()
                steps?.let { parts += nf(it.toDouble()) + " steps" }
                sleep?.let { parts += formatMinutes(it, UnitLabels.English) + " sleep" }
                active?.let { parts += nf(it.toDouble()) + " min active" }
                strength?.let { parts += nf(it.toDouble()) + " min strength" }
                kcal?.let { parts += nf(it) + " kcal active" }
                totalKcal?.let { parts += nf(it) + " kcal total burn" }
                rhr?.let { parts += nf(it) + " bpm resting HR" }
                hrv?.let { parts += nf(it) + " ms HRV" }
                vo2?.let { parts += nf(it) + " VO2 max" }
                "$day: " + parts.joinToString(" · ")
            }

            fun avgOf(selector: (String) -> Double?): Double? =
                dateList.mapNotNull(selector).takeIf { it.isNotEmpty() }?.average()

            val averages = buildList {
                avgOf { stepsOf(it)?.toDouble() }?.let { add(nf(it) + " steps") }
                avgOf { sleepOf(it)?.toDouble() }?.let {
                    add(formatMinutes(it.toLong(), UnitLabels.English) + " sleep")
                }
                avgOf { activeOf(it)?.toDouble() }?.let { add(nf(it) + " min active") }
                avgOf { strengthOf(it)?.toDouble() }?.let { add(nf(it) + " min strength") }
                avgOf { kcalOf(it) }?.let { add(nf(it) + " kcal active") }
                avgOf { totalKcalOf(it) }?.let { add(nf(it) + " kcal total burn") }
                avgOf { rhrOf(it) }?.let { add(nf(it) + " bpm resting HR") }
                avgOf { hrvOf(it) }?.let { add(nf(it) + " ms HRV") }
                avgOf { vo2Of(it) }?.let { add(nf(it) + " VO2 max") }
            }.joinToString(" · ")
            // The RHR baseline needs the full 30-day window, not the (often
            // 7-day) requested range — the printed line claims a 30-day baseline.
            val baselineStart = shiftLocalDate(endDate, -(WellnessSignals.RHR_BASELINE_DAYS - 1L))
            val rhrBaselinePoints = repo.measurements.value
                .filter {
                    it.metric == MetricKind.RESTING_HR &&
                        dayKeyWithinRange(it.loggedAtIso, z, baselineStart, endDate)
                }
                .groupBy { dayKeyOrNull(it.loggedAtIso, z) }
                .mapNotNull { (day, entries) ->
                    day?.let { DailyPoint(it, entries.sumOf { e -> e.value }) }
                }
                .sortedBy { it.date }

            val header = "Activity (imported from Health Connect), $startDate – $endDate:"
            val avgLine =
                if (averages.isNotEmpty()) "\nAverages over logged days: $averages" else ""
            val context = activityContextLines(
                dateList, rhrBaselinePoints, LocalDate.parse(endDate), profileProvider(), ::sleepOf, ::vo2Of
            )
            return NutritionToolResult(
                header + "\n" + lines.joinToString("\n") + avgLine + context,
            )
        }
    }

    private inner class GetBodyComposition : NutritionTool {
        override val name = "get_body_composition"
        override val def = def(
            "get_body_composition",
            "Body composition over a window (default the last 30 days): the body-weight series with its goal " +
                "progress (latest, change over the window, 7/14/30-day moving averages, min/max), the latest " +
                "reading of every tracked body metric, the 28-day trend per metric, and the derived indexes and " +
                "zones: BMI, WHtR, WHR, RFM (fatness screen from height and waist), the ACE body-fat category, the " +
                "Navy circumference body-fat estimate (an independent cross-check of the scale's bioimpedance " +
                "reading), the Solovyov frame type and the 28-day fat-vs-lean split of the weight change. Every " +
                "line carries the entry id for update_measurement / delete_measurement. Set include_indexes=false " +
                "to get the readings without the derived block. Height and sex come from the health profile; a " +
                "missing profile value simply hides its indexes and is called out at the end.",
            ToolSchemas.obj(
                "days" to ToolSchemas.int(ToolSchemas.daysDesc(30, 1, 365), 1, 365),
                "end_date" to ToolSchemas.str(ToolSchemas.END_DATE_DESC),
                "include_indexes" to ToolSchemas.bool(
                    "Include the derived indexes and zones (default true). Set false for the raw readings, trends and weight series only.",
                ),
            ),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            val days = args.boundedInt("days", 30, 1..365)
            val endDate = args.str("end_date")?.let { validateDate(it) } ?: todayInTz(zone())
            val startDate = shiftLocalDate(endDate, -(days - 1L))
            val includeIndexes = args.b("include_indexes") ?: true
            val measurements = reports.enabledJournal()
            val z = zone()
            val weights = repo.weight.value.filter {
                dayKeyWithinRange(it.loggedAtIso, z, startDate, endDate)
            }
            if (measurements.isEmpty() && weights.isEmpty()) {
                return NutritionToolResult(
                    "No body measurements or weight logged between $startDate and $endDate; log one with log_measurement.",
                )
            }
            val units = DisplayUnits(
                repo.settings.value.lengthUnit ?: "cm",
                repo.settings.value.weightUnit ?: "kg",
            )
            val sections = mutableListOf<String>()
            if (weights.isNotEmpty()) {
                // The weight series carries ids too: update_measurement /
                // delete_measurement address weight rows through them now.
                sections += "Weight, $startDate – $endDate:\n" + groupByDayKey(weights, z) { it.loggedAtIso }
                    .entries.joinToString("\n\n") { (date, dayEntries) ->
                        "## " + date + "\n" + dayEntries.joinToString("\n") { entry ->
                            "- " + formatWeight(
                                entry.weightG,
                                units.weight,
                                repo.settings.value.weightPrecision,
                            ) + " at " + entry.loggedAtIso + " [id: " + entry.id + "]"
                        }
                    }
                sections += computeWeightTrend(
                    entries = repo.weight.value,
                    startDate = startDate,
                    endDate = endDate,
                    zone = z,
                    targetWeightG = repo.goals.value.targetWeightG,
                    unit = units.weight,
                )
            }
            if (measurements.isNotEmpty()) {
                val body = bodyMetricLines(
                    measurements,
                    NarrativeTexts.English,
                    z,
                    units,
                    includeIds = true
                )
                sections += "Latest body measurements:\n" + body.joinToString("\n")
                reports.measurementTrends(measurements, units)?.let { sections += it }
            }
            if (includeIndexes) {
                val profile = profileProvider()
                val derived = reports.derivedIndexes(profile)
                val notes = reports.missingProfileNotes(profile)
                if (derived.isNotEmpty()) sections += "Derived indexes:\n" + derived.joinToString("\n")
                if (notes.isNotEmpty()) sections += notes
            }
            return NutritionToolResult(
                text = sections.joinToString("\n\n"),
                // The weight-trends card only makes sense with a weight series.
                widgetUri = if (weights.isEmpty()) null
                else widget(BundledWidgetUris.WEIGHT_TRENDS_WIDGET_URI),
                structuredContent = weights.takeIf { it.isNotEmpty() }?.let {
                    reports.weightTrendsPayload(endDate, days, units.weight).toStructuredContent()
                },
            )
        }
    }

    /** The data-driven TDEE view: formula vs adaptive vs wearable. */
    private inner class GetEnergyExpenditure : NutritionTool {
        override val name = "get_energy_expenditure"
        override val def = def(
            "get_energy_expenditure",
            "The user's estimated daily energy expenditure (TDEE) from up to three sources: the Mifflin-St Jeor formula from the profile, an adaptive estimate from logged intake plus the weight trend, and the wearable's measured total calories from Health Connect. The adaptive source needs at least 8 weigh-ins spanning 21+ days and 12 logged-intake days inside the window and reaches its full blend weight at 4 weeks (a 14-20 day window returns formula and wearable numbers only); the wearable source uses up to 14 days. Each source line states how many days stand behind it and the blend line names the bases it combined. Call this before recommending calorie changes: a measured source beats the formula, and the adaptive weekly weight change tells you whether the current intake actually matches the goal pace. For day-by-day activity detail use get_activity_summary.",
            ToolSchemas.obj(
                "days" to ToolSchemas.int(ToolSchemas.daysDesc(28, 14, 90), 14, 90),
                "end_date" to ToolSchemas.str(ToolSchemas.END_DATE_DESC),
            ),
        )

        override suspend fun execute(args: JsonObject): NutritionToolResult {
            val days = args.boundedInt("days", 28, 14..90)
            val z = zone()
            val endDate = args.str("end_date")?.let { validateDate(it) } ?: todayInTz(z)
            val startDate = shiftLocalDate(endDate, -(days - 1L))
            val profile = profileProvider()

            // No early return on a missing profile: the adaptive and wearable
            // estimates don't need it — only the formula does.
            val weightKg = repo.latestWeight()?.let { it.weightG / GRAMS_PER_KG }?.toFloat()
            val formula = profile?.let {
                GoalSuggestions.formulaTdee(it, weightKg, LocalDate.parse(endDate))
            }

            val weightPoints = EnergyExpenditure.dailyPoints(
                repo.weight.value,
                z,
                { it.loggedAtIso },
                { it.weightG },
            )
            val intakePoints = EnergyExpenditure.dailyCaloriePoints(
                repo.meals.value,
                z,
                startDate,
                endDate,
            )
            val adaptive = EnergyExpenditure.estimateAdaptive(weightPoints, intakePoints, days)

            val wearablePoints = EnergyExpenditure.dailyPoints(
                repo.measurements.value.filter { it.metric == MetricKind.TOTAL_CALORIES },
                z,
                { it.loggedAtIso },
                { it.value },
            ).filter { it.date >= startDate && it.date <= endDate }
            val wearableAvg = wearablePoints.map { it.value }
                .takeIf { it.isNotEmpty() }?.average()
            val wearableDays = wearablePoints.size

            val breakdown = EnergyExpenditure.blend(
                formula,
                ExpenditureInput(
                    adaptiveKcal = adaptive?.kcal,
                    adaptiveDays = adaptive?.intakeDays ?: 0,
                    adaptiveWeeklyChangeKg = adaptive?.weeklyWeightChangeKg,
                    wearableKcal = wearableAvg,
                    wearableDays = wearableDays,
                ),
            )

            val lines = mutableListOf("Energy expenditure (last $days days):")
            if (formula == null) {
                lines += "  No health profile (or height/weight) yet: the formula estimate " +
                    "needs height, sex, age and a weigh-in; measured sources still show below."
            }
            formula?.let { lines += "  Formula (BMR x activity level): " + nf(roundTo(it, 0)) + " kcal" }
            adaptive?.let {
                lines += "  Adaptive (intake vs weight trend): " + nf(roundTo(it.kcal, 0)) +
                    " kcal; intake " + it.intakeDays + " days, weigh-ins " + it.weightDays +
                    " days, weight " +
                    (if (it.weeklyWeightChangeKg > 0) "+" else "") +
                    nf(roundTo(it.weeklyWeightChangeKg, 2)) + " kg/week"
            }
            if (wearableAvg != null && wearableDays > 0) {
                lines += "  Wearable (Health Connect total calories): " + nf(roundTo(wearableAvg, 0)) +
                    " kcal over " + wearableDays + " days"
            }
            if (breakdown != null) {
                // The basis lists only what actually contributed weight: the
                // formula can be absent while measured sources carry the blend.
                val basis = listOfNotNull(
                    "formula".takeIf { breakdown.formulaKcal != null },
                    "adaptive".takeIf { breakdown.adaptiveKcal != null },
                    "wearable".takeIf { breakdown.wearableKcal != null },
                ).joinToString(" + ")
                lines += "  Blend: " + nf(roundTo(breakdown.blendedKcal, 0)) + " kcal (" + basis + ")"
            } else {
                lines += "  No height/weight in the profile and no measured data: nothing to estimate from."
            }
            return NutritionToolResult(lines.joinToString("\n"))
        }
    }
}
