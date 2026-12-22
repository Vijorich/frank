package app.frank.nutrition

import app.frank.health.HealthProfile
import app.frank.health.MAX_PLAUSIBLE_AGE
import app.frank.health.MAX_PROFILE_ITEM
import app.frank.health.MAX_PROFILE_LIST
import app.frank.health.Sex
import app.frank.tools.NullPolicy
import app.frank.tools.arg
import app.frank.tools.resolve
import app.frank.tools.strictDoubleOrNull
import app.frank.tools.strictStringOrNull
import app.frank.widgetpayload.WeightDay
import app.frank.widgetpayload.WeightTrendsPayload
import app.frank.widgetpayload.widgetRange
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

/** The report and payload builders the measurement tools render: the weight-trends
 *  card payload, the body-composition sections (per-metric trends, derived indexes,
 *  composition change, missing-profile notes) and the journal filter they share.
 *  Split out of [MeasurementTools] so the tool definitions and their text stay one
 *  read; the only state is the repository plus the session's zone. */
internal class MeasurementReports(
    private val repo: NutritionRepository,
    private val zone: () -> ZoneId,
) {
    /** The manual body journal the composition views read: the tracked body metrics
     *  and the HC vitals. Body weight lives in its own projection and the Health
     *  Connect activity imports are read-only, so neither belongs in a
     *  body-measurements listing. */
    fun enabledJournal(): List<MeasurementEntry> {
        val enabled = repo.settings.value.enabledMetricKinds()
        return repo.measurements.value.filter {
            it.metric != MetricKind.WEIGHT &&
                it.metric.origin != MetricOrigin.HC_ACTIVITY &&
                it.metric in enabled
        }
    }

    /** Structured payload for the weight-trends card: the window's daily averages
     *  plus the saved target. Shared by get_body_composition (the requested window)
     *  and log_measurement (the day the weigh-in landed on), so the card and the
     *  text always describe the same window. */
    fun weightTrendsPayload(endDate: String, windowDays: Int, unit: String): WeightTrendsPayload {
        val z = zone()
        val startDate = shiftLocalDate(endDate, -(windowDays - 1L))
        val days = dailyAveragesOf(
            repo.weight.value,
            { it.loggedAtIso },
            { it.weightG },
            z,
            range = startDate..endDate
        )
        return WeightTrendsPayload(
            endDate = endDate,
            unit = unit,
            // The display unit's full values, not 0.1-rounded ones: the card
            // renders at the precision carried beside them, so a stored card and
            // the live card print the same reading.
            target = repo.goals.value.targetWeightG?.let { gramsToDisplay(it, unit) },
            // The card only offers the 7/14/30 presets: store the range it will
            // actually show (the days array keeps the full window).
            defaultRange = widgetRange(windowDays),
            days = days.map { (date, grams) ->
                WeightDay(date = date, weight = gramsToDisplay(grams, unit))
            },
            precision = repo.settings.value.weightPrecision,
        )
    }

    /** Compact per-metric trend context: the coach needs the direction and
     *  spread, not just the latest reading. Windows count only logged days,
     *  and disabled metrics never reach this list (enabledJournal filtered). */
    fun measurementTrends(
        measurements: List<MeasurementEntry>,
        units: DisplayUnits,
    ): String? {
        val z = zone()
        val today = todayInTz(z)
        val weekStart = shiftLocalDate(today, -6)
        val monthStart = shiftLocalDate(today, -27)
        val lines = MeasurementCatalog.all
            .filter { it.kind != MetricKind.WEIGHT }
            .filter { it.origin != MetricOrigin.HC_ACTIVITY }
            .mapNotNull { spec ->
                val entries = measurements.filter {
                    it.metric == spec.kind &&
                        dayKeyWithinRange(it.loggedAtIso, z, monthStart, today)
                }
                if (entries.isEmpty()) return@mapNotNull null
                val week = entries.filter {
                    dayKeyWithinRange(it.loggedAtIso, z, weekStart, today)
                }
                val sorted = entries.sortedBy { it.loggedAtIso }
                val change = if (sorted.size >= 2) sorted.last().value - sorted.first().value else null
                val parts = mutableListOf<String>()
                if (week.isNotEmpty()) {
                    parts += "7-day avg " + MeasurementFormat.format(
                        spec, week.map { it.value }.average(), units,
                    )
                }
                change?.let {
                    val sign = if (it > 0) "+" else ""
                    parts += "28-day change " + sign + MeasurementFormat.format(
                        spec, it, units,
                    )
                }
                if (entries.size >= 2) {
                    parts += "range " + MeasurementFormat.format(
                        spec, entries.minOf { it.value }, units,
                    ) + "–" + MeasurementFormat.format(
                        spec, entries.maxOf { it.value }, units,
                    )
                }
                parts += entries.size.toString() +
                    if (entries.size == 1) " entry" else " entries"
                spec.englishName + ": " + parts.joinToString(", ")
            }
        if (lines.isEmpty()) return null
        return "Trends (last 28 days):\n" + lines.joinToString("\n")
    }

    private fun latestValue(kind: MetricKind): Double? =
        enabledJournal().filter { it.metric == kind }.maxByLoggedAt { it.loggedAtIso }?.value

    fun derivedIndexes(profile: HealthProfile?): List<String> {
        val lines = mutableListOf<String>()
        val heightCm = profile?.heightCm?.takeIf { it > 0 }?.toDouble()
        val sex = profile?.sex
        val waist = latestValue(MetricKind.WAIST)
        val hip = latestValue(MetricKind.HIP)
        val neck = latestValue(MetricKind.NECK)
        val bodyFat = latestValue(MetricKind.BODY_FAT)
        val wrist = latestValue(MetricKind.WRIST)

        if (heightCm != null) {
            repo.latestWeight()?.let { latest ->
                WeightStats.bmi(latest.weightG, heightCm)?.let { bmi ->
                    val status = when (WeightStats.bmiCategory(bmi) ?: return@let) {
                        WeightStats.BmiCategory.UNDER -> "below normal"
                        WeightStats.BmiCategory.NORMAL -> "normal"
                        WeightStats.BmiCategory.OVER -> "above normal"
                        WeightStats.BmiCategory.OBESE -> "obese"
                    }
                    lines += "  BMI " + nf(
                        roundTo(
                            bmi,
                            1
                        )
                    ) + " · " + status + " (18.5–24.9 is normal)"
                }
            }
            BodyIndexes.whtr(waist, heightCm * 10.0)?.let { ratio ->
                val status = when (BodyIndexes.whtrStatus(ratio)) {
                    ZoneStatus.IN -> "in target (0.4–0.5)"
                    ZoneStatus.BELOW -> "below target (0.4–0.5)"
                    ZoneStatus.ABOVE -> "above target (0.4–0.5)"
                    ZoneStatus.FAR_ABOVE -> "well above target (0.4–0.5)"
                    null -> null
                }
                if (status != null) lines += "  WHtR " + nf(roundTo(ratio, 2)) + " · " + status
            }
        }
        if (sex == Sex.MALE || sex == Sex.FEMALE) {
            BodyIndexes.whr(waist, hip)?.let { ratio ->
                val inZone = BodyIndexes.whrStatus(ratio, sex) == ZoneStatus.IN
                val bound = nf(roundTo(BodyIndexes.whrThreshold(sex) ?: 0.0, 2))
                val gender = if (sex == Sex.MALE) "men" else "women"
                lines += "  WHR " + nf(roundTo(ratio, 2)) + " · " +
                    (if (inZone) "in the healthy range" else "above the healthy range") +
                    " (below " + bound + " for " + gender + ")"
            }
            BodyIndexes.rfmPercent(heightCm?.times(10.0), waist, sex)?.let { rfm ->
                lines += "  RFM " + nf(roundTo(rfm, 1)) + " % · fatness screen from " +
                    "height and waist (outperforms BMI against DXA)"
            }
            BodyIndexes.bodyFatBand(bodyFat, sex)?.let { band ->
                val word = when (band) {
                    BodyIndexes.FatBand.ESSENTIAL_FAT -> "essential fat"
                    BodyIndexes.FatBand.ATHLETES -> "athletes"
                    BodyIndexes.FatBand.FITNESS -> "fitness"
                    BodyIndexes.FatBand.ACCEPTABLE -> "acceptable"
                    BodyIndexes.FatBand.OBESITY -> "obesity"
                }
                lines += "  Body fat: " + word + " (ACE categories)"
            }
            BodyIndexes.navyBodyFatPercent(sex, heightCm?.times(10.0), neck, waist, hip)
                ?.let { navy ->
                    lines += "  Navy body-fat estimate " + nf(roundTo(navy, 1)) +
                        " % (from circumference measurements)"
                    val measured = bodyFat?.div(10.0)
                    if (measured != null && abs(measured - navy) >= 3.0) {
                        lines += "  Note: the Navy estimate differs from the last " +
                            "scale reading (" + nf(roundTo(measured, 1)) + " %) by " +
                            nf(roundTo(abs(measured - navy), 1)) +
                        " points: different methods; trust each one's trend, not its absolute."
                    }
                }
            BodyIndexes.frameType(wrist, sex)?.let { frame ->
                val word = when (frame) {
                    BodyIndexes.FrameType.ASTHENIC -> "asthenic"
                    BodyIndexes.FrameType.NORMOSTHENIC -> "normosthenic"
                    BodyIndexes.FrameType.HYPERSTHENIC -> "hypersthenic"
                }
                lines += "  Frame: " + word + " (Solovyov index)"
            }
        }

        compositionChangeLines()?.let { lines += it }
        return lines
    }

    /** The fat-vs-lean split of the last 28 days of weight change, from
     *  paired weight and body-fat measurements. */
    private fun compositionChangeLines(): String? {
        if (repo.weight.value.isEmpty()) return null
        val z = zone()
        val weightPoints = EnergyExpenditure.dailyPoints(
            repo.weight.value,
            z,
            { it.loggedAtIso },
            { it.weightG },
        )
        val fatPoints = EnergyExpenditure.dailyPoints(
            enabledJournal().filter { it.metric == MetricKind.BODY_FAT },
            z,
            { it.loggedAtIso },
            { it.value },
        )
        val change = CompositionTrends.compositionChange(weightPoints, fatPoints) ?: return null
        val fat = change.fatDeltaKg ?: return null
        val lean = change.leanDeltaKg ?: return null
        val share = change.leanShareOfLoss?.let { " (" + nf(it * 100) + "% of the loss was lean)" }
            ?: ""
        return "  Composition change (${change.windowDays} days): fat " +
            signedKg(fat) + ", lean " + signedKg(lean) + share
    }

    fun missingProfileNotes(profile: HealthProfile?): String {
        val notes = mutableListOf<String>()
        val hasWeightOrWaist =
            repo.latestWeight() != null || latestValue(MetricKind.WAIST) != null
        if (hasWeightOrWaist && profile?.heightCm?.takeIf { it > 0 } == null) {
            notes += "No height in the profile: BMI and WHtR zones are not shown."
        }
        val trackedBody =
            latestValue(MetricKind.HIP) != null || latestValue(MetricKind.BODY_FAT) != null ||
                latestValue(MetricKind.WRIST) != null
        if (trackedBody && (profile?.sex == null || profile.sex == Sex.UNSPECIFIED)) {
            notes += "No sex in the profile: WHR, RFM, the Navy body-fat estimate, body-fat category and frame type are not shown."
        }
        return notes.joinToString("\n")
    }
}

