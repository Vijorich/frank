package app.frank.goals

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.frank.health.GoalDirection
import app.frank.health.HealthProfile
import app.frank.health.HealthProfileRepository
import app.frank.health.withGoal
import app.frank.nutrition.EnergyExpenditure
import app.frank.nutrition.GoalLimit
import app.frank.nutrition.GoalPace
import app.frank.nutrition.GoalSuggestions
import app.frank.nutrition.MeasurementEntry
import app.frank.nutrition.MetricKind
import app.frank.nutrition.NutritionRepository
import app.frank.nutrition.TargetPace
import app.frank.nutrition.TrendSmoothStrength
import app.frank.nutrition.TrendSmoothing
import app.frank.nutrition.todayInTz
import app.frank.nutrition.WeightEntry
import app.frank.nutrition.WeightPace
import app.frank.nutrition.maxByLoggedAt
import app.frank.nutrition.nf
import app.frank.nutrition.parseLocalizedNumber
import app.frank.nutrition.roundTo
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

@Serializable
internal data class GoalOpeningBaseline(
    val profile: HealthProfile,
    val weight: List<WeightEntry>,
    val measurements: List<MeasurementEntry>,
)

internal class GoalForm(
    val repo: NutritionRepository,
    val profileRepo: HealthProfileRepository,
    /** Onboarding has no history yet: weight and body-fat edits replace the single
     *  draft record instead of growing a journal the user never asked for. */
    private val singleEntryDraft: Boolean = false,
    private val today: () -> LocalDate,
) {
    private val stored = repo.goals.value

    /** Session-opening snapshot of everything this form writes through immediately.
     *  Full records let Discard restore replacements and removals exactly. */
    private var initialProfile = profileRepo.profile.value
    private var initialWeight = repo.weight.value
    private var initialMeasurements = repo.measurements.value

    var calories by mutableStateOf(fieldText(stored.dailyCalories))
    var protein by mutableStateOf(fieldText(stored.dailyProteinG))
    var carbs by mutableStateOf(fieldText(stored.dailyCarbsG))
    var fat by mutableStateOf(fieldText(stored.dailyFatG))
    var fiber by mutableStateOf(fieldText(stored.dailyFiberG))
    var sugar by mutableStateOf(fieldText(stored.dailySugarG))
    var caffeine by mutableStateOf(fieldText(stored.dailyCaffeineMg))
    var sodium by mutableStateOf(fieldText(stored.dailySodiumMg))
    var water by mutableStateOf(fieldText(stored.dailyWaterMl?.toDouble()))

    var targetWeightG by mutableStateOf(stored.targetWeightG)

    /** Limits the user explicitly marked as hard ceilings. Persisted with goals. */
    var hardCeilings by mutableStateOf(stored.hardCeilings.toSet())

    /** Values written by the last suggestion run, so removing a required profile
     *  input clears only untouched estimates and preserves manual edits. */
    private var lastSuggestedFieldValues: Map<String, String>? = null

    var targetDate by mutableStateOf(stored.targetDateIso?.let(LocalDate::parse))

    /** Last suggestion run's floor diagnostics: the calorie floor that held the
     *  target above what the selected pace asked for, and the (milder) weekly
     *  change those calories actually support. Null until suggestions run. */
    var calorieFloorKcal by mutableStateOf<Double?>(null)
    var effectivePaceKg by mutableStateOf<Double?>(null)

    var paceMagnitude by mutableFloatStateOf(
        stored.weeklyWeightChangeKg?.let {
            abs(it).toFloat().coerceAtLeast(WeightPace.MIN_WEEKLY_KG)
        }
            ?: WeightPace.defaultMagnitude(storedDirection),
    )

    var sliderMaxKg by mutableFloatStateOf(
        if (stored.targetDateIso == null) GoalPace.sliderMaxKg(
            stored.weeklyWeightChangeKg,
            maxWeeklyKg
        )
        else GoalPace.HEALTHY_MAX_WEEKLY_KG
    )

    private val storedDirection: GoalDirection? get() = profileRepo.profile.value.goalDirection

    init {
        if (targetDate != null) {
            sliderMaxKg = GoalPace.sliderMaxKg(derivedPaceKg())
            paceMagnitude = GoalPace.clampMagnitude(paceMagnitude, sliderMaxKg)
        }
    }

    val direction: GoalDirection? get() = profileRepo.profile.value.goalDirection

    val isWeightGoal: Boolean get() = direction == GoalDirection.LOSE || direction == GoalDirection.GAIN

    val isMinor: Boolean get() = ageYears()?.let { it < 18 } == true

    /** The weekly-pace ceiling this profile should stay at or below: the healthy
     *  adult maximum, or the minor cap. [hasRiskyPace] measures against it, and the
     *  warning threshold on the goals screen prints the same number. */
    val maxWeeklyKg: Float get() = WeightPace.maxWeeklyKg(ageYears())

    private fun ageYears(): Int? = profileRepo.profile.value.ageAt(today())

    fun latestWeightG(): Double? = repo.weight.value.maxByLoggedAt { it.loggedAtIso }?.weightG

    fun latestBodyFatPermille(): Double? =
        repo.latestMeasurement(MetricKind.BODY_FAT)?.value

    fun trendGramsToday(): Double? = TrendSmoothing.pointAt(
        TrendSmoothing.weightDailyAverages(repo.weight.value, repo.zone()),
        TrendSmoothStrength.fromSetting(repo.settings.value.trendSmoothing),
        today().toEpochDay().toDouble(),
    )?.value

    fun derivedPaceKg(): Double? =
        TargetPace.deriveWeeklyPaceKg(targetWeightG, trendGramsToday(), today(), targetDate)

    /** The pace the user actually chose, before any minor cap. */
    private fun rawPaceKg(): Double? = when {
        !isWeightGoal -> null
        targetDate != null -> derivedPaceKg()
        else -> WeightPace.signed(paceMagnitude, direction)
    }

    fun actualPaceKg(): Double? {
        val raw = rawPaceKg() ?: return null
        // Minors: the effective pace is hard-capped; adults keep the (possibly
        // risky) pace they chose — it only feeds suggestions, which floor it.
        if (!isMinor) return raw
        val cap = WeightPace.MAX_WEEKLY_KG_MINOR.toDouble()
        return raw.coerceIn(-cap, cap)
    }

    fun paceForSlider(): Float =
        actualPaceKg()?.let { WeightPace.magnitude(it, sliderMaxKg) } ?: paceMagnitude

    /** The risky flag must see what the target weight/date pair really implies,
     *  not the clamped copy a minor gets. */
    fun hasRiskyPace(): Boolean = GoalPace.isRisky(rawPaceKg(), maxWeeklyKg)

    fun hasInvalidFields(): Boolean =
        fieldTexts().any { it.isNotBlank() && parseField(it) == null }

    fun fieldInvalid(text: String): Boolean = text.isNotBlank() && parseField(text) == null

    /** The draft field backing [limit]. */
    private fun limitField(limit: GoalLimit): String = when (limit) {
        GoalLimit.CALORIES -> calories
        GoalLimit.SUGAR -> sugar
        GoalLimit.CAFFEINE -> caffeine
        GoalLimit.SODIUM -> sodium
    }

    fun isHardCeiling(limit: GoalLimit): Boolean =
        limit in hardCeilings && parseField(limitField(limit)) != null

    /** A ceiling only makes sense when its goal has a value. Zero is a real limit
     *  for sugar, caffeine and sodium; a zero calorie goal is not a target. */
    fun canBeHardCeiling(limit: GoalLimit): Boolean {
        val value = parseField(limitField(limit)) ?: return false
        return limit != GoalLimit.CALORIES || value > 0.0
    }

    fun setHardCeiling(limit: GoalLimit, on: Boolean) {
        hardCeilings = if (on && canBeHardCeiling(limit)) hardCeilings + limit
        else hardCeilings - limit
    }

    /** Update a ceiling-capable field through one path so clearing the value also
     *  clears its opt-in instead of leaving hidden intent behind. */
    fun setGoalField(limit: GoalLimit, text: String) {
        when (limit) {
            GoalLimit.CALORIES -> calories = text
            GoalLimit.SUGAR -> sugar = text
            GoalLimit.CAFFEINE -> caffeine = text
            GoalLimit.SODIUM -> sodium = text
        }
        if (parseField(text) == null) hardCeilings = hardCeilings - limit
    }

    private fun currentFieldValue(key: String): String = when (key) {
        "calories" -> calories
        "protein" -> protein
        "carbs" -> carbs
        "fat" -> fat
        "fiber" -> fiber
        else -> ""
    }

    private fun setFieldValue(key: String, value: String) {
        when (key) {
            "calories" -> calories = value
            "protein" -> protein = value
            "carbs" -> carbs = value
            "fat" -> fat = value
            "fiber" -> fiber = value
        }
    }

    /** Primary fields the form refuses to commit without: water is primary only
     *  while its tracking is on — a hidden field must not gate the save. */
    fun missingPrimary(): Boolean {
        val primary = if (repo.settings.value.waterTrackingEnabled) {
            listOf(calories, protein, carbs, fat, water)
        } else {
            listOf(calories, protein, carbs, fat)
        }
        return primary.any { it.isBlank() }
    }

    fun readyToCommit(): Boolean = !hasInvalidFields() && !missingPrimary()

    fun todayValue(): LocalDate = today()

    fun selectDirection(v: GoalDirection?) {
        profileRepo.update { it.withGoal(v) }
        if (v == GoalDirection.LOSE || v == GoalDirection.GAIN) {
            paceMagnitude = WeightPace.defaultMagnitude(v)
            if (targetDate != null) refreshDateExtension() else sliderMaxKg = maxWeeklyKg
        } else {
            targetWeightG = null
            targetDate = null
            sliderMaxKg = maxWeeklyKg
        }
        applySuggestions()
    }

    fun commitTarget(grams: Double?, date: LocalDate?) {
        targetWeightG = grams
        targetDate = date
        refreshDateExtension()
        applySuggestions()
    }

    fun setPace(magnitudeKg: Float) {
        paceMagnitude = GoalPace.clampMagnitude(magnitudeKg, sliderMaxKg)
        if (targetDate != null) targetDate = null
        applySuggestions()
    }

    /** Profile, weight and body-fat inputs feed the formulas: each write persists
     *  immediately (the same stores the profile and measurements screens write)
     *  and re-runs the suggestions so the goal fields update live. */
    fun updateProfile(transform: (HealthProfile) -> HealthProfile) {
        profileRepo.update(transform)
        applySuggestions()
    }

    fun logWeightRecord(grams: Double, loggedAtIso: String) {
        if (singleEntryDraft) repo.logOnboardingWeight(grams, loggedAtIso)
        else repo.logWeight(grams, loggedAtIso)
        applySuggestions()
    }

    fun logBodyFat(permille: Double) {
        if (singleEntryDraft) {
            repo.measurementsOf(MetricKind.BODY_FAT).forEach { repo.deleteMeasurement(it.id) }
        }
        repo.logMeasurement(MetricKind.BODY_FAT, permille, Instant.now().toString())
        applySuggestions()
    }

    fun clearBodyFat(): MeasurementEntry? {
        val removed = repo.latestMeasurement(MetricKind.BODY_FAT)?.also {
            repo.deleteMeasurement(it.id)
        }
        applySuggestions()
        return removed
    }

    fun restoreBodyFat(entry: MeasurementEntry) {
        repo.restoreMeasurement(entry)
        applySuggestions()
    }

    fun applySuggestions() {
        val latestKg = repo.weight.value.maxByLoggedAt { it.loggedAtIso }
            ?.let { (it.weightG / 1000.0).toFloat() }
        val z = repo.zone()
        if (GoalSuggestions.missingInputs(
                profileRepo.profile.value.withGoal(direction),
                latestKg,
                LocalDate.now(z),
            ).isNotEmpty()
        ) {
            // Never leave an old personalized estimate looking current after an
            // input was removed. Clear the values this form itself wrote; a field
            // the user edited afterwards no longer matches and is preserved.
            lastSuggestedFieldValues?.forEach { (key, previous) ->
                if (currentFieldValue(key) == previous) setFieldValue(key, "")
            }
            lastSuggestedFieldValues = null
            calorieFloorKcal = null
            effectivePaceKg = null
            return
        }
        val expenditure = EnergyExpenditure.inputFrom(
            repo.meals.value,
            repo.weight.value,
            repo.measurements.value,
            z,
            todayInTz(z),
        )
        val s = GoalSuggestions.calculateDetailed(
            profileRepo.profile.value.withGoal(direction),
            latestKg,
            LocalDate.now(z),
            targetWeightG?.let { (it / 1000.0).toFloat() },
            actualPaceKg() ?: WeightPace.defaultWeeklyChange(direction),
            bodyFatPermille = latestBodyFatPermille(),
            expenditure = expenditure,
        )
        calorieFloorKcal = s.calorieFloorKcal
        effectivePaceKg = s.effectiveWeeklyChangeKg
        val g = s.goals
        lastSuggestedFieldValues = mapOf(
            "calories" to fieldText(g.dailyCalories),
            "protein" to fieldText(g.dailyProteinG),
            "carbs" to fieldText(g.dailyCarbsG),
            "fat" to fieldText(g.dailyFatG),
            "fiber" to fieldText(g.dailyFiberG),
        )
        calories = fieldText(g.dailyCalories)
        protein = fieldText(g.dailyProteinG)
        carbs = fieldText(g.dailyCarbsG)
        fat = fieldText(g.dailyFatG)
        fiber = fieldText(g.dailyFiberG)
        sugar = fieldText(g.dailySugarG)
        caffeine = fieldText(g.dailyCaffeineMg)
        sodium = fieldText(g.dailySodiumMg)
        water = fieldText(g.dailyWaterMl?.toDouble())
    }

    private var seeded = false

    fun seedIfEmpty() {
        if (seeded) return
        seeded = true
        val goals = repo.goals.value
        // Suggestions are a first-run courtesy for a never-configured app. Once
        // goals were ever written (everSaved), an all-empty state is the user's
        // own deletion: reopening the editor must show it, not refill it.
        if (!goals.everSaved && GoalSuggestions.countSet(goals) == 0) applySuggestions()
    }

    internal fun openingBaseline() = GoalOpeningBaseline(
        profile = initialProfile,
        weight = initialWeight,
        measurements = initialMeasurements,
    )

    internal fun restoreOpeningBaseline(baseline: GoalOpeningBaseline) {
        initialProfile = baseline.profile
        initialWeight = baseline.weight
        initialMeasurements = baseline.measurements
    }

    /** Rebuilds the draft from the persisted goals/settings. Used when a dirty
     *  editor is discarded: the entry-scoped VM is cleared on pop, but it is still
     *  alive during the pop animation and a same-entry recomposition reuses it, so
     *  clearing only the saved draft would otherwise resurrect the discarded values. */
    fun resetToStored() {
        // Revert the session's write-through edits first: profile fields the form
        // wrote, records it logged, and records it cleared. The goal-number draft
        // below then rebuilds from the (now restored) persisted state.
        if (profileRepo.profile.value != initialProfile) {
            profileRepo.update { initialProfile }
        }
        repo.weight.value
            .filter { current -> initialWeight.none { it.id == current.id } }
            .forEach { repo.deleteWeight(it.id) }
        initialWeight.forEach { original ->
            val current = repo.weight.value.firstOrNull { it.id == original.id }
            if (current != original) {
                current?.let { repo.deleteWeight(it.id) }
                repo.restoreWeight(original)
            }
        }
        repo.measurements.value
            .filter { current -> initialMeasurements.none { it.id == current.id } }
            .forEach { repo.deleteMeasurement(it.id) }
        initialMeasurements.forEach { original ->
            val current = repo.measurements.value.firstOrNull { it.id == original.id }
            if (current != original) {
                current?.let { repo.deleteMeasurement(it.id) }
                repo.restoreMeasurement(original)
            }
        }
        val goals = repo.goals.value
        calories = fieldText(goals.dailyCalories)
        protein = fieldText(goals.dailyProteinG)
        carbs = fieldText(goals.dailyCarbsG)
        fat = fieldText(goals.dailyFatG)
        fiber = fieldText(goals.dailyFiberG)
        sugar = fieldText(goals.dailySugarG)
        caffeine = fieldText(goals.dailyCaffeineMg)
        sodium = fieldText(goals.dailySodiumMg)
        water = fieldText(goals.dailyWaterMl?.toDouble())
        targetWeightG = goals.targetWeightG
        targetDate = goals.targetDateIso?.let(LocalDate::parse)
        hardCeilings = goals.hardCeilings.toSet()
        paceMagnitude = goals.weeklyWeightChangeKg?.let {
            abs(it).toFloat().coerceAtLeast(WeightPace.MIN_WEEKLY_KG)
        } ?: WeightPace.defaultMagnitude(storedDirection)
        sliderMaxKg = if (targetDate == null) {
            GoalPace.sliderMaxKg(goals.weeklyWeightChangeKg, maxWeeklyKg)
        } else {
            GoalPace.sliderMaxKg(derivedPaceKg())
        }
        paceMagnitude = GoalPace.clampMagnitude(paceMagnitude, sliderMaxKg)
        calorieFloorKcal = null
        effectivePaceKg = null
        seeded = true
    }

    /** Restores a [snapshot] (used by rememberSaveable in onboarding), including
     *  the slider range and the two trailing suggestion diagnostics. */
    fun restoreSignature(signature: List<String?>) {
        calories = signature.getOrNull(0).orEmpty()
        protein = signature.getOrNull(1).orEmpty()
        carbs = signature.getOrNull(2).orEmpty()
        fat = signature.getOrNull(3).orEmpty()
        fiber = signature.getOrNull(4).orEmpty()
        sugar = signature.getOrNull(5).orEmpty()
        caffeine = signature.getOrNull(6).orEmpty()
        sodium = signature.getOrNull(7).orEmpty()
        water = signature.getOrNull(8).orEmpty()
        targetWeightG = signature.getOrNull(9)?.toDoubleOrNull()
        targetDate = signature.getOrNull(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        paceMagnitude = signature.getOrNull(11)?.toFloatOrNull() ?: paceMagnitude
        sliderMaxKg = signature.getOrNull(12)?.toFloatOrNull()
            ?: if (targetDate == null) maxWeeklyKg else GoalPace.sliderMaxKg(derivedPaceKg())
        paceMagnitude = GoalPace.clampMagnitude(paceMagnitude, sliderMaxKg)
        hardCeilings = signature.getOrNull(13)
            ?.split(',')
            ?.mapNotNull { name -> runCatching { GoalLimit.valueOf(name) }.getOrNull() }
            ?.toSet()
            ?: hardCeilings
        calorieFloorKcal = signature.getOrNull(14)?.toDoubleOrNull()
        effectivePaceKg = signature.getOrNull(15)?.toDoubleOrNull()
        seeded = true
    }

    fun save() {
        val pace =
            if (isWeightGoal) actualPaceKg() ?: WeightPace.defaultWeeklyChange(direction) else null
        repo.setGoals {
            it.copy(
                dailyCalories = parseField(calories),
                dailyProteinG = parseField(protein),
                dailyCarbsG = parseField(carbs),
                dailyFatG = parseField(fat),
                dailyFiberG = parseField(fiber),
                dailySugarG = parseField(sugar),
                dailyCaffeineMg = parseField(caffeine),
                dailySodiumMg = parseField(sodium),
                dailyWaterMl = parseField(water)?.roundToInt(),
                targetWeightG = targetWeightG,
                targetDateIso = targetDate?.toString(),
                weeklyWeightChangeKg = pace?.let { p -> roundTo(p, 3) },
                hardCeilings = GoalLimit.entries.filter(::isHardCeiling),
            )
        }
    }

    internal suspend fun flushAndCheckWrites(): Boolean {
        repo.flush()
        profileRepo.flush()
        return !repo.lastWriteFailed.value && !profileRepo.lastWriteFailed.value
    }

    fun signature(): List<String?> =
        fieldTexts() + listOf(
            targetWeightG?.toString(),
            targetDate?.toString(),
            paceMagnitude.toString(),
            sliderMaxKg.toString(),
            GoalLimit.entries.filter(::isHardCeiling).joinToString(",") { it.name },
        )

    /** Everything [restoreSignature] needs, including the last suggestion run's
     *  diagnostics. Dirty tracking deliberately uses [signature] only: those two
     *  values are derived, not edited, and must not mark the form dirty on their own. */
    fun snapshot(): List<String?> = signature() + listOf(
        calorieFloorKcal?.toString(),
        effectivePaceKg?.toString(),
    )

    private fun fieldTexts(): List<String> =
        listOf(calories, protein, carbs, fat, fiber, sugar, caffeine, sodium, water)

    private fun refreshDateExtension() {
        if (targetDate != null) sliderMaxKg = GoalPace.sliderMaxKg(derivedPaceKg())
    }

    private fun fieldText(v: Double?): String = v?.let(::nf) ?: ""

    /** Reads a seeded field back through the shared locale parser: [nf] writes
     *  ASCII, but a hand-typed value may carry the UI locale's digits or decimal
     *  mark. A naive `replace(',', '.')` rejects those and leaves Save disabled. */
    private fun parseField(s: String): Double? =
        parseLocalizedNumber(s)?.takeIf { it.isFinite() && it >= 0 }
}