/** Deterministic recovery context appended to the day listing: sleep
 *  debt, resting-HR deviation from the personal baseline, VO2 fitness
 *  category. Facts only — interpretation stays with the model. */
internal fun activityContextLines(
    dateList: List<String>,
    rhrBaselinePoints: List<DailyPoint>,
    endDate: LocalDate,
    profile: HealthProfile?,
    sleepOf: (String) -> Long?,
    vo2Of: (String) -> Double?,
): String {
    val notes = mutableListOf<String>()
    val sleepPoints = dateList.mapNotNull { day ->
        sleepOf(day)?.let { DailyPoint(day, it.toDouble()) }
    }
    WellnessSignals.sleepStats(sleepPoints)?.let { stats ->
        if (stats.debtMinutes > 0) {
            notes += "Sleep debt: " + formatMinutes(stats.debtMinutes, UnitLabels.English) +
                " below 7 h/night over the last " + stats.nights +
                " nights (avg " + formatMinutes(stats.avgMinutes.toLong(), UnitLabels.English) + ")."
        }
    }
    if (rhrBaselinePoints.isNotEmpty()) {
        val latest = rhrBaselinePoints.last()
        val baseline = WellnessSignals.rhrBaseline(rhrBaselinePoints)
        val deviation = WellnessSignals.rhrDeviation(latest.value, baseline)
        // Rise-only, same gate as the weekly insight: an elevated
        // resting HR is the actionable signal, a drop is not a warning.
        if (deviation != null && deviation >= WellnessSignals.RHR_DEVIATION_THRESHOLD) {
            notes += "Resting HR " + nf(roundTo(latest.value, 0)) +
                " bpm vs " + WellnessSignals.RHR_BASELINE_DAYS + "-day baseline " +
                nf(roundTo(baseline ?: 0.0, 0)) + " bpm (+" +
                nf(roundTo(deviation, 0)) + ")."
        }
    }
    val latestVo2 = dateList.mapNotNull { vo2Of(it) }.lastOrNull()
    BodyIndexes.vo2Band(latestVo2, profile?.sex, profile?.ageAt(endDate))?.let { band ->
        val word = when (band) {
            BodyIndexes.Vo2Band.POOR -> "poor"
            BodyIndexes.Vo2Band.FAIR -> "fair"
            BodyIndexes.Vo2Band.GOOD -> "good"
            BodyIndexes.Vo2Band.EXCELLENT -> "excellent"
            BodyIndexes.Vo2Band.SUPERIOR -> "superior"
        }
        notes += "VO2 max " + nf(latestVo2 ?: 0.0) + " ml/kg/min: " + word +
            " cardio fitness for the profile's sex and age (ACSM bands)."
    }
    if (notes.isEmpty()) return ""
    return "\n" + notes.joinToString("\n")
}

/** Plain line for an untouched field; a provided value that replaced a stored
 *  one echoes what was there before, so an accidental overwrite stays visible. */
internal fun scalarLine(
    label: String,
    provided: Boolean,
    previous: String?,
    current: String?,
): String {
    val now = current ?: "(none)"
    if (provided && previous != null && previous != current) return "$label (was: $previous) → $now"
    return "$label: $now"
}

/** Plain line for an untouched list; a provided replacement of a non-empty
 *  list echoes what was there before, so an accidental full wipe stays visible. */
internal fun listLine(
    label: String,
    provided: Boolean,
    previous: List<String>,
    current: List<String>
): String {
    if (provided && previous.isNotEmpty() && previous != current) {
        val now = if (current.isEmpty()) "none" else current.joinToString(", ")
        return "$label (was: " + previous.joinToString(", ") + ") → $now"
    }
    return label + ": " + (if (current.isEmpty()) "(none)" else current.joinToString(", "))
}

internal fun signedKg(kg: Double): String {
    val sign = if (kg > 0) "+" else ""
    return sign + nf(kg) + " kg"
}

/** Absent or JSON null keeps the stored value (profile scalars have no clear
 *  arm); a present non-number is a loud error. */
internal fun JsonObject.updatableHeightCm(current: Float?): Float? =
    arg("height_cm") { element ->
        val value = element.strictDoubleOrNull()
            ?: throw IllegalArgumentException("height_cm must be a number")
        if (value !in 50.0..250.0) {
            throw IllegalArgumentException("height_cm out of range (50..250): ${nf(value)}")
        }
        value.toFloat()
    }.resolve(NullPolicy.KEEP, current)

/** [updatableHeightCm] counterpart for the birth date: [validateDate] is the
 *  caller's calendar-date check (the tool group's protected one), [zone] reads
 *  "today" the same way the tools do. */
internal fun JsonObject.updatableBirthDate(
    current: String?,
    zone: ZoneId,
    validateDate: (String) -> String,
): String? =
    arg("birth_date") { element ->
        val raw = element.strictStringOrNull()
            ?: throw IllegalArgumentException("birth_date must be a string")
        val date = validateDate(raw)
        val parsed = LocalDate.parse(date)
        val today = LocalDate.parse(todayInTz(zone))
        if (!parsed.isBefore(today)) {
            throw IllegalArgumentException("birth_date must be in the past: $raw")
        }
        if (parsed.until(today).years > MAX_PLAUSIBLE_AGE) {
            throw IllegalArgumentException(
                "birth_date implies an age above $MAX_PLAUSIBLE_AGE years: $raw",
            )
        }
        date
    }.resolve(NullPolicy.KEEP, current)

/** Case-insensitive, like the metric/unit/view enums elsewhere in the registry. */
internal fun <T : Enum<T>> JsonObject.updatableEnum(
    key: String,
    current: T?,
    entries: List<T>,
): T? =
    arg(key) { element ->
        val raw = element.strictStringOrNull()
            ?: throw IllegalArgumentException("$key must be a string")
        entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
            ?: throw IllegalArgumentException(
                "Invalid $key: $raw (expected " +
                    entries.joinToString(", ") { it.name.lowercase() } + ")",
            )
    }.resolve(NullPolicy.KEEP, current)

/** Absent keeps the stored list; a JSON null or an array replaces it (validated + deduped). */
internal fun JsonObject.replaceableList(key: String, current: List<String>): List<String> =
    arg(key) { element ->
        val arr = element as? JsonArray
            ?: throw IllegalArgumentException("$key must be an array of strings")
        if (arr.size > MAX_PROFILE_LIST) {
            throw IllegalArgumentException("$key carries more than $MAX_PROFILE_LIST entries")
        }
        arr.map { item ->
            val text = (item as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
                ?: throw IllegalArgumentException("$key must be an array of strings")
            if (text.isEmpty() || text.length > MAX_PROFILE_ITEM) {
                throw IllegalArgumentException("$key entries must be 1..$MAX_PROFILE_ITEM characters")
            }
            text
        }.distinctBy { it.lowercase() }
    }.resolve(NullPolicy.RESET, current, emptyList<String>())
